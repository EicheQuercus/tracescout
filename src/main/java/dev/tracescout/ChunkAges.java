package dev.tracescout;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Remembers which chunks look newly generated and which look old, and finds trails of old chunks.
 *
 * <p>How a chunk's age is told apart (the "liquid" method):
 * <ul>
 * <li>World generation only places still liquid. Water and lava start flowing the first time a chunk is ticked, so in a
 * chunk the server has just generated, the client receives updates of liquid starting to flow shortly after the
 * chunk arrives. Such a chunk is NEW.</li>
 * <li>A chunk that already contains flowing liquid when it arrives has been ticked before, so someone loaded it
 * earlier. It is OLD.</li>
 * <li>Chunks with no liquid at all stay UNKNOWN. Optionally, a burst of other block updates right after loading can
 * mark a chunk as probably new (NEW_GUESS); that guess is weaker and off by default.</li>
 * </ul>
 *
 * <p>The "palette" method (a vote per chunk section, see {@link #sectionVote}): each section is sent with its list of
 * block kinds. A section generated just now lists its blocks in the order they were first placed, and generation starts
 * from an all-air section, so air comes first. A section loaded from disk had its list rebuilt when it was saved, in
 * position order, so the first entry is the block in the section's corner. The palette verdict only counts when the
 * liquid gives none, liquid evidence always wins, and if the palette keeps disagreeing with the liquid method (as it
 * would on a server whose anti-xray rewrites chunk data) it is switched off for the rest of the dimension.
 * A pre-generated world (every chunk ticked once in advance) looks old everywhere; that is reported, not hidden.
 *
 * <p><b>The first verdict sticks.</b> A chunk is judged on the arrival when it is first seen; evidence may refine that
 * verdict only while that arrival lasts. A chunk you generated yourself would look old when it arrives again later
 * (it has been ticked by then), and would otherwise turn your own path into an "old-chunk trail".
 *
 * <p>Ages are kept in 32x32-chunk tiles of one byte per chunk (1 KB per tile), so a long trip stays small in memory,
 * and they can be saved and loaded per server and dimension ({@link #toData} / {@link #loadData}).
 *
 * <p>Old chunks scattered through new land usually mark where someone travelled. {@link #findTrail} picks out the
 * largest connected group of them and, when it is long and thin, reports it as a trail with a far end to follow.
 *
 * <p>No Minecraft classes are used here, so the logic can be tested on its own.
 */
public final class ChunkAges {
	public static final byte UNKNOWN = 0, OLD = 1, NEW = 2, NEW_GUESS = 3;
	/** Most tiles kept (4096 tiles = 4 MB, about 65,000 x 65,000 blocks); the ones furthest away are dropped first. */
	public static final int MAX_TILES = 4096;

	private final Long2ObjectOpenHashMap<byte[]> tiles = new Long2ObjectOpenHashMap<>();
	private int known = 0;
	// what this session is still allowed to refine: only chunks during the arrival when they were first judged
	private final Long2IntOpenHashMap loadedAt = new Long2IntOpenHashMap();
	private final Long2IntOpenHashMap updates = new Long2IntOpenHashMap();
	private final LongOpenHashSet open = new LongOpenHashSet();
	private final LongOpenHashSet liquidOld = new LongOpenHashSet(), liquidNew = new LongOpenHashSet(), fromPalette = new LongOpenHashSet();
	private final Long2ByteOpenHashMap paletteVerdict = new Long2ByteOpenHashMap();

	{
		// missing keys must read as "none" (a tick of 0 / a verdict of UNKNOWN are both valid values)
		loadedAt.defaultReturnValue(-1);
		paletteVerdict.defaultReturnValue((byte) -1);
	}

	private int version = 0;
	private boolean dirty = false;
	private int agree = 0, disagree = 0;
	private boolean paletteTrusted = true;

	/**
	 * Most kinds of block a section's list can hold before Minecraft switches it to a bigger list type, which it fills by
	 * walking the section in position order. From then on even a new section looks old, so bigger lists do not vote.
	 */
	public static final int MAX_LINEAR_PALETTE = 16;

	/**
	 * One section's vote: +1 new, -1 old, 0 cannot tell. It needs a solid block in the section's corner (local 0,0,0):
	 * a list that still starts with air despite that was built in placing order (new); a list that starts with a block
	 * was rebuilt in position order when saved (old).
	 */
	public static int sectionVote(boolean firstEntryIsAir, boolean cornerIsAir, int paletteSize) {
		if (paletteSize < 2 || paletteSize > MAX_LINEAR_PALETTE || cornerIsAir) return 0;
		return firstEntryIsAir ? 1 : -1;
	}

	/** A chunk's palette verdict from its sections' votes: clear majorities only (4 to 1, at least 2 votes). */
	public static byte verdict(int newVotes, int oldVotes) {
		if (newVotes >= 2 && newVotes >= 4 * oldVotes) return NEW;
		if (oldVotes >= 2 && oldVotes >= 4 * newVotes) return OLD;
		return UNKNOWN;
	}

	public boolean paletteTrusted() {
		return paletteTrusted;
	}

	/** {agreeing, disagreeing} chunks where both the palette and the liquid gave an answer. */
	public int[] paletteChecks() {
		return new int[] {agree, disagree};
	}

	public static long key(int cx, int cz) {
		return ChunkKey.of(cx, cz);
	}

	public static int keyX(long k) {
		return ChunkKey.x(k);
	}

	public static int keyZ(long k) {
		return ChunkKey.z(k);
	}

	private static long tileKey(int cx, int cz) {
		return key(cx >> 5, cz >> 5);
	}

	private static int cell(int cx, int cz) {
		return ((cz & 31) << 5) | (cx & 31);
	}

	public void clear() {
		if (known > 0) version++;
		tiles.clear();
		known = 0;
		loadedAt.clear();
		updates.clear();
		open.clear();
		liquidOld.clear();
		liquidNew.clear();
		fromPalette.clear();
		paletteVerdict.clear();
		agree = 0;
		disagree = 0;
		paletteTrusted = true;
		dirty = false;
	}

	/** Changes whenever any chunk's age changes, so results built from it can be cached. */
	public int version() {
		return version;
	}

	/** True when something changed since the last {@link #toData}. */
	public boolean dirty() {
		return dirty;
	}

	/** How many chunks have a known age. */
	public int size() {
		return known;
	}

	public byte get(int cx, int cz) {
		byte[] t = tiles.get(tileKey(cx, cz));
		return t == null ? UNKNOWN : t[cell(cx, cz)];
	}

	private byte get(long k) {
		return get(keyX(k), keyZ(k));
	}

	public static boolean isNew(byte age) {
		return age == NEW || age == NEW_GUESS;
	}

	private void set(long k, byte age) {
		int cx = keyX(k), cz = keyZ(k);
		long tk = tileKey(cx, cz);
		byte[] t = tiles.get(tk);
		if (t == null) {
			if (age == UNKNOWN) return;
			t = new byte[1024];
			tiles.put(tk, t);
		}
		int i = cell(cx, cz);
		byte old = t[i];
		if (old == age) return;
		if (old == UNKNOWN) known++;
		else if (age == UNKNOWN) known--;
		t[i] = age;
		if (age == UNKNOWN) {
			boolean empty = true;
			for (byte b : t) if (b != UNKNOWN) { empty = false; break; }
			if (empty) tiles.remove(tk); // no known chunks left: forget the tile entirely
		}
		version++;
		dirty = true;
	}

	/** A chunk arrived. {@code hasFlowingLiquid}: it already contains flowing water or lava. */
	public void loaded(int cx, int cz, int tick, boolean hasFlowingLiquid) {
		loaded(cx, cz, tick, hasFlowingLiquid, UNKNOWN);
	}

	/** A chunk arrived, with the palette verdict for it ({@link #verdict}, UNKNOWN when the palette was not read). */
	public void loaded(int cx, int cz, int tick, boolean hasFlowingLiquid, byte palette) {
		long k = key(cx, cz);
		loadedAt.put(k, tick);
		updates.remove(k);
		if (get(k) != UNKNOWN) { // judged on an earlier arrival (or session): that verdict stands, and is closed now
			open.remove(k);
			return;
		}
		open.add(k);
		if (palette != UNKNOWN) paletteVerdict.put(k, palette);
		else paletteVerdict.remove(k);
		if (hasFlowingLiquid) {
			if (liquidOld.add(k) && palette != UNKNOWN) { // first time for this chunk: see whether the palette agreed
				if (palette == OLD) agree++;
				else if (palette == NEW) disagree++;
				checkTrust();
			}
			fromPalette.remove(k);
			set(k, OLD);
		} else if (paletteTrusted && palette != UNKNOWN && !liquidNew.contains(k) && !liquidOld.contains(k)) {
			fromPalette.add(k);
			set(k, palette);
		}
	}

	/**
	 * Liquid started flowing in a chunk. If that happens within {@code window} ticks of the chunk arriving and the chunk
	 * did not already have flowing liquid, it was just generated.
	 */
	public void flowingUpdate(int cx, int cz, int tick, int window) {
		long k = key(cx, cz);
		int t = loadedAt.get(k);
		if (t < 0 || tick < t || tick - t > window) return;
		if (get(k) != UNKNOWN && !open.contains(k)) return; // judged before; this arrival does not change it
		if (liquidOld.contains(k)) return; // it had flowing liquid when it arrived: old, whatever happens now
		open.add(k);
		if (liquidNew.add(k)) { // first time for this chunk: see whether the palette agreed
			byte pv = paletteVerdict.get(k);
			if (pv >= 0) {
				if (pv == NEW) agree++;
				else if (pv == OLD) disagree++;
				checkTrust();
			}
		}
		fromPalette.remove(k);
		set(k, NEW);
	}

	/** Stops using the palette when it keeps contradicting the liquid method, and forgets what it decided. */
	private void checkTrust() {
		if (!paletteTrusted || disagree < 8 || disagree <= 3 * agree) return;
		paletteTrusted = false;
		for (long k : fromPalette) set(k, UNKNOWN);
		fromPalette.clear();
	}

	/** Some other block changed in a chunk; {@code need} such changes within {@code window} ticks of arriving make it a guess. */
	public void blockUpdate(int cx, int cz, int tick, int window, int need) {
		long k = key(cx, cz);
		int t = loadedAt.get(k);
		if (t < 0 || tick < t || tick - t > window) return;
		if (get(k) != UNKNOWN) return; // already known
		int n = updates.mergeInt(k, 1, Integer::sum);
		if (n >= need) {
			open.add(k);
			set(k, NEW_GUESS);
		}
	}

	/**
	 * Forgets the short-lived bookkeeping for chunks further than {@code radius} chunks from (cx, cz). Their ages stay,
	 * and stop being refined. Tiles beyond {@link #MAX_TILES} are dropped, furthest first.
	 */
	public void prune(int cx, int cz, int radius) {
		java.util.function.Predicate<Long> far = k -> Math.abs(keyX(k) - cx) > radius || Math.abs(keyZ(k) - cz) > radius;
		loadedAt.keySet().removeIf(far);
		updates.keySet().retainAll(loadedAt.keySet());
		paletteVerdict.keySet().removeIf(far);
		open.removeIf(far);
		liquidOld.removeIf(far);
		liquidNew.removeIf(far);
		if (fromPalette.size() > 65_536) fromPalette.removeIf(far);
		if (tiles.size() > MAX_TILES) {
			int tx = cx >> 5, tz = cz >> 5;
			List<Long> order = new ArrayList<>(tiles.keySet());
			order.sort((a, b) -> Long.compare(
				Math.max(Math.abs((long) keyX(b) - tx), Math.abs((long) keyZ(b) - tz)),
				Math.max(Math.abs((long) keyX(a) - tx), Math.abs((long) keyZ(a) - tz))));
			for (int i = 0; i < order.size() - MAX_TILES; i++) {
				byte[] t = tiles.remove(order.get(i));
				for (byte b : t) if (b != UNKNOWN) known--;
			}
			version++;
			dirty = true;
		}
	}

	/** Calls {@code visit} with (key, age) for every chunk of known age within {@code r} chunks of (cx, cz). */
	private void forEachAge(int cx, int cz, int r, java.util.function.BiConsumer<Long, Byte> visit) {
		for (int z = cz - r; z <= cz + r; z++) {
			for (int x = cx - r; x <= cx + r; ) {
				byte[] t = tiles.get(tileKey(x, z));
				int tileEnd = ((x >> 5) << 5) + 31; // the rest of this row inside one tile
				int end = Math.min(cx + r, tileEnd);
				if (t != null) {
					for (int xx = x; xx <= end; xx++) {
						byte b = t[cell(xx, z)];
						if (b != UNKNOWN) visit.accept(key(xx, z), b);
					}
				}
				x = end + 1;
			}
		}
	}

	/** {old, new (including guesses), seen this session but unknown} chunks within {@code r} chunks of (cx, cz). */
	public int[] counts(int cx, int cz, int r) {
		int[] c = new int[3];
		forEachAge(cx, cz, r, (k, b) -> {
			if (b == OLD) c[0]++;
			else if (isNew(b)) c[1]++;
		});
		int seen = 0;
		for (long k : loadedAt.keySet()) {
			if (Math.abs(keyX(k) - cx) <= r && Math.abs(keyZ(k) - cz) <= r && get(k) == UNKNOWN) seen++;
		}
		c[2] = seen;
		return c;
	}

	/** Ages within {@code r} chunks of (cx, cz) as a (2r+1) x (2r+1) grid, rows by z (for the HUD map). */
	public byte[] grid(int cx, int cz, int r) {
		int n = 2 * r + 1;
		byte[] g = new byte[n * n];
		forEachAge(cx, cz, r, (k, b) -> g[(keyZ(k) - cz + r) * n + (keyX(k) - cx + r)] = b);
		return g;
	}

	/**
	 * Ages over a rectangle of cells for the full-screen map, rows by z. Each cell covers {@code step} x {@code step}
	 * chunks (step 1 = one chunk). A cell shows whichever of old and new is more common among its known chunks, old on a
	 * tie so a thin trail stays visible when zoomed out, and NEW_GUESS only when all its known new chunks are guesses.
	 * Unknown if none of its chunks is known. Only the tiles inside the rectangle are visited.
	 *
	 * @param cellX0 first cell column (in cells: chunk x / step, rounded down)
	 */
	public byte[] region(int cellX0, int cellZ0, int w, int h, int step) {
		int st = Math.max(1, step);
		byte[] out = new byte[Math.max(0, w) * Math.max(0, h)];
		if (w <= 0 || h <= 0 || tiles.isEmpty()) return out;
		int[] old = new int[w * h], neu = new int[w * h], sure = new int[w * h];
		long cx0 = (long) cellX0 * st, cz0 = (long) cellZ0 * st; // chunk bounds of the rectangle
		long cx1 = cx0 + (long) w * st - 1, cz1 = cz0 + (long) h * st - 1;
		long tx0 = Math.floorDiv(cx0, 32), tx1 = Math.floorDiv(cx1, 32), tz0 = Math.floorDiv(cz0, 32), tz1 = Math.floorDiv(cz1, 32);
		boolean scanTiles = (tx1 - tx0 + 1) * (tz1 - tz0 + 1) > tiles.size(); // fewer tiles known than in view: walk the known ones
		if (scanTiles) {
			for (Map.Entry<Long, byte[]> e : tiles.entrySet()) {
				int tx = keyX(e.getKey()), tz = keyZ(e.getKey());
				if (tx < tx0 || tx > tx1 || tz < tz0 || tz > tz1) continue;
				addTile(e.getValue(), tx, tz, cx0, cz0, cx1, cz1, st, w, old, neu, sure);
			}
		} else {
			for (long tz = tz0; tz <= tz1; tz++) {
				for (long tx = tx0; tx <= tx1; tx++) {
					byte[] t = tiles.get(key((int) tx, (int) tz));
					if (t != null) addTile(t, (int) tx, (int) tz, cx0, cz0, cx1, cz1, st, w, old, neu, sure);
				}
			}
		}
		for (int i = 0; i < out.length; i++) {
			if (old[i] == 0 && neu[i] == 0) continue;
			out[i] = old[i] >= neu[i] ? OLD : sure[i] > 0 ? NEW : NEW_GUESS;
		}
		return out;
	}

	private static void addTile(byte[] t, int tx, int tz, long cx0, long cz0, long cx1, long cz1, int st, int w, int[] old, int[] neu, int[] sure) {
		for (int i = 0; i < 1024; i++) {
			byte b = t[i];
			if (b == UNKNOWN) continue;
			long cx = (long) tx * 32 + (i & 31), cz = (long) tz * 32 + (i >> 5);
			if (cx < cx0 || cx > cx1 || cz < cz0 || cz > cz1) continue;
			int idx = (int) ((cz - cz0) / st) * w + (int) ((cx - cx0) / st);
			if (b == OLD) old[idx]++;
			else {
				neu[idx]++;
				if (b == NEW) sure[idx]++;
			}
		}
	}

	/** Everything known, for saving: tile "x,z" -> base64 of 1024 age bytes. Clears {@link #dirty}. */
	public Map<String, String> toData() {
		return encode(snapshot());
	}

	/** A copy of the tiles (safe to encode and write on another thread). Clears {@link #dirty}. */
	public Map<Long, byte[]> snapshot() {
		Map<Long, byte[]> copy = new HashMap<>(tiles.size() * 2);
		for (Map.Entry<Long, byte[]> e : tiles.entrySet()) copy.put(e.getKey(), e.getValue().clone());
		dirty = false;
		return copy;
	}

	/** The saved form of a {@link #snapshot}. */
	public static Map<String, String> encode(Map<Long, byte[]> tiles) {
		Map<String, String> out = new LinkedHashMap<>();
		Base64.Encoder enc = Base64.getEncoder();
		for (Map.Entry<Long, byte[]> e : tiles.entrySet()) {
			out.put(keyX(e.getKey()) + "," + keyZ(e.getKey()), enc.encodeToString(e.getValue()));
		}
		return out;
	}

	/** Loads saved ages (from {@link #toData}). Loaded chunks keep their verdict: later arrivals do not change it. */
	public void loadData(Map<String, String> data) {
		if (data == null) return;
		Base64.Decoder dec = Base64.getDecoder();
		for (Map.Entry<String, String> e : data.entrySet()) {
			try {
				String[] xz = e.getKey().split(",");
				long tk = key(Integer.parseInt(xz[0].trim()), Integer.parseInt(xz[1].trim()));
				byte[] b = dec.decode(e.getValue());
				if (b.length != 1024) continue;
				boolean anyValid = false;
				for (int i = 0; i < 1024; i++) {
					if (b[i] >= OLD && b[i] <= NEW_GUESS) {
						anyValid = true;
						break;
					}
				}
				if (!anyValid) continue;
				byte[] t = tiles.computeIfAbsent(tk, k -> new byte[1024]);
				for (int i = 0; i < 1024; i++) {
					if (t[i] != UNKNOWN || b[i] < OLD || b[i] > NEW_GUESS) continue; // what this session found wins
					t[i] = b[i];
					known++;
				}
			} catch (RuntimeException ignored) {
				// skip a damaged entry
			}
		}
		version++;
	}

	/**
	 * A group of old chunks inside new land. {@code line} is true when it is long and thin (a travel route) rather than a
	 * blob (an old area). The target is the chunk at the end to head for.
	 */
	public record Trail(int size, int ax, int az, int bx, int bz, boolean line, int targetX, int targetZ, double heading) {}

	/** Fewest dense chunks a trail needs, whatever the setting (chance alone makes groups of up to about 16). */
	public static final int TRAIL_FLOOR = 20;

	/**
	 * Finds the old-chunk trail within {@code r} chunks of the player's chunk, when the land around is mostly new
	 * (otherwise everything is old and there is no trail to see).
	 *
	 * <p>Someone travelling loads a solid band of chunks as wide as their render distance, while
	 * chunks misjudged as old are scattered one by one. A chunk therefore counts only where the land is densely old: at least
	 * 7 of the 9 chunks around it (8 of 9 when 40% or more of the land looks old), and the dense chunks must touch
	 * side to side. In simulations of scattered noise that never forms a group bigger than about 16 (below {@link
	 * #TRAIL_FLOOR}), while a real trail gives dozens to hundreds.
	 *
	 * @param minSize dense chunks needed (at least {@link #TRAIL_FLOOR})
	 * @param prevHeading the heading (radians, atan2(dz, dx)) followed so far, or NaN; the end in that direction is kept
	 * so a follower does not turn around halfway along the trail
	 */
	public Trail findTrail(int pcx, int pcz, int r, int minSize, double prevHeading) {
		Set<Long> old = new HashSet<>();
		int[] newCount = new int[1];
		forEachAge(pcx, pcz, r, (k, b) -> {
			if (b == OLD) old.add(k);
			else if (isNew(b)) newCount[0]++;
		});
		int nw = newCount[0];
		int need = Math.max(TRAIL_FLOOR, minSize);
		if (old.size() < need || nw < 12 || nw * 2 < old.size() + nw) return null; // not new land, or too little to go on
		int around = old.size() * 5 >= (old.size() + nw) * 2 ? 8 : 7; // stricter when 40% or more looks old

		// chunks where the land is densely old
		Set<Long> dense = new HashSet<>();
		Set<Long> tried = new HashSet<>();
		for (long c : old) {
			int x = keyX(c), z = keyZ(c);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					long m = key(x + dx, z + dz);
					if (!tried.add(m)) continue;
					int mx = x + dx, mz = z + dz, n = 0;
					for (int ex = -1; ex <= 1; ex++) for (int ez = -1; ez <= 1; ez++) if (old.contains(key(mx + ex, mz + ez))) n++;
					if (n >= around) dense.add(m);
				}
			}
		}
		if (dense.size() < need) return null;

		// largest group of dense chunks touching side to side
		List<Long> best = List.of();
		Set<Long> seen = new HashSet<>();
		int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
		for (long start : dense) {
			if (!seen.add(start)) continue;
			List<Long> comp = new ArrayList<>();
			ArrayDeque<Long> q = new ArrayDeque<>();
			q.add(start);
			while (!q.isEmpty()) {
				long c = q.poll();
				comp.add(c);
				int x = keyX(c), z = keyZ(c);
				for (int[] d : SIDES) {
					long n = key(x + d[0], z + d[1]);
					if (dense.contains(n) && seen.add(n)) q.add(n);
				}
			}
			if (comp.size() > best.size()) best = comp;
		}
		if (best.size() < need) return null;
		int minSizeForShape = need;
		// grow back to the old chunks along its edges, so the trail keeps its real width and its real ends
		Set<Long> core = new HashSet<>(best);
		List<Long> grown = new ArrayList<>(best);
		for (long c : best) {
			int x = keyX(c), z = keyZ(c);
			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					long m = key(x + dx, z + dz);
					if (old.contains(m) && core.add(m)) grown.add(m);
				}
			}
		}
		grown.removeIf(c -> !old.contains(c)); // a dense chunk can be an unjudged gap inside the band
		if (grown.size() < need) return null;
		best = grown;

		// its direction: the main axis of its chunks (a slanted band is measured along its slant)
		double mx = 0, mz = 0;
		for (long c : best) {
			mx += keyX(c);
			mz += keyZ(c);
		}
		mx /= best.size();
		mz /= best.size();
		double sxx = 0, szz = 0, sxz = 0;
		for (long c : best) {
			double dx = keyX(c) - mx, dz = keyZ(c) - mz;
			sxx += dx * dx;
			szz += dz * dz;
			sxz += dx * dz;
		}
		double ang = 0.5 * Math.atan2(2 * sxz, sxx - szz), ux = Math.cos(ang), uz = Math.sin(ang);
		double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
		for (long c : best) {
			double t = (keyX(c) - mx) * ux + (keyZ(c) - mz) * uz;
			lo = Math.min(lo, t);
			hi = Math.max(hi, t);
		}
		// ends: the middle of the chunks within 1 chunk of each far end (not a corner of the band)
		double axs = 0, azs = 0, bxs = 0, bzs = 0;
		int an = 0, bn = 0;
		for (long c : best) {
			double t = (keyX(c) - mx) * ux + (keyZ(c) - mz) * uz;
			if (t < lo + 1.0) {
				axs += keyX(c);
				azs += keyZ(c);
				an++;
			}
			if (t > hi - 1.0) {
				bxs += keyX(c);
				bzs += keyZ(c);
				bn++;
			}
		}
		int ax = (int) Math.round(axs / an), az = (int) Math.round(azs / an), bx = (int) Math.round(bxs / bn), bz = (int) Math.round(bzs / bn);
		int span = (int) Math.round(hi - lo) + 1;
		// a route is at least twice as long as it is wide (its width being its size over its length)
		boolean line = span >= Math.sqrt(minSizeForShape) && (double) span * span >= 2.0 * best.size();

		// which end to head for: the one in the direction already followed, otherwise the one further from the player
		double ha = Math.atan2(az - pcz, ax - pcx), hb = Math.atan2(bz - pcz, bx - pcx);
		boolean pickA;
		if (!Double.isNaN(prevHeading)) {
			// the trail's own axis, not the player's position: standing at or past an end, ha degenerates to 0.0
			double axisA = (ax == bx && az == bz) ? ha : Math.atan2(az - bz, ax - bx);
			double axisB = (ax == bx && az == bz) ? hb : Math.atan2(bz - az, bx - ax);
			pickA = angleDiff(axisA, prevHeading) <= angleDiff(axisB, prevHeading);
		} else {
			pickA = sq(ax - pcx) + sq(az - pcz) >= sq(bx - pcx) + sq(bz - pcz);
		}
		int tx = pickA ? ax : bx, tz = pickA ? az : bz;
		// heading along the trail (from the other end towards the target), not just from the player
		int ox = pickA ? bx : ax, oz = pickA ? bz : az;
		double heading = (tx == ox && tz == oz) ? Math.atan2(tz - pcz, tx - pcx) : Math.atan2(tz - oz, tx - ox);
		return new Trail(best.size(), ax, az, bx, bz, line, tx, tz, heading);
	}

	private static double sq(double v) {
		return v * v;
	}

	private static double angleDiff(double a, double b) {
		double d = Math.abs(a - b) % (2 * Math.PI);
		return d > Math.PI ? 2 * Math.PI - d : d;
	}
}
