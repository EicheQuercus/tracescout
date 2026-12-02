package dev.tracescout;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * The game side of template matching (see TemplateIndex and TemplateDiff): which blocks start a try, a queue of
 * anchors found by the deep chunk scan, matching within a small time budget each tick, and the pieces found so far.
 *
 * <p>Blocks are read through the loaded chunks' sections, the same way the chunk scan reads them; a spot in a chunk that
 * is not loaded reads as unknown. Only chunks the client has are ever compared.
 */
public final class TemplateMatches {
	private TemplateIndex index;
	private boolean tried;
	private final Set<Block> anchors = new HashSet<>();
	private final Map<Block, String> ids = new HashMap<>();
	/** Anchors waiting to be tried: x, y, z and the block. */
	private final ArrayDeque<Object[]> queue = new ArrayDeque<>();
	/** Anchor spots already tried (so a chunk rescan does not try them again). */
	private final Set<Long> triedSpots = new HashSet<>();
	private final Map<String, TemplateIndex.Match> found = new LinkedHashMap<>();
	private int version;
	private TemplateDiff diff;
	private int diffVersion = -1;
	private List<int[]> missing = List.of();
	private long missingAt;
	public long tries, reads;
	/** The try in progress (it may take several ticks), and where it is anchored. */
	private TemplateIndex.Attempt current;
	private int curX, curY, curZ;
	/** Per piece found: its box and how many of its beds and chests are really there, worked out once. */
	private final Map<String, int[]> boxOf = new HashMap<>();
	private final Map<String, Integer> presentOf = new HashMap<>();

	/**
	 * Adds a piece, keeping one placement where several of about the same size cover the same spot (a symmetric house
	 * matches in two turns; look-alike pieces match each other). Only the new piece's neighbours are compared, and each
	 * piece's bed-and-chest check is done once (before, every new piece re-sorted and re-read all of them).
	 */
	private boolean addPiece(TemplateIndex.Match m, TemplateIndex.Reader reader) {
		String key = m.key();
		if (found.containsKey(key)) return false;
		int[] box = m.box();
		int present = index.signalsPresent(m, reader);
		List<String> beaten = new ArrayList<>();
		for (Map.Entry<String, TemplateIndex.Match> e : found.entrySet()) {
			int[] ob = boxOf.get(e.getKey());
			if (ob == null || TemplateIndex.overlap(box, ob) < 0.5 || !TemplateIndex.similarSize(box, ob)) continue;
			if (!TemplateIndex.better(m, present, e.getValue(), presentOf.getOrDefault(e.getKey(), 0))) return false;
			beaten.add(e.getKey());
		}
		for (String k : beaten) {
			found.remove(k);
			boxOf.remove(k);
			presentOf.remove(k);
		}
		found.put(key, m);
		boxOf.put(key, box);
		presentOf.put(key, present);
		version++;
		return true;
	}
	private final boolean[] unknownSeen = new boolean[1];

	/** The bundled index of this Minecraft version's structure pieces, loaded the first time it is needed (null if it cannot be read). */
	public TemplateIndex index() {
		if (tried) return index;
		tried = true;
		try (InputStream in = TemplateMatches.class.getClassLoader().getResourceAsStream("tracescout/templates.json.gz")) {
			if (in != null) index = TemplateIndex.load(in);
			TraceScoutClient.LOGGER.info("Trace Scout: {} structure pieces to compare with", index == null ? 0 : index.size());
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Trace Scout: structure pieces could not be read: {}", e.toString());
			index = null;
		}
		return index;
	}

	/** Called for every block when the scan lists are rebuilt: remembers the ones that can start a try. */
	public void considerBlock(Block b, String id, boolean on) {
		if (!on || index() == null) return;
		ids.put(b, id);
		if (index.isAnchor(id)) anchors.add(b);
	}

	public void resetBlocks() {
		anchors.clear();
		ids.clear();
		queue.clear();
		current = null;
		triedSpots.clear(); // the next scans queue them again
	}

	public boolean hasAnchors() {
		return !anchors.isEmpty();
	}

	public boolean isAnchor(Block b) {
		return anchors.contains(b);
	}

	private static long spot(int x, int y, int z) {
		return TemplateDiff.pos(x, y, z);
	}

	/** An anchor block the deep scan saw. Spots inside a piece already found, or tried before, are skipped. */
	public void noteAnchor(Block b, int x, int y, int z) {
		if (queue.size() > 4096) return;
		if (!triedSpots.add(spot(x, y, z))) return;
		TemplateDiff d = diff();
		if (d != null && d.pieceAt(x, y, z) != null) return;
		queue.add(new Object[] {x, y, z, b});
	}

