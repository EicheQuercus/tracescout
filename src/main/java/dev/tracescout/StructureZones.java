package dev.tracescout;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds whole natural structures from their marker blocks, chunk by chunk, instead of judging each area on the markers
 * right next to it.
 *
 * <p>A mineshaft is hundreds of blocks of corridor. Most of it is planks, fences and rails (weak evidence), with
 * cobwebs and a cave-spider spawner here and there (strong evidence). Judged area by area, a corridor far from any
 * cobweb looked like a player's tunnel with chests. Here, markers are bucketed by chunk and 32-block height band, and
 * every bucket is linked to the others within two chunks across and one band up or down, so the whole network becomes
 * one zone, and the zone is proven by all of its evidence together. Linking by height too keeps a snowy mountain or a
 * wool house on the surface from stretching an ancient city far below up to the surface.
 *
 * <p>Two limits keep a zone to the structure itself:
 * <ul>
 * <li><b>Height per chunk.</b> An area belongs to a zone only if it is near the markers of that zone <i>in its own
 * chunk</i> (or the chunks right next to it), not anywhere between the lowest and highest marker of the whole
 * structure. A mineshaft that climbs from y -30 to y 50 somewhere else no longer claims a surface base above its deep
 * end.</li>
 * <li><b>Chains stop at player builds.</b> A bucket with only everyday blocks (planks, fences, rails...) that also holds
 * lasting player-made signals (beds, furnaces, signs, ender chests...) is not linked into a structure by its
 * everyday blocks, and does not pass the link on. A plank town next to a mineshaft therefore stays a town. Corridors
 * keep linking as before, and since links reach two chunks, one corridor chunk where someone left a furnace does not
 * break the chain. A bucket with real structure evidence of its own (a cobweb, a spawner) links as before. A signal
 * that another structure close by makes by itself is not a player build: the beds and furnaces of a desert
 * village, whose cut sandstone also looks like ruins, do not keep the "ruins" out as if players built there.</li>
 * </ul>
 *
 * <p><b>With a world seed</b> (see SeedStructures) the starts of most structures are known exactly. A start
 * whose biome was checked proves its structure even without telltale blocks (a desert village out of reach of its
 * bell), and a zone of a type the seed places, with no start of that type within reach, is not a structure at all
 * (cut sandstone in a desert village is not "ruins"). Starts outside loaded chunks, whose biome cannot be checked,
 * only keep a zone possible; they never prove one. Without a seed nothing changes.
 *
 * <p>No Minecraft classes are used here, so the rules can be tested on their own.
 */
public final class StructureZones {
	/** Chunks this far apart (in chunks, either axis) still belong to the same structure. One empty chunk may sit between. */
	public static final int LINK = 2;
	/** How far above and below the zone's markers an area still counts as inside it. */
	public static final int Y_MARGIN = 16;
	/** A whole zone needs at least this much evidence from non-common blocks, unless it has a strong marker. */
	public static final double ZONE_ANCHOR = 3.0;
	/**
	 * Lasting player-made points (by the signal weights) in one chunk and height band that stop a chain of everyday
	 * blocks there. 2 is one bed, or a furnace and a crafting table; a single crafting table does not stop it.
	 */
	public static final double PLAYER_STOP = 2.0;
	/** Signals that come and go (drops, XP, projectiles). Mining or fighting in a corridor leaves them, so they never stop a chain. */
	private static final Set<String> TRANSIENT = Set.of("tracescout:dropped_item", "tracescout:xp_orb", "tracescout:live_activity",
		"tracescout:storage_in_use", "tracescout:workstation_used", "tracescout:mining_now");

	public static final class Zone {
		public final int id;
		public final String group;
		public double units, anchored;
		public boolean strong;
		/** Height range of its markers, and how many chunk-and-band buckets it spans. */
		public int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, chunks;
		public boolean proven;
		/** Chunk columns of its buckets as (cx, cz) pairs, kept cheaply during the build; see {@link #columns()}. */
		private int[] cols = new int[8];
		private int colCount;
		private java.util.Set<Long> columnSet;
		/** True for a lone bucket that a chain was not allowed into (players built there): drawn as "kept out", not as a structure. */
		public boolean blocked;
		/** With a seed: 1 a start of this structure is within reach (proven), -1 none can be (ruled out), 0 not decided by it. */
		public int seed;
		/** True if one of its pieces was recognised by its exact shape (TemplateIndex): certainly this structure. */
		public boolean template;

