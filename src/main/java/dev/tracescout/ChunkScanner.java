package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.material.FluidState;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Chunk scanning engine: scan queue management, fast/deep chunk passes, shape solving, roof/lit/sign scans, and
 * chunk/block packet hooks. The block tables live in {@link BlockTables} and the slow deep heuristics
 * (backfill, ore gap, crops, ice highways) in {@link DeepHeuristics}.
 */
final class ChunkScanner {
	/** Most markers kept per chunk and structure, by strength: strong, signature, common. */
	private static final int[] MARKER_CAPS = {16, 32, 24};
	static final int CHUNK_SIGNAL_CAP = 600;
	/**
	 * How long a chunk and its 8 neighbours must have been loaded before block changes in it are reported. Freshly
	 * generated terrain keeps changing for a while after it arrives (the server finishes structures across chunk borders,
	 * cleans up half-placed beds and doors, settles water), which used to show up as "removed near unknown".
	 */
	private static final int SETTLE_TICKS = 20 * 20;
	/** Above this speed (blocks per tick, about 12 blocks a second) the chunks ahead are scanned first. */
	private static final double FAST = 0.6;

	/** Air or ladder, for the shape and fill passes: a ladder-filled shaft has no air blocks but is still a shaft. */
	private static final Predicate<BlockState> IS_AIR_OR_LADDER = s -> s.isAir() || s.is(Blocks.LADDER);
	private static final Predicate<BlockState> IS_PORTAL = s -> s.is(Blocks.NETHER_PORTAL) || s.is(Blocks.END_PORTAL);
	private static final Predicate<BlockState> IS_ICE = s -> s.is(Blocks.BLUE_ICE) || s.is(Blocks.PACKED_ICE);
	/** Sections with no stone cannot hold a backfill run, so the combined rock pass skips them for backfill. */
	private static final Predicate<BlockState> IS_STONE = s -> s.is(Blocks.STONE);
	private static final Predicate<BlockState> IS_DEEPSLATE = s -> s.is(Blocks.DEEPSLATE);
	private static final Predicate<BlockState> IS_FLOWING = s -> {
		FluidState f = s.getFluidState();
		return !f.isEmpty() && !f.isSource();
	};

	private final Tracker t;
	private final BlockTables tables;
	private final DeepHeuristics deepHeuristics = new DeepHeuristics();
	private final ShapeSolver solver = new ShapeSolver();
	private final ShapeSolver.Options shapeOptions = new ShapeSolver.Options();
	private final List<ShapeSolver.Hit> hitBuffer = new ArrayList<>();
	/** Off-thread deep scanner, created lazily on the first off-thread deep scan. */
	private DeepScanWorker worker;
	/** Block classes of a section's palette, filled once per section for the shape pass. */
	private final byte[] paletteCls = new byte[256];
	private Set<String> knownNames = new HashSet<>();
	private String selfName = "";

	private final Predicate<BlockState> isAnchor;

	/** Current interval of the nearby-chunk placement watch, in ticks (0 when not watching). */
	private int watchTicks = 0;
	/** Bumped when the list of player names changes, so signs are read again. */
	private int namesVersion = 0;
	/** The scan radius the due sets were last filled for; a bigger one needs the whole square added again. */
	private int lastRadius = 0;
	// running averages of how long one chunk scan takes, used to keep each tick inside the budget
	private long fastAvgNs = 0, deepAvgNs = 0, deepCredit = 0;
	/** True once a block update has come through the hook this session (then the nearby-chunk rescans are not needed). */
	private boolean eventsSeen = false;
	/** True once a chunk arrival has come through the hook this session. Until then nothing feeds the due sets, so the timed sweep stays on. */
	private boolean chunkHookSeen = false;

	ChunkScanner(Tracker t) {
		this.t = t;
		this.tables = new BlockTables(t);
		this.isAnchor = s -> t.templates.isAnchor(s.getBlock());
	}

	void onReset() {
		tables.onReset(); // marker lists depend on the dimension, so rebuild them
	}

	double deepScanMs() {
		return deepAvgNs / 1_000_000.0;
	}

	double fastScanMs() {
		return fastAvgNs / 1_000_000.0;
	}

	boolean blockHookWorking() {
		return eventsSeen;
	}

	/** True if this block state is a block that indicates building (used by the terrain delta). */
	boolean isBuilt(BlockState st) {
		return tables.isBuilt(st);
	}

	void ensureWeights(Config cfg) {
		tables.ensureWeights(cfg);
	}

	/** Forget when each chunk was last scanned so everything is rescanned right away (used after weight changes). */
	void rescanAll() {
		t.state.resetGen++; // in-flight deep scans were built with the old weights: discard them on drain
		for (Tracker.ChunkData d : t.state.chunks.values()) {
			d.fastAt = Tracker.NEVER;
			d.deepAt = Tracker.NEVER;
		}
		t.state.queue.clear();
		t.state.deepQueue.clear();
		t.state.forceRebuild = true;
		t.state.lastPcx = Integer.MIN_VALUE;
		// inFlightDeep is intentionally NOT cleared here: an in-flight scan is tracked until it drains (which discards
		// it via the bumped resetGen and removes it from the set). Clearing now would let refillQueue re-queue a chunk
		// whose old scan is still running, and that old scan's drain would then drop the new scan's tracking entry.
	}

	// ----------------------------------------------------------- queue & budget

	private record QItem(ChunkPos cp, int age, double d) {}

	/** True if another (non-friend) player is loaded within {@code blocks} of you, horizontally. */
	private static boolean otherPlayerNear(ClientLevel level, LocalPlayer self, double blocks, Config cfg) {
		double b2 = blocks * blocks;
		for (Player p : level.players()) {
			if (p == self) continue;
			double dx = p.getX() - self.getX(), dz = p.getZ() - self.getZ();
			if (dx * dx + dz * dz <= b2 && !cfg.friends.contains(p.getName().getString().toLowerCase(Locale.ROOT))) return true;
		}
		return false;
	}

	// a border step is only worth the cheap row/column add when the previous chunk position was
	// one chunk away; after a world change, teleport or dimension change it is stale or far away, so the
	// whole square has to be added to the due sets instead
	static boolean borderCrossing(int oldPcx, int oldPcz, int pcx, int pcz) {
		return oldPcx != Integer.MIN_VALUE && Math.abs(pcx - oldPcx) <= 1 && Math.abs(pcz - oldPcz) <= 1;
	}

	void updateQueueIfNeeded(ClientLevel level, LocalPlayer player, int pcx, int pcz, Config cfg) {
		// a bigger scan radius brings chunks into range that are already loaded: add the whole square to the due sets
		int radiusNow = Math.max(1, cfg.radiusChunks);
		if (radiusNow > lastRadius) t.state.lastPcx = Integer.MIN_VALUE;
		lastRadius = radiusNow;
		boolean moved = pcx != t.state.lastPcx || pcz != t.state.lastPcz;
		if (moved || t.state.tickCount % 40 == 1 || (t.state.queue.isEmpty() && t.state.deepQueue.isEmpty() && t.state.tickCount % 20 == 10)) { // not on the rebuild tick
			// on a border crossing, add just the new row/column to the due sets
			// only when the previous chunk was one away; a stale position (after a world
			// change) or a big move (teleport, dimension change) adds the whole square instead
			if (moved) {
				if (borderCrossing(t.state.lastPcx, t.state.lastPcz, pcx, pcz)) addBorderToDueSet(level, t.state.lastPcx, t.state.lastPcz, pcx, pcz, cfg);
				else addSquareToDueSet(level, pcx, pcz, cfg);
			}
			t.state.lastPcx = pcx;
			t.state.lastPcz = pcz;
			try {
				long tq = System.nanoTime();
				refillQueue(level, player, pcx, pcz, cfg);
				Perf.part(Perf.QUEUE, System.nanoTime() - tq);
			} catch (RuntimeException e) {
				Perf.error("queue", e);
			}
		}
	}