	/**
	 * Tries queued anchors until {@code deadline} (System.nanoTime). Returns true if a new piece was found. At least
	 * one anchor is tried per call so the queue always moves.
	 */
	public boolean work(ClientLevel level, Set<Long> loadedChunks, long deadline) {
		if (index == null || (queue.isEmpty() && current == null)) return false;
		boolean any = false;
		Map<Long, LevelChunkSection[]> chunkCache = new HashMap<>();
		int minSec = level.getMinSectionY();
		TemplateIndex.Reader reader = (x, y, z) -> {
			int cx = x >> 4, cz = z >> 4;
			long ck = Util.key(cx, cz);
			if (!loadedChunks.contains(ck)) {
				unknownSeen[0] = true;
				return null;
			}
			LevelChunkSection[] secs = chunkCache.get(ck);
			if (secs == null) {
				if (!level.hasChunk(cx, cz)) {
					unknownSeen[0] = true;
					return null;
				}
				LevelChunk c = level.getChunk(cx, cz);
				secs = c.getSections();
				chunkCache.put(ck, secs);
			}
			reads++;
			int si = (y >> 4) - minSec;
			if (si < 0 || si >= secs.length || secs[si] == null) return "minecraft:air";
			BlockState st = secs[si].getBlockState(x & 15, y & 15, z & 15);
			Block b = st.getBlock();
			String id = ids.get(b);
			if (id == null) {
				id = BuiltInRegistries.BLOCK.getKey(b).toString();
				ids.put(b, id);
			}
			return id;
		};
		int steps = 0;
		while (steps == 0 || System.nanoTime() < deadline) {
			if (current == null) {
				Object[] a = queue.poll();
				if (a == null) break;
				int x = (Integer) a[0], y = (Integer) a[1], z = (Integer) a[2];
				Block b = (Block) a[3];
				String id = ids.get(b);
				if (id == null || !anchors.contains(b)) continue; // switched off since it was queued
				if (!found.isEmpty() && diff().pieceAt(x, y, z) != null) continue;
				tries++;
				unknownSeen[0] = false;
				current = index.start(id, x, y, z);
				curX = x;
				curY = y;
				curZ = z;
			}
			// a few hundred placements or block reads at a time (a tenth of a millisecond or so), then the clock is checked
			current.step(reader, new int[] {400});
			steps++;
			if (current.done()) {
				for (TemplateIndex.Match m : current.found) any |= addPiece(m, reader);
				// part of the piece was not loaded yet: let a later scan of this spot try again
				if (current.found.isEmpty() && unknownSeen[0]) triedSpots.remove(spot(curX, curY, curZ));
				current = null;
			}
		}
		if (triedSpots.size() > 200_000) triedSpots.clear();
		return any;
	}

	/** Pieces far from the player are forgotten (they are found again when you come back). Returns true if any were removed. */
	public boolean prune(double px, double pz, double range) {
		double r2 = range * range;
		boolean any = false;
		for (String key : new ArrayList<>(found.keySet())) {
			TemplateIndex.Match m = found.get(key);
			int[] b = boxOf.get(key);
			if (b == null) b = m.box();
			double dx = (b[0] + b[3]) / 2.0 - px, dz = (b[2] + b[5]) / 2.0 - pz;
			if (dx * dx + dz * dz > r2) {
				found.remove(key);
				boxOf.remove(key);
				presentOf.remove(key);
				any = true;
			}
		}
		if (any) {
			version++;
			diff = null; // it still holds the boxes of the pieces just forgotten
			triedSpots.removeIf(pp -> {
				double dx = TemplateDiff.posX(pp) - px, dz = TemplateDiff.posZ(pp) - pz;
				return dx * dx + dz * dz > r2;
			});
		}
		return any;
	}

	public void clear() {
		found.clear();
		boxOf.clear();
		presentOf.clear();
		current = null;
		queue.clear();
		triedSpots.clear();
		version++;
		diff = null; // it still holds the boxes of the pieces just forgotten
		missing = List.of();
	}

	public List<TemplateIndex.Match> pieces() {
		return new ArrayList<>(found.values());
	}

	public int count() {
		return found.size();
	}

	/** The comparison for the pieces found now (null without an index or pieces). */
	public TemplateDiff diff() {
		if (index == null || found.isEmpty()) return null;
		if (diffVersion != version) {
			diff = new TemplateDiff(index, pieces());
			diffVersion = version;
			missingAt = 0;
		}
		return diff;
	}

	/** Template beds, chests and so on that are gone, worked out at most every 5 seconds. */
	public List<int[]> missing(ClientLevel level, Set<Long> loadedChunks) {
		TemplateDiff d = diff();
		if (d == null) return List.of();
		long now = System.currentTimeMillis();
		if (now - missingAt < 5000) return missing;
		missingAt = now;
		int minSec = level.getMinSectionY();
		missing = d.missing((x, y, z) -> {
			int cx = x >> 4, cz = z >> 4;
			if (!loadedChunks.contains(Util.key(cx, cz)) || !level.hasChunk(cx, cz)) return null;
			LevelChunkSection[] secs = level.getChunk(cx, cz).getSections();
			int si = (y >> 4) - minSec;
			if (si < 0 || si >= secs.length || secs[si] == null) return "minecraft:air";
			Block b = secs[si].getBlockState(x & 15, y & 15, z & 15).getBlock();
			String id = ids.get(b);
			return id != null ? id : BuiltInRegistries.BLOCK.getKey(b).toString();
		});
		return missing;
	}

	/** Names of the pieces whose box touches this chunk, for the chunk map's tooltip. */
	public List<String> namesIn(int cx, int cz) {
		List<String> out = new ArrayList<>();
		for (Map.Entry<String, TemplateIndex.Match> e : found.entrySet()) {
			int[] b = boxOf.get(e.getKey());
			if (b == null) b = e.getValue().box();
			if (cx >= b[0] >> 4 && cx <= b[3] >> 4 && cz >= b[2] >> 4 && cz <= b[5] >> 4) out.add(e.getValue().template.name);
		}
		return out;
	}
}