		Zone(int id, String group) {
			this.id = id;
			this.group = group;
		}

		void addColumn(int cx, int cz) {
			if (columnSet == null) columnSet = new java.util.HashSet<>();
			if (!columnSet.add(key(cx, cz))) return; // one entry per chunk column, whatever the height bands
			if (colCount * 2 + 2 > cols.length) cols = java.util.Arrays.copyOf(cols, cols.length * 2);
			cols[colCount * 2] = cx;
			cols[colCount * 2 + 1] = cz;
			colCount++;
		}

		/** Chunk columns (key(cx, cz)) holding this structure's markers, for the chunk map. Made the first time it is asked for. */
		public java.util.Set<Long> columns() {
			if (columnSet == null) {
				java.util.Set<Long> s = new java.util.HashSet<>(colCount * 2);
				for (int i = 0; i < colCount; i++) s.add(key(cols[i * 2], cols[i * 2 + 1]));
				columnSet = s;
			}
			return columnSet;
		}
	}

	/** The part of a zone over one chunk: the height range of the markers that cover it. */
	private record Span(Zone zone, int minY, int maxY) {}

	private final List<Zone> zones = new ArrayList<>();
	/** Chunk key -> what proven zones cover it (their chunks plus one chunk around), with the local marker heights. */
	private final Map<Long, List<Span>> cover = new HashMap<>();
	/** How many chunk-and-band buckets a chain of everyday blocks was not allowed into, because players had built there. */
	private int stopped;
	/** Chunk columns a chain of everyday blocks stopped at because players built there, with the structure it came from. */
	private final Map<Long, String> keptOut = new HashMap<>();

	/**
	 * A structure start from the world seed: its group, start chunk, whether its biome was checked and allows it (false:
	 * not checked, so only possible), and the height to put a marker at (Integer.MIN_VALUE for none).
	 */
	public record SeedStart(String group, int cx, int cz, boolean valid, int markerY) {}

	/** Evidence a checked seed start gives its own chunk, as much as a block only that structure has. */
	public static final double SEED_UNITS = Structures.STRONG;

	public static long key(int cx, int cz) {
		return ChunkKey.of(cx, cz);
	}

	public static int keyX(long k) {
		return ChunkKey.x(k);
	}

	public static int keyZ(long k) {
		return ChunkKey.z(k);
	}

	/** Height band size for linking. */
	public static final int BAND = 32;

	/** Chunk column + height band. */
	private static long key3(int cx, int band, int cz) {
		return ChunkKey.spread(((cx & 0x3FFFFFL) << 42) | ((band & 0xFFFFFL) << 22) | (cz & 0x3FFFFFL));
	}

	/** True for a signal the zone builder uses at all: it has points, it lasts, and players can make it. */
	public static boolean countsForZones(String type, double weight) {
		return type != null && weight > 0 && !TRANSIENT.contains(type) && Structures.mayBePlayerMade(type);
	}

	/**
	 * What one chunk gives the builder, added up once per scan of the chunk instead of marker by marker on every build
	 *: one row per structure and height band for the markers, and one row per height band and type for the
	 * signals that count (see {@link #countsForZones}). The sums are made in the order the markers and signals are
	 * given, so feeding the rows gives exactly the same zones as feeding the markers and signals one by one.
	 */
	public static final class ChunkPart {
		private static final class Row {
			final String name;
			final int band;
			double units, anchored;
			int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
			boolean strong;

			Row(String name, int band) {
				this.name = name;
				this.band = band;
			}
		}

		private final int cx, cz;
		private boolean inChunk = true;
		private final List<Row> markerRows = new ArrayList<>();
		private final List<Row> signalRows = new ArrayList<>();

		public ChunkPart(int cx, int cz) {
			this.cx = cx;
			this.cz = cz;
		}

		private static Row row(List<Row> rows, String name, int band) {
			for (Row r : rows) if (r.band == band && r.name.equals(name)) return r;
			Row r = new Row(name, band);
			rows.add(r);
			return r;
		}