	/** Scans queued chunks within the tick's time budget and returns the budget (ns) used for downstream work. */
	long runBudget(ClientLevel level, Config cfg) {
		drainWorker(level); // apply any off-thread deep results before this tick's scans
		long t0 = System.nanoTime();
		long budgetNs = (long) (Perf.budgetMs(cfg) * 1_000_000L);
		long deadline = t0 + budgetNs;
		int fastDone = 0, deepDone = 0;
		while (true) {
			boolean deep;
			long est;
			if (!t.state.queue.isEmpty()) {
				deep = false;
				est = fastAvgNs;
			} else if (!t.state.deepQueue.isEmpty()) {
				deep = true;
				est = deepAvgNs;
			} else {
				break;
			}
			long left = deadline - System.nanoTime();
			int done = fastDone + deepDone;
			if (done > 0 && est > left) break;
			if (deep && done == 0 && est > budgetNs) {
				if (deepCredit < est) {
					deepCredit = Math.min(deepCredit + budgetNs, 2 * est);
					break;
				}
				deepCredit -= est;
			}
			ChunkPos cp = deep ? t.state.deepQueue.pollFirst() : t.state.queue.pollFirst();
			long s0 = System.nanoTime();
			try {
				scanChunk(level, cp, cfg, deep);
			} catch (RuntimeException e) {
				Perf.error(deep ? "deep scan" : "scan", e);
				long key = Util.key(cp.x(), cp.z());
				Tracker.ChunkData cd = t.state.chunks.computeIfAbsent(key, k -> {
					Tracker.ChunkData d = new Tracker.ChunkData();
					d.resetGen = t.state.resetGen;
					return d;
				});
				// a scan that throws must not be retried on every refill: take the chunk out of the due set
				if (deep) {
					cd.deepAt = t.state.tickCount;
					t.state.dueDeep.remove(key);
				} else {
					cd.fastAt = t.state.tickCount;
					t.state.dueFast.remove(key);
				}
			}
			long dt = System.nanoTime() - s0;
			if (deep) {
				deepAvgNs = deepAvgNs == 0 ? dt : (deepAvgNs * 7 + dt) / 8;
				deepDone++;
			} else {
				fastAvgNs = fastAvgNs == 0 ? dt : (fastAvgNs * 7 + dt) / 8;
				fastDone++;
			}
			if (System.nanoTime() >= deadline) break;
		}
		Perf.recordTick(System.nanoTime() - t0, fastDone + deepDone, deepDone, cfg);
		Perf.part(Perf.SCAN, System.nanoTime() - t0);
		return budgetNs;
	}

	// after a world change, teleport or dimension change the whole scan square enters range;
	// add every loaded chunk in it to the due sets, the same as the periodic refill does
	private void addSquareToDueSet(ClientLevel level, int pcx, int pcz, Config cfg) {
		int r = Math.max(1, cfg.radiusChunks);
		for (int x = pcx - r; x <= pcx + r; x++) {
			for (int z = pcz - r; z <= pcz + r; z++) {
				if (level.hasChunk(x, z)) {
					long key = Util.key(x, z);
					t.state.dueFast.add(key);
					t.state.dueDeep.add(key);
				}
			}
		}
	}

	// when you cross a chunk border, only the new row and/or column enter the scan square; add just
	// those to the due sets instead of sweeping the whole square
	private void addBorderToDueSet(ClientLevel level, int oldPcx, int oldPcz, int pcx, int pcz, Config cfg) {
		int r = Math.max(1, cfg.radiusChunks);
		if (pcx > oldPcx) {
			for (int x = oldPcx + r + 1; x <= pcx + r; x++) addBorderLineToDueSet(level, x, pcz, r, true);
		} else if (pcx < oldPcx) {
			for (int x = pcx - r; x <= oldPcx - r - 1; x++) addBorderLineToDueSet(level, x, pcz, r, true);
		}
		if (pcz > oldPcz) {
			for (int z = oldPcz + r + 1; z <= pcz + r; z++) addBorderLineToDueSet(level, pcx, z, r, false);
		} else if (pcz < oldPcz) {
			for (int z = pcz - r; z <= oldPcz - r - 1; z++) addBorderLineToDueSet(level, pcx, z, r, false);
		}
	}

	private void addBorderLineToDueSet(ClientLevel level, int x, int z, int r, boolean column) {
		// one line of the square is 2r+1 chunks; never add more than that in a single call
		int added = 0, max = 2 * r + 1;
		for (int i = -r; i <= r; i++) {
			int cx = column ? x : x + i;
			int cz = column ? z + i : z;
			if (level.hasChunk(cx, cz) && added < max) {
				long key = Util.key(cx, cz);
				t.state.dueFast.add(key);
				t.state.dueDeep.add(key);
				added++;
			}
		}
	}

	private void refillQueue(ClientLevel level, LocalPlayer player, int pcx, int pcz, Config cfg) {
		int r = Math.max(1, cfg.radiusChunks);
		// Placement watching rescans nearby chunks every few seconds. Placements are credited to other players, so when
		// nobody else is around the watch runs at a quarter of the rate (it still notices changes, just later).
		int watchSeconds = Math.max(1, cfg.placementWatchSeconds);
		if (cfg.slowWatchWhenAlone && !otherPlayerNear(level, player, (cfg.placementWatchChunks + 4) * 16.0, cfg)) watchSeconds *= 4;
		boolean watching = cfg.trackPlacements && !(cfg.useBlockEvents && eventsSeen);
		watchTicks = watching ? Math.min(cfg.rescanSeconds * 20, Math.max(20, watchSeconds * 20)) : 0;

		// drop data for chunks that are now out of range or unloaded
		boolean dropped = false;
		Iterator<Map.Entry<Long, Tracker.ChunkData>> it = t.state.chunks.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<Long, Tracker.ChunkData> en = it.next();
			int kx = Util.keyX(en.getKey()), kz = Util.keyZ(en.getKey());
			if (Math.abs(kx - pcx) > r + 1 || Math.abs(kz - pcz) > r + 1 || !level.hasChunk(kx, kz)) {
				it.remove();
				dropped = true;
			}
		}
		if (dropped) t.dataChanged();

