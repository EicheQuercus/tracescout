package dev.tracescout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Compares the structure pieces found (see TemplateIndex) with the signals around them.
 *
 * <ul>
 * <li>A signal exactly where the piece's template has the same kind of block (the house's own bed, the camp's chest)
 * is the structure's: it is dropped, not just counted less.</li>
 * <li>A block signal inside a self-contained piece (no other piece is ever placed inside it, like a village house)
 * that its structure would make by itself (a bed) but that is not in the template was added by someone: it becomes {@link #ADDITION} with its full points, which no structure
 * explains away. Things only players make (ender chests, signs) count in full anyway.</li>
 * <li>A template bed, chest, furnace and the like that is no longer there was broken by someone: {@link #CHANGED}. Mobs
 * only spawn near players, so even a creeper hole means a player was close. Lights and farmland are not checked
 * (zombie villages lose their torches, mobs trample crops), and nor is anything the piece's processors may remove.</li>
 * </ul>
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class TemplateDiff {
	public static final String ADDITION = "tracescout:structure_addition";
	public static final String CHANGED = "tracescout:structure_changed";
	public static final int KEEP = 0, DROP = 1, ADDED = 2;

	private static final Set<String> NOT_CHECKED_MISSING = Set.of("tracescout:underground_light", "minecraft:farmland", "minecraft:candle",
		"minecraft:cake");

	private final TemplateIndex index;
	private final List<TemplateIndex.Match> matches;
	/** Position -> template signal type, for every piece found. */
	private final Map<Long, String> natural = new HashMap<>();
	/** Chunk -> pieces whose box touches it (for finding the pieces around a spot quickly). */
	private final Map<Long, List<int[]>> boxes = new HashMap<>();
	private final Map<int[], String> boxGroup = new HashMap<>();
	private final java.util.Set<int[]> leafBoxes = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
	/** Chunk -> a fingerprint of the template signals and piece boxes in that chunk, see {@link #chunkStamp}. */
	private final Map<Long, long[]> stamps = new HashMap<>();

	public TemplateDiff(TemplateIndex index, List<TemplateIndex.Match> matches) {
		this.index = index;
		this.matches = matches;
		for (TemplateIndex.Match m : matches) {
			int[] s = m.signals();
			for (int i = 0; i < s.length; i += 4) {
				String type = index.signalType(s[i + 3]);
				natural.put(pos(s[i], s[i + 1], s[i + 2]), type);
				stamp(s[i] >> 4, s[i + 2] >> 4, pos(s[i], s[i + 1], s[i + 2]), type == null ? 0 : type.hashCode());
			}
			int[] b = m.box();
			boxGroup.put(b, m.template.group);
			if (m.template.leaf) leafBoxes.add(b);
			// the box's two corners and what verdict reads of the piece, for the stamps of the chunks it touches
			long boxLow = ((long) b[0] << 32) | (b[2] & 0xFFFFFFFFL), boxHigh = ((long) b[3] << 32) | (b[5] & 0xFFFFFFFFL);
			long boxY = ((long) b[1] << 32) | (b[4] & 0xFFFFFFFFL);
			long boxKind = (m.template.group == null ? 0 : m.template.group.hashCode()) * 2L + (m.template.leaf ? 1 : 0);
			for (int cx = b[0] >> 4; cx <= b[3] >> 4; cx++) {
				for (int cz = b[2] >> 4; cz <= b[5] >> 4; cz++) {
					boxes.computeIfAbsent(ChunkKey.of(cx, cz), k -> new ArrayList<>()).add(b);
					stamp(cx, cz, boxLow, boxHigh);
					stamp(cx, cz, boxY, boxKind);
				}
			}
		}
	}

	static long pos(int x, int y, int z) {
		return ((long) x & 0x3FFFFFFL) << 38 | ((long) (y + 2048) & 0xFFFL) << 26 | ((long) z & 0x3FFFFFFL);
	}

	static int posX(long p) {
		return (int) ((p >> 38 << 6) >> 6);
	}

	static int posZ(long p) {
		return (int) ((p << 38) >> 38);
	}

	/** Mixes two more values into a chunk's stamp, in the order they come (the order decides which piece wins a spot). */
	private void stamp(int cx, int cz, long a, long b) {
		long[] s = stamps.computeIfAbsent(ChunkKey.of(cx, cz), k -> new long[] {0x2545F4914F6CDD1DL});
		long h = s[0];
		h = (h ^ a) * 0xBF58476D1CE4E5B9L;
		h ^= h >>> 31;
		h = (h ^ b) * 0xBF58476D1CE4E5B9L;
		h ^= h >>> 29;
		s[0] = h == 0L ? 1L : h;
	}

	/**
	 * A fingerprint of everything {@link #verdict} can read for spots inside one chunk (the chunk's ChunkKey): the
	 * template signals there and the pieces whose box touches it. 0 when no piece touches the chunk, which gives the
	 * same verdicts as having no pieces at all. While a chunk's stamp stays the same, the verdicts for its spots do too.
	 */
	public long chunkStamp(long chunkKey) {
		long[] s = stamps.get(chunkKey);
		return s == null ? 0L : s[0];
	}

	public boolean isEmpty() {
		return matches.isEmpty();
	}

	/** The structure group of a piece whose box holds this spot, or null. */
	public String pieceAt(int x, int y, int z) {
		List<int[]> list = boxes.get(ChunkKey.of(x >> 4, z >> 4));
		if (list == null) return null;
		for (int[] b : list) {
			if (x >= b[0] && x <= b[3] && y >= b[1] && y <= b[4] && z >= b[2] && z <= b[5]) return boxGroup.get(b);
		}
		return null;
	}

	/** The structure group of a self-contained piece whose box holds this spot, or null. */
	private String leafPieceAt(int x, int y, int z) {
		List<int[]> list = boxes.get(ChunkKey.of(x >> 4, z >> 4));
		if (list == null) return null;
		for (int[] b : list) {
			if (leafBoxes.contains(b) && x >= b[0] && x <= b[3] && y >= b[1] && y <= b[4] && z >= b[2] && z <= b[5]) return boxGroup.get(b);
		}
		return null;
	}

	/** What to do with one signal: {@link #KEEP}, {@link #DROP} (the template's own) or {@link #ADDED} (added inside a piece). */
	public int verdict(int x, int y, int z, String type) {
		if (matches.isEmpty() || type == null) return KEEP;
		String own = natural.get(pos(x, y, z));
		if (own != null && SignalKeys.sameKind(own, type)) return DROP;
		if (!type.startsWith("minecraft:")) return KEEP; // mobs, light levels, shapes: not blocks a template could have
		// only inside pieces that never have other pieces placed in them (a village house, not a camp tent whose
		// chest is a piece of its own, which may be too small to have been recognised)
		String group = leafPieceAt(x, y, z);
		if (group != null && Structures.isNatural(group, type)) return ADDED;
		return KEEP;
	}

	/** Template signal blocks that are gone: {x, y, z} each. {@code r} gives the block there now (null: not loaded). */
	public List<int[]> missing(TemplateIndex.Reader r) {
		List<int[]> out = new ArrayList<>();
		for (TemplateIndex.Match m : matches) {
			// pieces that decay by design (ocean ruins rot, bastions and ancient cities crumble) lose blocks without anyone
			if (m.template.threshold < 0.8f) continue;
			int[] s = m.signals();
			for (int i = 0; i < s.length; i += 4) {
				String want = index.signalType(s[i + 3]);
				if (NOT_CHECKED_MISSING.contains(want)) continue;
				String now = r.at(s[i], s[i + 1], s[i + 2]);
				if (now == null) continue;
				if (!SignalKeys.sameKind(SignalKeys.groupKey(now), want)) out.add(new int[] {s[i], s[i + 1], s[i + 2]});
			}
		}
		return out;
	}
}