		/** One marker of this chunk; the same arguments as {@link Builder#add}. */
		public void marker(String group, int x, int y, int z, double units) {
			if (!Structures.isStructure(group)) return;
			if (x >> 4 != cx || z >> 4 != cz) {
				inChunk = false;
				return;
			}
			Row r = row(markerRows, group, Math.floorDiv(y, BAND));
			r.units += units;
			if (units >= Structures.SIGNATURE) r.anchored += units;
			if (units >= Structures.STRONG) r.strong = true;
			r.minY = Math.min(r.minY, y);
			r.maxY = Math.max(r.maxY, y);
		}

		/** One lasting signal of this chunk; the same arguments as {@link Builder#addSignal}. */
		public void signal(String type, int x, int y, int z, double weight) {
			if (!countsForZones(type, weight)) return;
			if (x >> 4 != cx || z >> 4 != cz) {
				inChunk = false;
				return;
			}
			row(signalRows, type, Math.floorDiv(y, BAND)).units += weight;
		}

		/** False if a marker or signal lay outside this chunk: the rows are then not used, and everything is fed one by one. */
		public boolean inChunk() {
			return inChunk;
		}

		/** A fingerprint of the signal rows: while it stays the same, this chunk's signals give the builder the same thing. */
		public long signalFp() {
			long h = 0x2545F4914F6CDD1DL + signalRows.size();
			for (Row r : signalRows) {
				h = (h ^ r.band) * 0xBF58476D1CE4E5B9L;
				h = (h ^ r.name.hashCode()) * 0xBF58476D1CE4E5B9L;
				h = (h ^ Double.doubleToLongBits(r.units)) * 0xBF58476D1CE4E5B9L;
				h ^= h >>> 31;
			}
			return h;
		}
	}

	/** Collects markers one by one, then {@link #build}. */
	public static final class Builder {
		private final Map<String, Map<Long, double[]>> perGroup = new HashMap<>();
		/** Chunk-and-band bucket -> lasting signal points by type, to tell where players have built. */
		private final Map<Long, Map<String, Double>> player = new HashMap<>();
		private final List<SeedStart> seedStarts = new ArrayList<>();
		private final Map<String, java.util.Set<Long>> templateBuckets = new HashMap<>();

		/** A structure piece recognised by its exact shape: strong evidence, and the seed cannot overrule it. */
		public void addTemplate(String group, int x, int y, int z) {
			add(group, x, y, z, SEED_UNITS);
			templateBuckets.computeIfAbsent(group, k -> new java.util.HashSet<>()).add(key3(x >> 4, Math.floorDiv(y, BAND), z >> 4));
		}
		private boolean seedOn;

		/** Uses structure starts worked out from a world seed (call after the markers and before the signals). */
		public void seed(List<SeedStart> starts) {
			seedOn = true;
			seedStarts.addAll(starts);
			for (SeedStart st : starts) {
				if (!st.valid()) continue;
				// a checked start is a structure even where none of its blocks are telltale
				if (st.markerY() != Integer.MIN_VALUE) add(st.group(), st.cx() * 16 + 8, st.markerY(), st.cz() * 16 + 8, SEED_UNITS);
				// and it explains what it makes by itself around it (explainedByOther adds its own reach on top)
				int r = Math.max(0, SeedStructures.reachChunks(st.group()) - EXPLAIN_REACH);
				java.util.Set<Long> cols = presence.computeIfAbsent(st.group(), g -> new java.util.HashSet<>());
				for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) cols.add(key(st.cx() + dx, st.cz() + dz));
			}
		}

		/** 1 if a checked start of this group reaches chunk (cx, cz), 0 if only an unchecked one does, -1 if none. */
		int seedVerdict(String group, int cx, int cz) {
			int best = -1;
			int r = SeedStructures.reachChunks(group);
			for (SeedStart st : seedStarts) {
				if (!st.group().equals(group) || Math.abs(st.cx() - cx) > r || Math.abs(st.cz() - cz) > r) continue;
				if (st.valid()) return 1;
				best = 0;
			}
			return best;
		}

		/** The same for a whole zone: the best over its chunks. */
		int seedVerdict(Zone z) {
			int best = -1;
			for (int i = 0; i < z.colCount && best < 1; i++) best = Math.max(best, seedVerdict(z.group, z.cols[i * 2], z.cols[i * 2 + 1]));
			return best;
		}

		/** Every bucket holding a marker of any structure (signals elsewhere cannot matter). */
		private final LongIntHash markerBuckets = new LongIntHash(256);
		/** Per structure, the chunk columns where it shows itself (its markers, or for villages their villagers). */
		private final Map<String, java.util.Set<Long>> presence = new HashMap<>();