		List<ChunkPos> fast = new ArrayList<>();
		List<ChunkPos> deep = new ArrayList<>();
		int maxAge = cfg.rescanSeconds * 20;
		int deepAge = cfg.deepScanSeconds * 20;
		int deepNear = Math.max(20, cfg.deepScanSeconds / 4) * 20;
		// once the block-update hook is working, every change in a loaded chunk arrives as a packet, so a
		// chunk only needs rescanning when the server resends it (a new LevelChunk) or the safety rescan is due;
		// without the hook the old timers run as before.
		boolean onChange = cfg.useBlockEvents && eventsSeen && chunkHookSeen;
		int safetyAge = cfg.rescanMinutes > 0 ? cfg.rescanMinutes * 60 * 20 : 0;
		// drop due entries that are now out of range, so the due sets stay small
		t.state.dueFast.removeIf(k -> Math.abs(Util.keyX(k) - pcx) > r + 1 || Math.abs(Util.keyZ(k) - pcz) > r + 1);
		t.state.dueDeep.removeIf(k -> Math.abs(Util.keyX(k) - pcx) > r + 1 || Math.abs(Util.keyZ(k) - pcz) > r + 1);
		if (onChange) {
			// build the lists only from the chunks that are due (loaded, resent, or safety-rescan due),
			// not from a sweep of the whole square
			// a chunk whose blocks changed since its last deep scan is due again, at most once per "Deep scan every" (the
			// hook keeps the fast list current, but shapes, lights, built blocks and portals come from the deep scan)
			for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
				Tracker.ChunkData cd = en.getValue();
				if (cd.deepDirty && cd.deepAt != Tracker.NEVER && t.state.tickCount - cd.deepAt > deepAge && !t.state.inFlightDeep.contains(en.getKey())) t.state.dueDeep.add(en.getKey());
			}
			for (Long key : t.state.dueFast) {
				int cx = Util.keyX(key), cz = Util.keyZ(key);
				if (Math.abs(cx - pcx) <= r && Math.abs(cz - pcz) <= r && level.hasChunk(cx, cz)) {
					fast.add(new ChunkPos(cx, cz));
				}
			}
			for (Long key : t.state.dueDeep) {
				int cx = Util.keyX(key), cz = Util.keyZ(key);
				// a chunk whose deep scan is already in flight is not re-queued here (it drains and re-queues itself)
				if (Math.abs(cx - pcx) <= r && Math.abs(cz - pcz) <= r && level.hasChunk(cx, cz) && !t.state.inFlightDeep.contains(key)) {
					deep.add(new ChunkPos(cx, cz));
				}
			}
			// rescan chunks that have had blocks change since their last scan, in addition to the safety
			// rescan. A chunk already in the due set was queued above, so it is not added again here (no chunk is
			// queued twice). The minimum ages keep a farm's constant block updates from rescanning its chunk over
			// and over. A chunk that has never been scanned (fastAt / deepAt == NEVER) is always due; the check
			// comes first because tickCount - NEVER overflows.
			for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
				int cx = Util.keyX(en.getKey()), cz = Util.keyZ(en.getKey());
				if (Math.abs(cx - pcx) > r || Math.abs(cz - pcz) > r) continue;
				long key = en.getKey();
				Tracker.ChunkData cd = en.getValue();
				boolean fastDue = cd.fastAt == Tracker.NEVER
					|| (safetyAge > 0 && t.state.tickCount - cd.fastAt > safetyAge)
					|| (cd.changedAt != Tracker.NEVER && cd.changedAt > cd.fastAt && t.state.tickCount - cd.fastAt >= 100);
				if (fastDue && !t.state.dueFast.contains(key)) fast.add(new ChunkPos(cx, cz));
				boolean deepDue = cd.deepAt == Tracker.NEVER
					|| (safetyAge > 0 && t.state.tickCount - cd.deepAt > safetyAge)
					|| (cd.changedAt != Tracker.NEVER && cd.changedAt > cd.deepAt && t.state.tickCount - cd.deepAt >= deepNear);
				if (deepDue && !t.state.dueDeep.contains(key) && !t.state.inFlightDeep.contains(key)) deep.add(new ChunkPos(cx, cz));
			}
		} else {
			for (int dx = -r; dx <= r; dx++) {
				for (int dz = -r; dz <= r; dz++) {
					int cx = pcx + dx, cz = pcz + dz;
					if (!level.hasChunk(cx, cz)) continue;
					long key = Util.key(cx, cz);
					Tracker.ChunkData cd = t.state.chunks.get(key);
					int ring = Math.max(Math.abs(dx), Math.abs(dz));
					int age = maxAge;
					// with the block-update hook working, placements arrive as they happen; no need to keep rescanning
					if (cfg.trackPlacements && ring <= cfg.placementWatchChunks && !(cfg.useBlockEvents && eventsSeen)) {
						age = Math.min(maxAge, Math.max(20, watchSeconds * 20));
					}
					if (cd == null || cd.fastAt == Tracker.NEVER || t.state.dueFast.contains(key) || t.state.tickCount - cd.fastAt > age) fast.add(new ChunkPos(cx, cz));
					int dAge = ring <= 2 ? Math.min(deepAge, deepNear) : deepAge;
					if ((cd == null || cd.deepAt == Tracker.NEVER || t.state.dueDeep.contains(key) || t.state.tickCount - cd.deepAt > dAge) && !t.state.inFlightDeep.contains(key)) deep.add(new ChunkPos(cx, cz));
				}
			}
		}
		// Travelling fast: rank chunks by how close they are to where you will be in 3 seconds, and leave out deep scans
		// of chunks behind you (you will be gone before they matter). At walking speed this is the plain nearest-first.
		double sp = Math.hypot(t.state.velX, t.state.velZ);
		boolean ahead = cfg.scanAhead && sp > FAST;
		double fx = ahead ? (player.getX() + t.state.velX * 60) / 16.0 : pcx, fz = ahead ? (player.getZ() + t.state.velZ * 60) / 16.0 : pcz;
		if (ahead) {
			double ux = t.state.velX / sp, uz = t.state.velZ / sp;
			deep.removeIf(c -> {
				double dx = c.x() - pcx, dz = c.z() - pcz;
				return dx * ux + dz * uz < -1.0 && Math.max(Math.abs(dx), Math.abs(dz)) > 2;
			});
		}
		// sort keys are worked out once per chunk (not looked up again on every one of the n log n comparisons)
		List<QItem> fi = new ArrayList<>(fast.size());
		for (ChunkPos c : fast) {
			Tracker.ChunkData cd = t.state.chunks.get(Util.key(c.x(), c.z()));
			fi.add(new QItem(c, cd == null ? Integer.MIN_VALUE : cd.fastAt, (c.x() - fx) * (c.x() - fx) + (c.z() - fz) * (c.z() - fz)));
		}
		fi.sort((a, b) -> a.age() != b.age() ? Integer.compare(a.age(), b.age()) : Double.compare(a.d(), b.d()));
		List<QItem> di = new ArrayList<>(deep.size());
		for (ChunkPos c : deep) di.add(new QItem(c, 0, (c.x() - fx) * (c.x() - fx) + (c.z() - fz) * (c.z() - fz)));
		di.sort((a, b) -> Double.compare(a.d(), b.d()));
		t.state.queue.clear();
		for (QItem q : fi) t.state.queue.add(q.cp());
		t.state.deepQueue.clear();
		for (QItem q : di) t.state.deepQueue.add(q.cp());
	}

	// ------------------------------------------------------------- scanning

	private void scanChunk(ClientLevel level, ChunkPos cp, Config cfg, boolean deep) {
		if (!level.hasChunk(cp.x(), cp.z())) return;
		LevelChunk chunk = level.getChunk(cp.x(), cp.z());
		long key = Util.key(cp.x(), cp.z());
		Tracker.ChunkData data = t.state.chunks.computeIfAbsent(key, k -> {
			Tracker.ChunkData d = new Tracker.ChunkData();
			d.resetGen = t.state.resetGen;
			return d;
		});
		// a scanned chunk is no longer due
		if (deep) {
			scanDeep(level, chunk, cp, cfg, data); // scanDeep clears the due set itself, or keeps it due when the worker queue is full
		} else {
			scanFast(level, chunk, cp, cfg, data);
			t.state.dueFast.remove(key);
		}
	}

	/** True when all 8 chunks around this one are loaded. */
	private static boolean neighboursLoaded(ClientLevel level, int cx, int cz) {
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++) {
				if ((dx != 0 || dz != 0) && !level.hasChunk(cx + dx, cz + dz)) return false;
			}
		}
		return true;
	}

	/** True when this chunk and all 8 neighbours are loaded and have been for at least SETTLE_TICKS. */
	private boolean settled(ClientLevel level, ChunkPos cp) {
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++) {
				int cx = cp.x() + dx, cz = cp.z() + dz;
				if (!level.hasChunk(cx, cz)) return false;
				Tracker.ChunkData n = t.state.chunks.get(Util.key(cx, cz));
				if (n == null || n.loadedAt == Tracker.NEVER || t.state.tickCount - n.loadedAt < SETTLE_TICKS) return false;
				if (n.ref == null || n.ref.get() != level.getChunk(cx, cz)) return false; // neighbour was reloaded
			}
		}
		return true;
	}

	static long markerListFp(List<Tracker.Marker> list) {
		long h = Fp.start(list.size());
		for (Tracker.Marker m : list) {
			h = Fp.mix(h, m.pos().asLong());
			h = Fp.mix(h, m.group().hashCode() * 31L + Float.floatToIntBits(m.units()));
		}
		return h;
	}

	private static int hashSignals(List<Tracker.Signal> list) {
		int h = list.size();
		for (Tracker.Signal s : list) h = h * 31 + Long.hashCode(s.pos().asLong()) + s.type().hashCode();
		return h;
	}

	private static void capSignals(List<Tracker.Signal> out) {
		if (out.size() <= CHUNK_SIGNAL_CAP) return;
		out.sort(Comparator.comparingDouble((Tracker.Signal s) -> -s.weight()));
		out.subList(CHUNK_SIGNAL_CAP, out.size()).clear();
	}

	/** Fast pass: only the blocks that have points, and signs. */
	private void scanFast(ClientLevel level, LevelChunk chunk, ChunkPos cp, Config cfg, Tracker.ChunkData data) {
		long now = System.currentTimeMillis();
		List<Tracker.Signal> out = new ArrayList<>();
		LevelChunkSection[] sections = chunk.getSections();
		int minSec = level.getMinSectionY();
		double doubleChestW = cfg.weights.getOrDefault("minecraft:double_chest", 0.0);
		boolean overworld = t.dim.endsWith("overworld");
		int bx = cp.getMinBlockX(), bz = cp.getMinBlockZ();

		// Until the deep pass has been here, the quick pass also collects structure markers. Otherwise a far trial
		// chamber's chests and copper are scored (and remembered) long before its spawners and vaults are seen.
		boolean wantMarkers = data.deepAt == Tracker.NEVER && tables.anyMarker && cfg.suppressStructures;
		List<Tracker.Marker> markers = wantMarkers ? new ArrayList<>() : null;
		int[] markerCounts = wantMarkers ? new int[Math.max(1, tables.markerGroupCount) * 3] : null;
		if (tables.anyWeighted || wantMarkers) {
			for (int i = 0; i < sections.length; i++) {
				LevelChunkSection sec = sections[i];
				if (sec == null || sec.hasOnlyAir()) continue;
				boolean weighted = tables.anyWeighted && sec.maybeHas(tables.isWeighted);
				boolean marked = wantMarkers && sec.maybeHas(tables.isMarker);
				if (!weighted && !marked) continue;
				int baseY = (minSec + i) << 4;
				// read the section's blocks straight from its packed storage when the fast reader works;
				// null falls back to the normal per-block lookup
				SectionReader.View view = cfg.fastSectionReads ? SectionReader.read(sec) : null;
				// Most of a section is long runs of the same block (stone, deepslate, air), so remember the last
				// block that had no points and skip the map lookup while it repeats.
				Block lastMiss1 = null, lastMiss2 = null;
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							BlockState st = view != null ? view.stateAt(x, y, z) : sec.getBlockState(x, y, z);
							Block b = st.getBlock();
							if (b == lastMiss1 || b == lastMiss2) continue;
							BlockTables.BlockMeta meta = tables.blockMeta.get(b);
							boolean hasW = weighted && meta != null && meta.weighted();
							String[] groups = marked && meta != null ? meta.markerGroups() : null;
							if (!hasW && groups == null) {
								lastMiss2 = lastMiss1;
								lastMiss1 = b;
								continue;
							}
							if (groups != null) addMarkers(meta, bx + x, baseY + y, bz + z, markers, markerCounts);
							if (!hasW) continue;
							Tracker.Signal sg = blockSignal(st, meta, bx + x, baseY + y, bz + z, now, doubleChestW, overworld, cfg);
							if (sg != null) out.add(sg);
						}
					}
				}
			}
		}
		if (wantMarkers && markerListFp(markers) != data.markerFp()) {
			data.markers = markers;
			t.dataChanged();
		}
		if (cfg.detectSigns) {
			// reading sign text goes through reflection for every sign, so it is not repeated on every quick rescan
			boolean stale = data.signsAt == Tracker.NEVER || data.ref == null || data.ref.get() != chunk || data.signsNames != namesVersion
				|| data.signsSig != tables.scanSig || t.state.tickCount - data.signsAt >= Math.max(2, cfg.rescanSeconds) * 20;
			if (stale) {
				List<Tracker.Signal> signs = new ArrayList<>();
				data.hasSigns = scanSigns(chunk, cfg, now, signs);
				data.signs = signs;
				data.signsAt = t.state.tickCount;
				data.signsNames = namesVersion;
				data.signsSig = tables.scanSig;
			}
			out.addAll(data.signs);
		} else {
			data.hasSigns = false;
			data.signs = List.of();
		}
		capSignals(out);

		// Only diff against the previous scan when it is a trustworthy baseline: same LevelChunk object (a reloaded or
		// resent chunk is a new object and would look like everything was just placed), same settings, and recent enough.
		boolean sameChunk = data.ref != null && data.ref.get() == chunk;
		if (!sameChunk || data.loadedAt == Tracker.NEVER) data.loadedAt = t.state.tickCount;
		// the last scan must be recent; "recent" stretches with the watch interval (it is longer when you are alone)
		int baseline = Math.max(Math.max(1, cfg.placementBaselineSeconds) * 20, watchTicks + 40);
		boolean baselineOk = sameChunk && data.fastAt != Tracker.NEVER
			&& t.state.tickCount - data.fastAt <= baseline && data.sig == tables.scanSig
			&& settled(level, cp);
		if (cfg.trackPlacements && baselineOk && (!data.fast.isEmpty() || !out.isEmpty())) {
			t.detectPlacements(level, data.fast, out, cfg);
		}
		int h = hashSignals(out);
		// the list's weight sum, so the rebuild can tell a changed chunk from an unchanged one without
		// re-adding every signal's weight
		double w = 0;
		for (Tracker.Signal s : out) w += s.weight();
		if (h != data.fastHash || w != data.fastW) {
			data.contentVersion++;
			data.fastHash = h;
			t.dataChanged();
		}
		data.fastW = w;
		data.setFast(out);
		data.ref = new WeakReference<>(chunk);
		data.fastAt = t.state.tickCount;
		data.sig = tables.scanSig;
	}

	/**
	 * The signal a block gives, or null. Shared by the chunk scan and the block-update hook so both judge a block the
	 * same way (double chests and beds count once, torches only deep underground in the Overworld).
	 */
	private Tracker.Signal blockSignal(BlockState st, BlockTables.BlockMeta meta, int wx, int wy, int wz, long now, double doubleChestW, boolean overworld, Config cfg) {
		if (meta == null || !meta.weighted()) return null;
		double w = meta.weight();
		String key = meta.key();
		Block b = st.getBlock();
		if (b instanceof ChestBlock && st.hasProperty(ChestBlock.TYPE)) {
			if (st.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
				// both halves of a double chest are seen; each carries half, so the chest counts once
				if (doubleChestW > 0) {
					w = doubleChestW / 2;
					key = "minecraft:double_chest";
				} else if (w < 0.01) {
					return null;
				}
				// double chests switched off: each half counts as an ordinary chest
			} else if (w < 0.01) {
				return null; // single chests disabled, only double chests enabled
			}
		}
		// torches and lanterns only count deep underground in the overworld (surface lighting is everywhere)
		if (overworld && wy > cfg.undergroundLightMaxY && key.equals("tracescout:underground_light")) return null;
		// obsidian: deep in the Overworld it forms where lava meets water, and the End is full of it
		if (key.equals("minecraft:obsidian") && ((overworld && wy < cfg.obsidianMinY) || t.dim.endsWith("the_end"))) return null;
		return new Tracker.Signal(new BlockPos(wx, wy, wz), key, w, now, false);
	}

	/** Adds a structure marker block for each structure it belongs to, up to the per-chunk caps per strength. */
	private static void addMarkers(BlockTables.BlockMeta meta, int wx, int wy, int wz, List<Tracker.Marker> markers, int[] markerCounts) {
		String[] groups = meta.markerGroups();
		float[] units = meta.markerUnits();
		int[] gidx = meta.markerGroupIdx();
		if (units == null || gidx == null) return;
		for (int gi = 0; gi < groups.length; gi++) {
			float u = units[gi];
			int tier = Structures.tierOf(u);
			int slot = gidx[gi] * 3 + tier;
			if (slot < markerCounts.length && ++markerCounts[slot] <= MARKER_CAPS[tier]) {
				markers.add(new Tracker.Marker(new BlockPos(wx, wy, wz), groups[gi], u));
			}
		}
	}

	/**
	 * Deep pass: shapes, lit areas, built blocks, roof, ice, portals and structure markers.
	 * Builds an immutable snapshot on the main thread, runs the block-derived core off-thread (or inline
	 * when off-thread scans are off), then finishes on the main thread with the light-based and
	 * structure-anchor signals, which never run off-thread.
	 */
	private void scanDeep(ClientLevel level, LevelChunk chunk, ChunkPos cp, Config cfg, Tracker.ChunkData data) {
		long key = Util.key(cp.x(), cp.z());
		ChunkSnapshot s = buildSnapshot(level, chunk, cp, cfg, data);
		List<Tracker.Signal> slowIn = s.slowReuse ? data.slowSignals : null;
		if (cfg.offThreadDeepScan) {
			if (!worker().submit(s, slowIn)) return; // queue full: the chunk stays due and is retried next tick
			t.state.dueDeep.remove(key); // in flight; the drained result applies it
			t.state.inFlightDeep.add(key); // tracked until the result drains, so refillQueue does not re-queue it
		} else {
			completeScan(s, scanCore(s, deepHeuristics, solver, shapeOptions, hitBuffer, slowIn), level, data);
			t.state.dueDeep.remove(key);
		}
	}

	/** Creates the off-thread scanner on first use (main thread only). */
	private DeepScanWorker worker() {
		DeepScanWorker w = worker;
		if (w == null) worker = w = new DeepScanWorker();
		return w;
	}

	/** Applies finished off-thread deep results to the tracker (main thread only). */
	private void drainWorker(ClientLevel level) {
		DeepScanWorker w = worker;
		if (w == null) return;
		w.drain(r -> {
			t.state.inFlightDeep.remove(r.key); // the scan is done, whether applied, dropped, failed, or stale
			if (r.signals == null) { // failed sentinel from worker exception: suppress immediate retries like runBudget
				if (r.resetGen == t.state.resetGen) {
					Tracker.ChunkData data = t.state.chunks.get(r.key);
					if (data != null) data.deepAt = t.state.tickCount;
					t.state.dueDeep.remove(r.key);
				}
				return;
			}
			ChunkSnapshot s = r.snapshot;
			if (!level.hasChunk(s.chunkX, s.chunkZ)) return; // chunk gone: do not force a load to apply an old result
			if (r.resetGen != t.state.resetGen) return; // stale: a reset or rescan bumped the generation since the snapshot
			Tracker.ChunkData data = t.state.chunks.get(r.key);
			if (data == null) return;
			completeScan(s, r, level, data);
		});
	}

	/** Copies one chunk's blocks and everything the core needs into an immutable snapshot (main thread). */
	private ChunkSnapshot buildSnapshot(ClientLevel level, LevelChunk chunk, ChunkPos cp, Config cfg, Tracker.ChunkData data) {
		long now = System.currentTimeMillis();
		int minSec = level.getMinSectionY();
		int minY = level.getMinY(), maxY = level.getMaxY();
		int[] strip = stripRange(level, cfg);
		boolean overworld = t.dim.endsWith("overworld");
		boolean nether = t.dim.endsWith("the_nether");
		boolean portalsOn = cfg.detectPortals;
		double portalW = portalsOn ? cfg.weights.getOrDefault("tracescout:nether_portal", 0.0) : 0.0;
		double iceW = cfg.detectIce ? cfg.weights.getOrDefault("tracescout:ice_highway", 0.0) : 0.0;
		double builtW = cfg.detectBuilt ? cfg.weights.getOrDefault("tracescout:built_blocks", 0.0) : 0.0;
		double litW = cfg.detectLit ? cfg.weights.getOrDefault("tracescout:lit_cave", 0.0) : 0.0;
		double roofW = cfg.detectNetherRoof ? cfg.weights.getOrDefault("tracescout:nether_roof", 0.0) : 0.0;
		double stripW = cfg.detectStrips ? cfg.weights.getOrDefault("tracescout:strip_mine", 0.0) : 0.0;
		double stairW = cfg.detectStairs ? cfg.weights.getOrDefault("tracescout:stair_mine", 0.0) : 0.0;
		double shaftW = cfg.detectShafts ? cfg.weights.getOrDefault("tracescout:shaft", 0.0) : 0.0;
		double wideW = cfg.detectWide ? cfg.weights.getOrDefault("tracescout:wide_tunnel", 0.0) : 0.0;
		boolean cropsOn = cfg.detectCrops;
		boolean backfillOn = cfg.detectBackfill;
		boolean oreGapOn = cfg.detectOreGap;
		int slowFlags = (backfillOn ? 1 : 0) | (oreGapOn ? 2 : 0);
		boolean slowReuse = slowFlags != 0 && data.slowSignals != null && data.slowFlags == slowFlags
			&& !data.deepDirty && data.slowRef != null && data.slowRef.get() == chunk && now - data.slowAt < DeepHeuristics.SLOW_PASS_MS;

		LevelChunkSection[] sections = chunk.getSections();
		ChunkSnapshot.SectionData[] snapshot = new ChunkSnapshot.SectionData[sections.length];
		boolean fast = cfg.fastSectionReads;
		for (int i = 0; i < sections.length; i++) {
			LevelChunkSection sec = sections[i];
			if (sec == null || sec.hasOnlyAir()) { snapshot[i] = null; continue; }
			int flags = 0;
			if (portalsOn && sec.maybeHas(IS_PORTAL)) flags |= ChunkSnapshot.FLAG_PORTAL;
			if (tables.anyMarker && sec.maybeHas(tables.isMarker)) flags |= ChunkSnapshot.FLAG_MARKER;
			if (builtW > 0 && tables.anyBuilt && sec.maybeHas(tables.isBuiltBlock)) flags |= ChunkSnapshot.FLAG_BUILT;
			if (cropsOn && sec.maybeHas(DeepHeuristics.IS_CROP)) flags |= ChunkSnapshot.FLAG_CROP;
			if (litW > 0 && tables.anyEmitter && sec.maybeHas(tables.isEmitter)) flags |= ChunkSnapshot.FLAG_EMITTER;
			if (iceW > 0 && sec.maybeHas(IS_ICE)) flags |= ChunkSnapshot.FLAG_ICE;
			if (sec.maybeHas(IS_STONE)) flags |= ChunkSnapshot.FLAG_STONE;
			if (sec.maybeHas(IS_DEEPSLATE)) flags |= ChunkSnapshot.FLAG_DEEPSLATE;
			if (oreGapOn && sec.maybeHas(DeepHeuristics.IS_ORE_BAND)) flags |= ChunkSnapshot.FLAG_ORE;
			if (sec.maybeHas(IS_AIR_OR_LADDER)) flags |= ChunkSnapshot.FLAG_AIR_LADDER;
			if (cfg.templateMatching && t.templates.hasAnchors() && sec.maybeHas(isAnchor)) flags |= ChunkSnapshot.FLAG_ANCHOR;
			SectionReader.View v = fast ? SectionReader.read(sec) : null;
			if (v != null) {
				snapshot[i] = new ChunkSnapshot.SectionData(v.detach(), null, flags, sec.hasOnlyAir());
			} else {
				BlockState[] flat = new BlockState[4096];
				for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) flat[(y << 8) | (z << 4) | x] = sec.getBlockState(x, y, z);
				snapshot[i] = new ChunkSnapshot.SectionData(null, flat, flags, sec.hasOnlyAir());
			}
		}

		// pre-store the 8-block neighbor border the ShapeSolver needs, as block classes (the main thread reads the
		// live neighbours). It is only built when a shape pass is actually due: some shape weight is on and a strip
		// section holds air/ladder. The 8 neighbour chunks are resolved once here, never inside the cell loop.
		boolean shapeNeeded = stripW > 0 || stairW > 0 || shaftW > 0 || wideW > 0;
		boolean shapeAnyAir = false;
		if (shapeNeeded) {
			for (int sy = (strip[0] >> 4); sy <= (strip[1] >> 4) && !shapeAnyAir; sy++) {
				int si = sy - minSec;
				if (si < 0 || si >= snapshot.length || snapshot[si] == null) continue;
				if (snapshot[si].hasOnlyAir || (snapshot[si].flags & ChunkSnapshot.FLAG_AIR_LADDER) != 0) shapeAnyAir = true;
			}
		}
		byte[][][] border = null;
		if (shapeNeeded && shapeAnyAir && strip[1] - strip[0] >= 4) {
			int shapeBase = strip[0] - 1;
			int shapeLayers = Math.max(1, strip[1] - strip[0] + 5);
			border = new byte[shapeLayers][ShapeSolver.G][ShapeSolver.G];
			LevelChunk[] neigh = new LevelChunk[9];
			for (int dz = -1; dz <= 1; dz++)
				for (int dx = -1; dx <= 1; dx++) {
					if (dx == 0 && dz == 0) continue;
					int nx = cp.x() + dx, nz = cp.z() + dz;
					neigh[(dx + 1) * 3 + (dz + 1)] = level.hasChunk(nx, nz) ? level.getChunk(nx, nz) : null;
				}
			for (int layer = 0; layer < shapeLayers; layer++) {
				int y = shapeBase + layer;
				int si = (y >> 4) - minSec;
				for (int z = -ShapeSolver.PAD; z < 16 + ShapeSolver.PAD; z++) {
					for (int x = -ShapeSolver.PAD; x < 16 + ShapeSolver.PAD; x++) {
						if (x >= 0 && x < 16 && z >= 0 && z < 16) continue; // central is read from the chunk by the core
						int dx = x < 0 ? -1 : (x > 15 ? 1 : 0);
						int dz = z < 0 ? -1 : (z > 15 ? 1 : 0);
						byte cls = ShapeSolver.AIR;
						LevelChunk nc = neigh[(dx + 1) * 3 + (dz + 1)];
						if (nc != null && si >= 0 && si < nc.getSections().length) {
							LevelChunkSection nsec = nc.getSections()[si];
							if (nsec != null) cls = classify(nsec.getBlockState(x & 15, y & 15, z & 15));
						}
						border[layer][x + ShapeSolver.PAD][z + ShapeSolver.PAD] = cls;
					}
				}
			}
		}

		return new ChunkSnapshot(Util.key(cp.x(), cp.z()), cp.x(), cp.z(), minY, maxY, minSec, t.state.resetGen, t.state.tickCount, now,
			neighboursLoaded(level, cp.x(), cp.z()), strip, snapshot, border, tables.blockMeta,
			portalsOn, portalW, iceW, builtW, litW, roofW, stripW, stairW, shaftW, wideW, cfg.stripPrimeMult,
			cropsOn, backfillOn, oreGapOn, Math.max(4, cfg.builtMinPerCell), cfg.builtMinY, cfg.undergroundLightMaxY,
			cfg.stripMineMinLength, cfg.stairMinSteps, cfg.shaftMinHeight, cfg.wideMinLength, cfg.iceRunMin,
			overworld, nether, slowFlags, slowReuse);
	}

	/**
	 * The block-derived part of the deep scan, pure over an immutable snapshot. Runs on the main
	 * thread (off-thread scans off) or the scanner thread (on). It never touches the live level, chunk,
	 * config, or structure templates; light and anchors are added by {@link #completeScan}.
	 */
	static DeepResult scanCore(ChunkSnapshot s, DeepHeuristics dh, ShapeSolver solver, ShapeSolver.Options shapeOptions,
	                            List<ShapeSolver.Hit> hitBuffer, List<Tracker.Signal> slowIn) {
		long now = s.now;
		List<Tracker.Signal> out = new ArrayList<>();
		List<BlockPos> portals = new ArrayList<>();
		List<Tracker.Marker> markers = new ArrayList<>();
		int[] markerCounts = new int[Math.max(1, markerGroupCount(s.tables)) * 3];
		Set<Long> portalCells = new HashSet<>();
		Set<Long> roofCells = new HashSet<>();
		Set<Long> backfillCells = new HashSet<>();
		List<Integer> iceYs = new ArrayList<>();
		boolean hasEmitter = false;
		List<Tracker.Signal> slow = s.slowReuse && slowIn != null ? slowIn : new ArrayList<>();

		ChunkSnapshot.SectionData[] sections = s.sections;
		int cropCount = 0;
		long cropX = 0, cropY = 0, cropZ = 0;
		int oreCount = 0, stoneBands = 0;
		long stoneX = 0, stoneY = 0, stoneZ = 0;
		int[] builtCells = new int[8];
		int bx = s.chunkX << 4, bz = s.chunkZ << 4;

		for (int i = 0; i < sections.length; i++) {
			ChunkSnapshot.SectionData sd = sections[i];
			if (sd == null || sd.hasOnlyAir) continue;
			int baseY = (s.minSectionY + i) << 4;
			boolean hasPortal = (sd.flags & ChunkSnapshot.FLAG_PORTAL) != 0;
			boolean hasMarker = (sd.flags & ChunkSnapshot.FLAG_MARKER) != 0;
			boolean builtHere = (sd.flags & ChunkSnapshot.FLAG_BUILT) != 0 && (!s.overworld || baseY + 15 >= s.builtMinY);
			boolean cropsHere = (sd.flags & ChunkSnapshot.FLAG_CROP) != 0;
			if ((sd.flags & ChunkSnapshot.FLAG_EMITTER) != 0) hasEmitter = true;
			if (s.iceW > 0 && (sd.flags & ChunkSnapshot.FLAG_ICE) != 0) iceYs.add(baseY);
			boolean doRoof = s.roofW > 0 && s.nether && baseY >= 128;
			boolean doBackfill = !s.slowReuse && s.backfillOn && s.overworld && baseY + 15 <= -8
				&& (sd.flags & (ChunkSnapshot.FLAG_STONE | ChunkSnapshot.FLAG_DEEPSLATE)) == (ChunkSnapshot.FLAG_STONE | ChunkSnapshot.FLAG_DEEPSLATE);
			boolean doOre = !s.slowReuse && s.oreGapOn && s.overworld && baseY <= 150 && (sd.flags & ChunkSnapshot.FLAG_ORE) != 0;
			boolean doDeepBlocks = hasPortal || hasMarker || builtHere || cropsHere;
			boolean doRock = doBackfill || doOre;
			if (doRoof) scanRoof(sd, baseY, bx, bz, s.roofW, now, out, roofCells);
			if (doRock || doDeepBlocks) {
				if (builtHere) java.util.Arrays.fill(builtCells, 0);
				BlockState lastBoring = null;
				for (int y = 0; y < 16; y++) {
					int wy = baseY + y;
					boolean inBands = doOre && wy <= 150;
					if (!doBackfill && !inBands && !doDeepBlocks) break;
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							BlockState st = sd.stateAt(x, y, z);
							if (doBackfill) {
								dh.backfillStone[y][z][x] = st.is(Blocks.STONE);
								dh.backfillDeepslate[y][z][x] = st.is(Blocks.DEEPSLATE);
							}
							if (inBands) {
								Block b = st.getBlock();
								if (b == Blocks.STONE || b == Blocks.DEEPSLATE) {
									stoneBands++;
									stoneX += bx + x;
									stoneY += wy;
									stoneZ += bz + z;
								} else if (!st.isAir() && DeepHeuristics.IS_DEEP_ORE.test(b)) {
									oreCount++;
								}
							}
							if (!doDeepBlocks || st == lastBoring) continue;
							Block b = st.getBlock();
							BlockTables.BlockMeta meta = s.tables.get(b);
							int wx = bx + x, wz = bz + z;
							boolean interesting = false;
							if (cropsHere && DeepHeuristics.isMatureCrop(st)) {
								interesting = true;
								cropCount++;
								cropX += wx;
								cropY += wy;
								cropZ += wz;
							}
							if (builtHere && meta != null && meta.built()) {
								interesting = true;
								if (!s.overworld || wy >= s.builtMinY) builtCells[((y >> 3) << 2) | ((z >> 3) << 1) | (x >> 3)]++;
							}
							if (hasPortal && (st.is(Blocks.NETHER_PORTAL) || st.is(Blocks.END_PORTAL))) {
								BlockPos pp = new BlockPos(wx, wy, wz);
								if (portals.size() < 64) portals.add(pp);
								if (s.portalW > 0 && st.is(Blocks.NETHER_PORTAL) && portalCells.add(BlockPos.asLong(wx >> 3, wy >> 3, wz >> 3))) {
									out.add(new Tracker.Signal(pp, "tracescout:nether_portal", s.portalW, now, false));
								}
								interesting = true;
							}
							if (hasMarker) {
								String[] groups = meta != null ? meta.markerGroups() : null;
								if (groups != null) {
									interesting = true;
									addMarkers(meta, wx, wy, wz, markers, markerCounts);
								}
							}
							if (!interesting) lastBoring = st;
						}
					}
				}
				if (doBackfill) dh.scanBackfill(dh.backfillStone, dh.backfillDeepslate, bx, bz, baseY, now, slow, backfillCells);
			}
			if (builtHere) {
				for (int c = 0; c < 8; c++) {
					if (builtCells[c] < s.builtMin) continue;
					int cx = (c & 1) * 8 + 4, cz = ((c >> 1) & 1) * 8 + 4, cy = (c >> 2) * 8 + 4;
					out.add(new Tracker.Signal(new BlockPos(bx + cx, baseY + cy, bz + cz), "tracescout:built_blocks", s.builtW, now, false));
				}
			}
		}

		if (cropCount >= DeepHeuristics.CROP_FARM_MIN) {
			out.add(new Tracker.Signal(new BlockPos((int) (cropX / cropCount), (int) (cropY / cropCount), (int) (cropZ / cropCount)),
				"tracescout:crop_farm", DeepHeuristics.cropFarmWeight(cropCount), now, false));
		}
		if (!s.slowReuse && s.oreGapOn && stoneBands > 0) {
			double ogw = DeepHeuristics.oreGapWeight(oreCount, stoneBands);
			if (ogw > 0) {
				slow.add(new Tracker.Signal(new BlockPos((int) (stoneX / stoneBands), (int) (stoneY / stoneBands), (int) (stoneZ / stoneBands)),
					"tracescout:ore_gap", ogw, now, false));
			}
		}
		if (s.slowFlags != 0) out.addAll(slow);

		scanShapes(s, solver, shapeOptions, hitBuffer, now, out);
		if (s.iceW > 0 && !iceYs.isEmpty()) dh.scanIceHighways(s, now, out, iceYs);
		capSignals(out);

		return new DeepResult(s, s.key, s.resetGen, out, portals, markers, hasEmitter, s.slowFlags, slow);
	}

	/**
	 * Finishes a deep scan on the main thread: adds the light-based signals and structure anchors
	 * (both need the live level / templates, so they never run off-thread), then applies the result.
	 */
	private void completeScan(ChunkSnapshot s, DeepResult r, ClientLevel level, Tracker.ChunkData data) {
		long now = s.now;
		ChunkPos cp = new ChunkPos(s.chunkX, s.chunkZ);
		int bx = s.chunkX << 4, bz = s.chunkZ << 4;
		List<BlockPos> lit = new ArrayList<>();
		Set<Long> litCells = new HashSet<>();
		BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
		if (s.litW > 0) {
			for (int i = 0; i < s.sections.length; i++) {
				ChunkSnapshot.SectionData sd = s.sections[i];
				if (sd == null || sd.hasOnlyAir) continue;
				int baseY = (s.minSectionY + i) << 4;
				if (!s.overworld || baseY <= s.undergroundLightMaxY) sampleLit(level, sd, cp, baseY, s.overworld, s.undergroundLightMaxY, lit, litCells, mp);
			}
		}
		if (t.templates.hasAnchors()) {
			for (int i = 0; i < s.sections.length; i++) {
				ChunkSnapshot.SectionData sd = s.sections[i];
				if (sd == null || (sd.flags & ChunkSnapshot.FLAG_ANCHOR) == 0) continue;
				int baseY = (s.minSectionY + i) << 4;
				for (int y = 0; y < 16; y++) {
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							Block b = sd.stateAt(x, y, z).getBlock();
							if (t.templates.isAnchor(b)) t.templates.noteAnchor(b, bx + x, baseY + y, bz + z);
						}
					}
				}
			}
		}

		List<Tracker.Signal> out = r.signals;
		int h = hashSignals(out) * 31 + lit.size() * 7 + Long.hashCode(markerListFp(r.markers));
		for (BlockPos p : lit) h = h * 31 + Long.hashCode(p.asLong());
		double w = 0;
		for (Tracker.Signal sig : out) w += sig.weight();
		if (h != data.deepHash || w != data.deepW) data.contentVersion++;
		if (h != data.deepHash || w != data.deepW || data.emitter != r.hasEmitter) {
			data.deepHash = h;
			t.dataChanged();
		}
		data.deepW = w;
		data.deep = out;
		data.portals = r.portals;
		data.markers = r.markers;
		data.lit = lit;
		data.emitter = r.hasEmitter;
		LevelChunk chunk = level.getChunk(cp.x(), cp.z());
		data.slowSignals = r.slowSignals;
		data.slowFlags = r.slowFlags;
		if (!s.slowReuse) data.slowAt = now; // only refresh the 5-minute cache timestamp when the slow pass actually ran
		data.slowRef = new WeakReference<>(chunk);
		data.deepRef = new WeakReference<>(chunk);
		// Stamp deepAt with the snapshot's startTick and preserve deepDirty if a block update arrived while in flight
		data.deepAt = s.startTick;
		if (data.changedAt == Tracker.NEVER || data.changedAt <= s.startTick) data.deepDirty = false;
		data.deepPartial = !s.neighboursLoaded;
	}

	/** Number of marker groups present in a block-table map (max group index + 1). */
	private static int markerGroupCount(java.util.Map<Block, BlockTables.BlockMeta> map) {
		int max = 0;
		for (BlockTables.BlockMeta m : map.values()) {
			int[] gi = m.markerGroupIdx();
			if (gi != null) for (int g : gi) if (g + 1 > max) max = g + 1;
		}
		return Math.max(1, max);
	}

	/** Every non-air, non-bedrock block above the nether roof is player-placed, one signal per 8x8x8 cell. */
	static void scanRoof(ChunkSnapshot.SectionData sd, int baseY, int bx, int bz, double w, long now, List<Tracker.Signal> out, Set<Long> cells) {
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					BlockState st = sd.stateAt(x, y, z);
					if (st.isAir() || st.is(Blocks.BEDROCK)) continue;
					int wx = bx + x, wy = baseY + y, wz = bz + z;
					if (cells.add(BlockPos.asLong(wx >> 3, wy >> 3, wz >> 3))) {
						out.add(new Tracker.Signal(new BlockPos(wx, wy, wz), "tracescout:nether_roof", w, now, false));
					}
				}
			}
		}
	}

	/** Samples air blocks on a 4-block grid and records the ones that are brightly lit (block light, not sunlight). */
	private void sampleLit(ClientLevel level, ChunkSnapshot.SectionData sd, ChunkPos cp, int baseY, boolean overworld, int maxY,
						   List<BlockPos> lit, Set<Long> litCells, BlockPos.MutableBlockPos mp) {
		int need = Math.max(1, Math.min(15, Config.INSTANCE.litCaveLight));
		for (int y = 2; y < 16; y += 4) {
			int wy = baseY + y;
			if (overworld && wy > maxY) continue;
			for (int z = 2; z < 16; z += 4) {
				for (int x = 2; x < 16; x += 4) {
					if (lit.size() >= 12) return;
					if (!sd.stateAt(x, y, z).isAir()) continue;
					int wx = cp.getMinBlockX() + x, wz = cp.getMinBlockZ() + z;
					if (level.getBrightness(LightLayer.BLOCK, mp.set(wx, wy, wz)) < need) continue;
					if (litCells.add(BlockPos.asLong(wx >> 3, wy >> 3, wz >> 3))) lit.add(new BlockPos(wx, wy, wz));
				}
			}
		}
	}

	/** Signs whose text contains a keyword (base, farm,...) or the name of a player on the server. */
	private boolean scanSigns(LevelChunk chunk, Config cfg, long now, List<Tracker.Signal> out) {
		double kwW = cfg.signKeywordsEnabled ? cfg.weights.getOrDefault("tracescout:sign_keyword", 0.0) : 0.0;
		double nameW = cfg.signPlayerNames ? cfg.weights.getOrDefault("tracescout:sign_player", 0.0) : 0.0;
		if (kwW <= 0 && nameW <= 0) return false;
		List<String> keywords = new ArrayList<>();
		for (String k : cfg.signKeywords) {
			String kk = k == null ? "" : k.toLowerCase(Locale.ROOT).trim();
			if (!kk.isEmpty()) keywords.add(kk);
		}
		boolean any = false;
		for (BlockEntity be : chunk.getBlockEntities().values()) {
			if (!(be instanceof SignBlockEntity)) continue;
			String text = Labels.signText(be);
			if (text.isBlank()) continue;
			any = true;
			BlockPos pos = be.getBlockPos();
			if (nameW > 0) {
				for (String n : knownNames) {
					if (TextMatch.containsWord(text, n)) {
						out.add(new Tracker.Signal(pos, "tracescout:sign_player", nameW, now, false));
						break;
					}
				}
			}
			if (kwW > 0) {
				for (String kk : keywords) {
					if (TextMatch.containsWord(text, kk)) {
						out.add(new Tracker.Signal(pos, "tracescout:sign_keyword", kwW, now, false));
						break;
					}
				}
			}
		}
		return any;
	}

	void refreshNames(Minecraft mc, ClientLevel level, LocalPlayer player, Config cfg) {
		Set<String> names = Labels.onlineNames(mc);
		for (Player p : level.players()) {
			String n = p.getName().getString();
			if (n.length() >= 3) names.add(n.toLowerCase(Locale.ROOT));
		}
		selfName = player.getName().getString().toLowerCase(Locale.ROOT);
		names.remove(selfName);
		names.removeAll(cfg.friends);
		if (!names.equals(knownNames)) {
			knownNames = names;
			namesVersion++;
			// names changed: only chunks that have signs need re-reading, so queue just those for a fast scan
			for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
				Tracker.ChunkData d = en.getValue();
				if (d.hasSigns) {
					d.fastAt = Tracker.NEVER;
					t.state.dueFast.add(en.getKey());
				}
			}
		}
	}

	// ------------------------------------------------------------ shapes

	/** Strip mine search range for the current dimension: {min y, max y, prime min y, prime max y}. */
	private int[] stripRange(ClientLevel level, Config cfg) {
		int lo, hi, plo, phi;
		if (t.dim.endsWith("the_nether")) {
			lo = cfg.stripNeMin;
			hi = cfg.stripNeMax;
			plo = cfg.stripNePrimeMin;
			phi = cfg.stripNePrimeMax;
		} else if (t.dim.endsWith("the_end")) {
			lo = cfg.stripEnMin;
			hi = cfg.stripEnMax;
			plo = 1;
			phi = 0; // no prime band in the End
		} else {
			lo = cfg.stripOwMin;
			hi = cfg.stripOwMax;
			plo = cfg.stripOwPrimeMin;
			phi = cfg.stripOwPrimeMax;
		}
		return new int[] {Math.max(level.getMinY() + 1, lo), Math.min(hi, level.getMaxY() - 4), plo, phi};
	}

	private static byte classify(BlockState st) {
		if (st.isAir()) return ShapeSolver.AIR;
		if (st.is(Blocks.LADDER)) return ShapeSolver.LADDER;
		if (st.isSolid()) return ShapeSolver.SOLID; // 26.3 renamed blocksMotion() to isSolid()
		return ShapeSolver.OTHER;
	}

	/**
	 * Copies the block classes of this chunk (from the snapshot) and its pre-stored neighbor border into
	 * the solver's grid.
	 */
	static void fillGrid(ChunkSnapshot s, ShapeSolver solver, int base, int layers) {
		solver.reset(base, layers);
		int pad = ShapeSolver.PAD;
		int minSec = s.minSectionY;
		for (int y = base; y < base + layers; y++) {
			int layer = y - base;
			int secIndex = (y >> 4) - minSec;
			ChunkSnapshot.SectionData sd = (secIndex >= 0 && secIndex < s.sections.length) ? s.sections[secIndex] : null;
			if (sd == null || sd.hasOnlyAir) {
				for (int z = 0; z < 16; z++) solver.fillRow(layer, 0, z, 16, ShapeSolver.AIR);
				continue;
			}
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					solver.set(layer, x, z, classify(sd.stateAt(x, y & 15, z)));
				}
			}
		}
		for (int y = base; y < base + layers; y++) {
			int layer = y - base;
			for (int z = -pad; z < 16 + pad; z++) {
				for (int x = -pad; x < 16 + pad; x++) {
					if (x >= 0 && x < 16 && z >= 0 && z < 16) continue;
					solver.set(layer, x, z, s.border[layer][x + pad][z + pad]); // already classified in buildSnapshot
				}
			}
		}
	}

	private static String shapeType(int kind) {
		return switch (kind) {
			case ShapeSolver.STRIP -> "tracescout:strip_mine";
			case ShapeSolver.STAIR -> "tracescout:stair_mine";
			case ShapeSolver.SHAFT -> "tracescout:shaft";
			default -> "tracescout:wide_tunnel";
		};
	}

	/** Finds player-dug strip mines, staircases, shafts and wide tunnels in this chunk. */
	static void scanShapes(ChunkSnapshot s, ShapeSolver solver, ShapeSolver.Options o, List<ShapeSolver.Hit> hitBuffer, long now, List<Tracker.Signal> out) {
		if (s.stripW <= 0 && s.stairW <= 0 && s.shaftW <= 0 && s.wideW <= 0) return;
		int lo = s.stripLo, hi = s.stripHi;
		if (hi - lo < 4) return;
		boolean anyAir = false;
		for (int sy = (lo >> 4); sy <= (hi >> 4) && !anyAir; sy++) {
			int si = sy - s.minSectionY;
			if (si < 0 || si >= s.sections.length || s.sections[si] == null) continue;
			if (s.sections[si].hasOnlyAir || (s.sections[si].flags & ChunkSnapshot.FLAG_AIR_LADDER) != 0) anyAir = true;
		}
		if (!anyAir) return;

		int base = lo - 1;
		int layers = hi - lo + 5;
		fillGrid(s, solver, base, layers);
		o.strip = s.stripW > 0;
		o.stair = s.stairW > 0;
		o.shaft = s.shaftW > 0;
		o.wide = s.wideW > 0;
		o.stripMin = Math.max(4, s.stripMineMinLength);
		o.stairMin = s.stairMinSteps;
		o.shaftMin = s.shaftMinHeight;
		o.wideMin = s.wideMinLength;
		o.yFrom = lo;
		o.yTo = hi;
		hitBuffer.clear();
		solver.solve(o, hitBuffer);

		double prime = Math.max(1.0, s.stripPrimeMult);
		int count = 0;
		for (ShapeSolver.Hit h : hitBuffer) {
			if (count++ >= 40) break;
			double w = switch (h.kind()) {
				case ShapeSolver.STRIP -> s.stripW;
				case ShapeSolver.STAIR -> s.stairW;
				case ShapeSolver.SHAFT -> s.shaftW;
				default -> s.wideW;
			};
			if (w <= 0) continue;
			if (h.kind() != ShapeSolver.SHAFT && h.y() >= s.stripPlo && h.y() <= s.stripPhi) w *= prime;
			out.add(new Tracker.Signal(new BlockPos(s.chunkX * 16 + h.x(), h.y(), s.chunkZ * 16 + h.z()), shapeType(h.kind()), w, now, false));
		}
	}

	// ------------------------------------------------------------- chunk / block hooks

	private static boolean anyPlayerWithin(ClientLevel level, BlockPos pos, double dist) {
		double d2 = dist * dist;
		for (Player p : level.players()) {
			if (p.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < d2) return true;
		}
		return false;
	}

	/** A chunk arrived from the server (packet hook). Records whether it already has flowing liquid (= old). */
	void onChunkLoaded(ClientLevel level, int cx, int cz) {
		Config cfg = Config.INSTANCE;
		t.syncDim(level);
		chunkHookSeen = true;
		if (!level.hasChunk(cx, cz)) return;
		// a freshly loaded or resent chunk needs a scan; add it to the due sets
		long key = Util.key(cx, cz);
		t.state.dueFast.add(key);
		t.state.dueDeep.add(key);
		// a neighbour that was deep-scanned before this chunk arrived could not see across the shared border: once all
		// of its neighbours are loaded it gets one more deep scan (shapes and structure pieces that cross the border)
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++) {
				if (dx == 0 && dz == 0) continue;
				Tracker.ChunkData nd = t.state.chunks.get(Util.key(cx + dx, cz + dz));
				if (nd != null && nd.deepPartial && neighboursLoaded(level, cx + dx, cz + dz)) t.state.dueDeep.add(Util.key(cx + dx, cz + dz));
			}
		}
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.detectNewChunks) return;
		LevelChunk chunk = level.getChunk(cx, cz);
		boolean flowing = false;
		boolean usePalette = cfg.newChunkPalette && PaletteReader.available() && t.ages.paletteTrusted();
		int newVotes = 0, oldVotes = 0;
		for (LevelChunkSection sec : chunk.getSections()) {
			if (sec == null || sec.hasOnlyAir()) continue;
			// cheap: maybeHas looks at the list of block kinds in the section, not at every block
			if (!flowing && sec.maybeHas(IS_FLOWING)) flowing = true;
			if (usePalette) {
				// read now, before any later block change can make Minecraft rebuild the list in position order
				if (sec.getBlockState(0, 0, 0).isAir()) continue; // such a section cannot vote, so its list is not worth reading
				int[] pal = PaletteReader.read(sec);
				if (pal == null) {
					usePalette = false;
					continue;
				}
				int vote = ChunkAges.sectionVote(pal[1] == 1, false, pal[0]);
				if (vote > 0) newVotes++;
				else if (vote < 0) oldVotes++;
			}
		}
		byte palette = usePalette ? ChunkAges.verdict(newVotes, oldVotes) : ChunkAges.UNKNOWN;
		int v = t.ages.version();
		t.ages.loaded(cx, cz, t.state.tickCount, flowing, palette);
		if (t.ages.version() != v) t.dataChanged();
	}

	/**
	 * A block changed (packet hook). Feeds the new-chunk detector, and reports placements and removals of signal
	 * blocks straight away, keeping the chunk's signal list up to date so the next rescan does not report them again.
	 */
	void onBlockUpdate(ClientLevel level, BlockPos pos, BlockState st) {
		Config cfg = Config.INSTANCE;
		t.syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled) return;
		eventsSeen = true;
		int cx = pos.getX() >> 4, cz = pos.getZ() >> 4;
		// stamp the chunk as changed so it is due for rescanning, even for blocks that are not weighted
		//
		Tracker.ChunkData changed = t.state.chunks.get(Util.key(cx, cz));
		if (changed != null) changed.changedAt = t.state.tickCount + 1;
		// any block change makes the chunk "hot", independent of block type
		if (cfg.chunkActivity) {
			t.chunkHeat.record(t.dim, cx, cz, System.currentTimeMillis());
			if (!t.clusters.isEmpty()) t.dataChanged();
		}
		if (cfg.detectInUse) t.checkBarrel(level, pos, st, cfg);

		if (cfg.detectNewChunks) {
			int v = t.ages.version();
			FluidState f = st.getFluidState();
			boolean flowing = !f.isEmpty() && !f.isSource();
			if (flowing || cfg.newChunkBlockGuess) {
				// liquid a player just poured, or a block a player just broke, says nothing about the chunk's age
				if (!anyPlayerWithin(level, pos, 16)) {
					if (flowing) t.ages.flowingUpdate(cx, cz, t.state.tickCount, 30 * 20);
					else t.ages.blockUpdate(cx, cz, t.state.tickCount, 10 * 20, 4);
				}
			}
			if (t.ages.version() != v) t.dataChanged();
		}

		// The hook only patches block signals. Mark the chunk so its deep results are refreshed, and when a sign was
		// placed, edited or removed here, read the chunk's signs again (their text is not part of a block update).
		Tracker.ChunkData touched = t.state.chunks.get(Util.key(cx, cz));
		if (touched != null) {
			touched.deepDirty = true;
			boolean signNow = cfg.detectSigns && st.hasBlockEntity() && level.getBlockEntity(pos) instanceof SignBlockEntity;
			boolean signBefore = false;
			for (Tracker.Signal s : touched.signs) {
				if (s.pos().equals(pos)) {
					signBefore = true;
					break;
				}
			}
			if (signNow || signBefore) {
				touched.signsAt = Tracker.NEVER;
				t.state.dueFast.add(Util.key(cx, cz));
			}
		}

		if (!cfg.trackPlacements || !cfg.useBlockEvents) return;
		Tracker.ChunkData d = t.state.chunks.get(Util.key(cx, cz));
		if (d == null || d.fastAt == Tracker.NEVER || !tables.anyWeighted) return; // no baseline for this chunk yet
		Map<Long, Tracker.Signal> idx = d.index();
		Tracker.Signal old = idx.get(pos.asLong());
		BlockTables.BlockMeta meta = tables.blockMeta.get(st.getBlock());
		Tracker.Signal now = meta != null && meta.weighted()
			? blockSignal(st, meta, pos.getX(), pos.getY(), pos.getZ(), System.currentTimeMillis(),
				cfg.weights.getOrDefault("minecraft:double_chest", 0.0), t.dim.endsWith("overworld"), cfg)
			: null;
		if (old == null && now == null) return;

		// keep the chunk's list in step with the world, in place, so a farm's many block updates do not copy the
		// whole list every time; the list is made mutable on first use, since the initial value is a
		// List.of()
		if (!(d.fast instanceof ArrayList)) d.fast = new ArrayList<>(d.fast);
		if (old != null) d.fast.remove(old);
		if (now != null) d.fast.add(now);
		if (d.fast.size() > CHUNK_SIGNAL_CAP) {
			capSignals(d.fast);
			d.fastIndex = null;
		} else if (d.fastIndex != null) {
			if (old != null) d.fastIndex.remove(old.pos().asLong());
			if (now != null && Tracker.isFastBlockSignal(now.type())) d.fastIndex.put(now.pos().asLong(), now);
		}
		// the list changed, so stamp the chunk and keep its weight sum in step
		double w = 0;
		for (Tracker.Signal s : d.fast) w += s.weight();
		d.contentVersion++;
		d.fastW = w;
		d.fastHash = hashSignals(d.fast);
		t.dataChanged();

		String fo = old == null ? null : Tracker.family(old.type()), fn = now == null ? null : Tracker.family(now.type());
		if (Objects.equals(fo, fn)) return; // a chest becoming half of a double chest, and similar
		if (d.sig != tables.scanSig || !settled(level, new ChunkPos(cx, cz))) return; // freshly loaded terrain still settles
		List<Tracker.Signal> added = now != null && now.weight() >= cfg.placementMinWeight ? List.of(now) : List.of();
		List<Tracker.Signal> removed = old != null && cfg.trackRemovals && old.weight() >= cfg.placementMinWeight ? List.of(old) : List.of();
		t.report(level, added, removed, cfg);
	}
}