		/** One marker block (or mob) of a structure at a block position, with its evidence value. */
		public void add(String group, int x, int y, int z, double units) {
			if (!Structures.isStructure(group)) return;
			int cx = x >> 4, cz = z >> 4, band = Math.floorDiv(y, BAND);
			long k = key3(cx, band, cz);
			// per bucket: units, anchored units, minY, maxY, strong, cx, band, cz
			markerBuckets.put(k, 1);
			presence.computeIfAbsent(group, g -> new java.util.HashSet<>()).add(key(cx, cz));
			double[] a = perGroup.computeIfAbsent(group, g -> new HashMap<>()).computeIfAbsent(k,
				kk -> new double[] {0, 0, Integer.MAX_VALUE, Integer.MIN_VALUE, 0, cx, band, cz});
			a[0] += units;
			if (units >= Structures.SIGNATURE) a[1] += units;
			if (units >= Structures.STRONG) a[4] = 1;
			a[2] = Math.min(a[2], y);
			a[3] = Math.max(a[3], y);
		}

		/** A sign of a structure that is not a block, like a villager for a village: it can explain signals near it. */
		public void addPresence(String group, int x, int z) {
			if (Structures.isStructure(group)) presence.computeIfAbsent(group, g -> new java.util.HashSet<>()).add(key(x >> 4, z >> 4));
		}

		/** Chunks around a bucket where another structure's presence explains a signal type it makes by itself. */
		static final int EXPLAIN_REACH = 3;

		/** True if a structure other than {@code group}, which makes this signal type by itself, shows itself near (cx, cz). */
		private boolean explainedByOther(String group, String type, int cx, int cz) {
			for (Map.Entry<String, java.util.Set<Long>> e : presence.entrySet()) {
				if (e.getKey().equals(group) || !Structures.isNatural(e.getKey(), type)) continue;
				java.util.Set<Long> cols = e.getValue();
				for (int dx = -EXPLAIN_REACH; dx <= EXPLAIN_REACH; dx++) {
					for (int dz = -EXPLAIN_REACH; dz <= EXPLAIN_REACH; dz++) {
						if (cols.contains(key(cx + dx, cz + dz))) return true;
					}
				}
			}
			return false;
		}

		/**
		 * One signal (a bed, a furnace...) with its points. Whether it counts as player-made is decided per structure
		 * when building (a village makes its own beds; a mineshaft does not). Pass only lasting signals.
		 */
		public void addSignal(String type, int x, int y, int z, double weight) {
			// only lasting, possibly player-made signals in buckets with structure blocks can ever stop a chain
			if (!countsForZones(type, weight)) return;
			long k = key3(x >> 4, Math.floorDiv(y, BAND), z >> 4);
			if (markerBuckets.get(k) < 0) return; // call add() for the markers first, as Tracker does
			player.computeIfAbsent(k, kk -> new HashMap<>()).merge(type, weight, Double::sum);
		}

		/** One chunk's marker rows (see {@link ChunkPart}). Call it for every chunk before the mobs, the seed and the signals. */
		public void addMarkers(ChunkPart p) {
			for (ChunkPart.Row r : p.markerRows) {
				long k = key3(p.cx, r.band, p.cz);
				markerBuckets.put(k, 1);
				presence.computeIfAbsent(r.name, g -> new java.util.HashSet<>()).add(key(p.cx, p.cz));
				double[] a = perGroup.computeIfAbsent(r.name, g -> new HashMap<>()).computeIfAbsent(k,
					kk -> new double[] {0, 0, Integer.MAX_VALUE, Integer.MIN_VALUE, 0, p.cx, r.band, p.cz});
				a[0] += r.units;
				a[1] += r.anchored;
				if (r.strong) a[4] = 1;
				a[2] = Math.min(a[2], r.minY);
				a[3] = Math.max(a[3], r.maxY);
			}
		}

		/** One chunk's signal rows (see {@link ChunkPart}). Call it after every marker is in, as with {@link #addSignal}. */
		public void addSignals(ChunkPart p) {
			for (ChunkPart.Row r : p.signalRows) {
				long k = key3(p.cx, r.band, p.cz);
				if (markerBuckets.get(k) < 0) continue;
				player.computeIfAbsent(k, kk -> new HashMap<>()).merge(r.name, r.units, Double::sum);
			}
		}

		/** Lasting points in this bucket that neither the structure nor another one right next to it makes by itself. */
		private double playerPoints(String group, long k, int cx, int cz) {
			Map<String, Double> m = player.get(k);
			if (m == null) return 0;
			double sum = 0;
			for (Map.Entry<String, Double> e : m.entrySet()) {
				if (Structures.playerMadeIn(group, e.getKey()) && !explainedByOther(group, e.getKey(), cx, cz)) sum += e.getValue();
			}
			return sum;
		}

		/** Links chunks into zones and decides which are proven. {@code need} is the evidence setting. */
		public StructureZones build(double need) {
			StructureZones out = new StructureZones();
			for (Map.Entry<String, Map<Long, double[]>> ge : perGroup.entrySet()) {
				String group = ge.getKey();
				Map<Long, double[]> chunks = ge.getValue();
				// the buckets as arrays, found through a primitive hash (this loop does ~75 lookups per bucket)
				int m = chunks.size();
				long[] keys = new long[m];
				double[][] arr = new double[m][];
				LongIntHash index = new LongIntHash(m);
				int fill = 0;
				for (Map.Entry<Long, double[]> ce : chunks.entrySet()) {
					keys[fill] = ce.getKey();
					arr[fill] = ce.getValue();
					index.put(keys[fill], fill);
					fill++;
				}
				// buckets with only everyday blocks where players have built: they stay on their own
				boolean[] blocked = new boolean[m];
				if (!player.isEmpty()) {
					for (int i = 0; i < m; i++) blocked[i] = arr[i][1] <= 0 && playerPoints(group, keys[i], (int) arr[i][5], (int) arr[i][7]) >= PLAYER_STOP;
				}
				boolean[] stoppedHere = new boolean[m];
				int[] zoneOf = new int[m];
				java.util.Arrays.fill(zoneOf, -1);
				int[] queue = new int[m]; // every bucket enters once; each zone's members are one stretch of it
				int tail = 0;
				List<Zone> groupZones = new ArrayList<>();
				List<int[]> stretches = new ArrayList<>();
				List<java.util.List<Integer>> blockedByZone = new ArrayList<>();
				java.util.Set<Long> groupTemplates = templateBuckets.get(group);
				for (int s0 = 0; s0 < m; s0++) {
					if (zoneOf[s0] >= 0) continue;
					Zone z = new Zone(out.zones.size(), group);
					out.zones.add(z);
					int zid = groupZones.size();
					groupZones.add(z);
					blockedByZone.add(new ArrayList<>());
					int first = tail, head = tail;
					queue[tail++] = s0;
					zoneOf[s0] = zid;
					while (head < tail) {
						int bi = queue[head++];
						double[] a = arr[bi];
						z.units += a[0];
						z.anchored += a[1];
						if (a[4] > 0) z.strong = true;
						z.minY = Math.min(z.minY, (int) a[2]);
						z.maxY = Math.max(z.maxY, (int) a[3]);
						z.chunks++;
						z.addColumn((int) a[5], (int) a[7]);
						if (groupTemplates != null && groupTemplates.contains(keys[bi])) z.template = true;
						if (blocked[bi]) {
							if (bi == s0) z.blocked = true;
							continue; // a player-built bucket does not pass the link on
						}
						int cx = (int) a[5], band = (int) a[6], cz = (int) a[7];
						for (int dx = -LINK; dx <= LINK; dx++) {
							for (int db = -1; db <= 1; db++) {
								for (int dz = -LINK; dz <= LINK; dz++) {
									int j = index.get(key3(cx + dx, band + db, cz + dz));
									if (j < 0) continue;
									if (blocked[j]) {
										blockedByZone.get(zid).add(j); // recorded once the zone is proven, not here
										continue;
									}
									if (zoneOf[j] >= 0) continue;
									zoneOf[j] = zid;
									queue[tail++] = j;
								}
							}
						}
					}
					stretches.add(new int[] {first, tail});
				}
				for (int zi = 0; zi < groupZones.size(); zi++) {
					Zone z = groupZones.get(zi);
					Map<String, double[]> ev = Map.of(z.group, new double[] {z.units, z.anchored});
					if (z.blocked) {
						z.proven = false;
						continue; // a player-built bucket is never a structure, whatever the seed says
					}
					boolean anchoredEnough = z.strong || z.anchored >= ZONE_ANCHOR
						|| (z.chunks <= 3 && z.anchored >= Math.min(2.0, need))
						|| (Structures.isBulk(z.group) && z.units >= need * Structures.BULK_FACTOR); // a bulky structure can be proven by common blocks alone
					z.proven = anchoredEnough && Structures.best(ev, need) != null;
					if (seedOn && SeedStructures.PLACEABLE.contains(group)) {
						int v = seedVerdict(z);
						if (v > 0) {
							z.proven = true;
							z.seed = 1;
						} else if (v < 0 && !z.template && !(group.equals("ruins") && z.chunks <= 1 && z.strong)) {
							// (a lone desert well, which is not a structure the seed places, keeps its suspicious sand)
							z.proven = false;
							z.seed = -1;
						}
					}
					if (!z.proven) continue;
					for (int j : blockedByZone.get(zi)) {
						if (!stoppedHere[j]) {
							stoppedHere[j] = true;
							// with a seed, a structure that cannot be here was not kept out of anywhere
							if (!seedOn || !SeedStructures.PLACEABLE.contains(group)
								|| seedVerdict(group, (int) arr[j][5], (int) arr[j][7]) >= 0) {
								out.stopped++;
								out.keptOut.putIfAbsent(key((int) arr[j][5], (int) arr[j][7]), group);
							}
						}
					}
					int[] st = stretches.get(zi);
					for (int q = st[0]; q < st[1]; q++) {
						double[] a = arr[queue[q]];
						int cx = (int) a[5], cz = (int) a[7];
						int lo = (int) a[2], hi = (int) a[3];
						for (int dx = -1; dx <= 1; dx++) {
							for (int dz = -1; dz <= 1; dz++) {
								out.addSpan(key(cx + dx, cz + dz), z, lo, hi);
							}
						}
					}
				}
			}
			return out;
		}
	}

	/** Adds a zone's height range over one chunk, widening the range it already has there if they touch. */
	private void addSpan(long chunk, Zone z, int lo, int hi) {
		List<Span> list = cover.computeIfAbsent(chunk, kk -> new ArrayList<>(2));
		for (int i = 0; i < list.size(); i++) {
			Span s = list.get(i);
			if (s.zone() == z && lo <= s.maxY() + 2 * Y_MARGIN && hi >= s.minY() - 2 * Y_MARGIN) {
				list.set(i, new Span(z, Math.min(lo, s.minY()), Math.max(hi, s.maxY())));
				return;
			}
		}
		list.add(new Span(z, lo, hi));
	}

	/**
	 * The proven structure an area at this spot belongs to (the one with the most evidence), or null. The height is
	 * checked against the zone's markers in this chunk and the chunks around it, not the whole zone.
	 */
	public Zone at(double x, double y, double z) {
		List<Span> list = cover.get(key((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4));
		if (list == null) return null;
		Zone best = null;
		for (Span s : list) {
			if (y < s.minY() - Y_MARGIN || y > s.maxY() + Y_MARGIN) continue;
			Zone zn = s.zone();
			if (best == null || zn.units > best.units) best = zn;
		}
		return best;
	}

	/**
	 * Every proven structure covering this spot (at its height), most evidence first. An area can sit in two at once,
	 * like a village above a mineshaft; the caller decides which one the area belongs to (see Structures#explained).
	 */
	public List<Zone> allAt(double x, double y, double z) {
		List<Span> list = cover.get(key((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4));
		List<Zone> out = new ArrayList<>(2);
		if (list == null) return out;
		for (Span s : list) {
			if (y < s.minY() - Y_MARGIN || y > s.maxY() + Y_MARGIN || out.contains(s.zone())) continue;
			out.add(s.zone());
		}
		out.sort((a, b) -> Double.compare(b.units, a.units));
		return out;
	}

	public boolean isEmpty() {
		return cover.isEmpty();
	}

	public List<Zone> all() {
		return zones;
	}

	public int provenCount() {
		int n = 0;
		for (Zone z : zones) if (z.proven) n++;
		return n;
	}

	/** Chunk columns a structure chain stopped at because players built there (key(cx, cz) to the structure), for the chunk map. */
	public Map<Long, String> keptOut() {
		return keptOut;
	}

	/** How many player-built buckets a structure chain stopped at in the last build (for the Detection page). */
	public int stoppedBuckets() {
		return stopped;
	}
}
