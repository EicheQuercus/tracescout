package dev.tracescout;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The slow deep-scan heuristics: backfilled tunnels, mined-out ore bands, crop farms and ice highways. These read
 * whole sections, so their signals are kept per chunk and reused for a while (see {@link #SLOW_PASS_MS}).
 */
final class DeepHeuristics {
	/** How long a chunk's backfill and ore-gap signals are reused before the chunk is read again. */
	static final long SLOW_PASS_MS = 5 * 60_000L;
	/** How many mature crop blocks a chunk needs before it counts as a farm. */
	static final int CROP_FARM_MIN = 6;
	/** How much ore-band rock a chunk needs before a missing-ore reading counts as mined out. */
	static final int ORE_GAP_MIN_STONE = 200;
	/** How long a straight stone run must be to count as a refilled tunnel. */
	static final int BACKFILL_MIN_RUN = 8;
	/** Widest ice road (blocks) still counted; boat highways are 1 to 3 wide, plus a margin. */
	private static final double MAX_ICE_ROAD_WIDTH = 5.0;

	/** A deep ore a base would mine out: a chunk with rock but none of these left was dug through. */
	static final Predicate<Block> IS_DEEP_ORE = b -> b == Blocks.IRON_ORE || b == Blocks.DEEPSLATE_IRON_ORE
		|| b == Blocks.COPPER_ORE || b == Blocks.DEEPSLATE_COPPER_ORE
		|| b == Blocks.GOLD_ORE || b == Blocks.DEEPSLATE_GOLD_ORE
		|| b == Blocks.DIAMOND_ORE || b == Blocks.DEEPSLATE_DIAMOND_ORE
		|| b == Blocks.EMERALD_ORE || b == Blocks.DEEPSLATE_EMERALD_ORE
		|| b == Blocks.REDSTONE_ORE || b == Blocks.DEEPSLATE_REDSTONE_ORE;
	/** A crop at full growth: a cluster of these in one chunk is a farm. */
	static final Predicate<BlockState> IS_CROP = DeepHeuristics::isMatureCrop;
	/** Sections with no ore, stone or deepslate add nothing to the ore-gap counts. */
	static final Predicate<BlockState> IS_ORE_BAND = s -> IS_DEEP_ORE.test(s.getBlock()) || s.is(Blocks.STONE) || s.is(Blocks.DEEPSLATE);

	/** Stone and deepslate maps of a deep section, reused for the backfill pass; the rock loop overwrites every cell. */
	final boolean[][][] backfillStone = new boolean[16][16][16];
	final boolean[][][] backfillDeepslate = new boolean[16][16][16];
	/** Working row and run buffer for the backfill pass: a 16-block row has at most two runs, so four ints. */
	final boolean[] backfillLine = new boolean[16];
	final int[] backfillRuns = new int[4];
	/** Which cells of a layer are ice with two air blocks above, reused across ice highway layers. */
	final boolean[] iceRoad = new boolean[256];

	/** 0 below the farm threshold; above it, 0.15 points per crop block, capped at 1.0. */
	static double cropFarmWeight(int count) {
		if (count < CROP_FARM_MIN) return 0.0;
		return Math.min(1.0, 0.15 * count);
	}

	/** A crop block at full growth: kelp, amethyst, mature cocoa and nether wart, sugar cane, cactus. */
	static boolean isMatureCrop(BlockState st) {
		Block b = st.getBlock();
		if (b == Blocks.KELP || b == Blocks.AMETHYST_CLUSTER || b == Blocks.SUGAR_CANE || b == Blocks.CACTUS) return true;
		if (b == Blocks.COCOA) return isMatureAge("cocoa", st.getValue(CocoaBlock.AGE));
		if (b == Blocks.NETHER_WART) return isMatureAge("nether_wart", st.getValue(NetherWartBlock.AGE));
		return false;
	}

	/** Full-growth age per crop path: cocoa at 2, nether wart at 3. */
	static boolean isMatureAge(String path, int age) {
		if ("cocoa".equals(path)) return age == 2;
		if ("nether_wart".equals(path)) return age == 3;
		return false;
	}

	/**
	 * Straight runs of stone in one row, for backfill detection. Returns a flat list of {@code [start, length]}
	 * pairs, one pair per run of at least {@link #BACKFILL_MIN_RUN} consecutive stones; empty if the row has none.
	 */
	static int[] stoneRun(boolean[] line) {
		int[] runs = new int[Math.max(4, line.length)]; // a run of >= BACKFILL_MIN_RUN stones takes 2 ints, so this never overflows
		return java.util.Arrays.copyOf(runs, stoneRuns(line, runs));
	}

	/**
	 * Writes the straight stone runs of one row into a caller-provided {@code runs} buffer and returns the number of
	 * ints written ({@code count * 2}); no allocation. The buffer must fit at most {@code line.length /
	 * BACKFILL_MIN_RUN} runs, i.e. half its length ints.
	 */
	static int stoneRuns(boolean[] line, int[] runs) {
		int n = line.length;
		int count = 0, start = -1;
		for (int i = 0; i <= n; i++) {
			boolean stone = i < n && line[i];
			if (stone) {
				if (start < 0) start = i;
			} else if (start >= 0) {
				int len = i - start;
				if (len >= BACKFILL_MIN_RUN) {
					runs[count * 2] = start;
					runs[count * 2 + 1] = len;
					count++;
				}
				start = -1;
			}
		}
		return count * 2;
	}

	/** The number of stone blocks in a row; rows below {@link #BACKFILL_MIN_RUN} cannot hold a backfill run. */
	static int stoneCount(boolean[] line) {
		int n = 0;
		for (int i = 0; i < line.length; i++) if (line[i]) n++;
		return n;
	}

	/**
	 * A stone run only counts as a refilled tunnel if it sits in the deepslate layer: at least half of the in-bounds
	 * blocks directly beside the run (lateral walls, floor, ceiling) must be deepslate.
	 */
	static boolean isRunBoundedByDeepslate(boolean[][][] deepslate, int y, int fixed, int start, int len, boolean alongX) {
		int end = start + len;
		int checked = 0, deep = 0;
		for (int i = start; i < end; i++) {
			if (fixed - 1 >= 0) { checked++; if (alongX ? deepslate[y][fixed - 1][i] : deepslate[y][i][fixed - 1]) deep++; }
			if (fixed + 1 <= 15) { checked++; if (alongX ? deepslate[y][fixed + 1][i] : deepslate[y][i][fixed + 1]) deep++; }
			if (y - 1 >= 0) { checked++; if (alongX ? deepslate[y - 1][fixed][i] : deepslate[y - 1][i][fixed]) deep++; }
			if (y + 1 <= 15) { checked++; if (alongX ? deepslate[y + 1][fixed][i] : deepslate[y + 1][i][fixed]) deep++; }
		}
		return checked > 0 && deep * 2 >= checked;
	}

	/** 0.05 points per stone in a refilled tunnel, capped at 1.0. */
	static double backfillWeight(int runLength) {
		return Math.min(1.0, 0.05 * runLength);
	}

	/** A chunk with ore-band rock but none of the deep ore left is mined out: 0.6 points then, 0 otherwise. */
	static double oreGapWeight(int ores, int stoneInBands) {
		return ores == 0 && stoneInBands >= ORE_GAP_MIN_STONE ? 0.6 : 0.0;
	}

	/**
	 * Straight horizontal runs of stone in a deep section are refilled tunnels: one signal per run, at the run's
	 * centre, worth 0.05 points per stone up to 1.0. Runs of at least {@link #BACKFILL_MIN_RUN} stones along X or Z count.
	 */
	void scanBackfill(boolean[][][] stone, boolean[][][] deepslate, int bx, int bz, int baseY, long now, List<Tracker.Signal> out, Set<Long> cells) {
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				// along X: stone[y][z][0..15] is already a row, so it is scanned in place
				boolean[] rowX = stone[y][z];
				if (stoneCount(rowX) < BACKFILL_MIN_RUN) continue;
				int nrx = stoneRuns(rowX, backfillRuns);
				for (int i = 0; i < nrx; i += 2) {
					if (!isRunBoundedByDeepslate(deepslate, y, z, backfillRuns[i], backfillRuns[i + 1], true)) continue;
					int wx = bx + (backfillRuns[i] + backfillRuns[i + 1] / 2), wy = baseY + y, wz = bz + z;
					if (cells.add(BlockPos.asLong(wx >> 3, wy >> 3, wz >> 3))) {
						out.add(new Tracker.Signal(new BlockPos(wx, wy, wz), "tracescout:backfill", backfillWeight(backfillRuns[i + 1]), now, false));
					}
				}
			}
			for (int x = 0; x < 16; x++) {
				// along Z: stone[y][0..15][x] has to be gathered into a row; count the stone while copying
				boolean[] rowZ = backfillLine;
				int stoneCount = 0;
				for (int z = 0; z < 16; z++) {
					boolean s = stone[y][z][x];
					rowZ[z] = s;
					if (s) stoneCount++;
				}
				if (stoneCount < BACKFILL_MIN_RUN) continue;
				int nrz = stoneRuns(rowZ, backfillRuns);
				for (int i = 0; i < nrz; i += 2) {
					if (!isRunBoundedByDeepslate(deepslate, y, x, backfillRuns[i], backfillRuns[i + 1], false)) continue;
					int wx = bx + x, wy = baseY + y, wz = bz + (backfillRuns[i] + backfillRuns[i + 1] / 2);
					if (cells.add(BlockPos.asLong(wx >> 3, wy >> 3, wz >> 3))) {
						out.add(new Tracker.Signal(new BlockPos(wx, wy, wz), "tracescout:backfill", backfillWeight(backfillRuns[i + 1]), now, false));
					}
				}
			}
		}
	}

	/**
	 * Average width of ice across a run (cells [from, to) of row {@code fixed} along {@code axis}): for each cell, how
	 * many road cells touch it in a line across the run. A chunk edge cuts the count short, which only errs towards
	 * counting the run.
	 */
	static double iceStripWidth(boolean[] road, int axis, int fixed, int from, int to) {
		double sum = 0;
		for (int along = from; along < to; along++) {
			int w = 1;
			for (int d = 1; fixed - d >= 0 && (axis == 0 ? road[(fixed - d) * 16 + along] : road[along * 16 + fixed - d]); d++) w++;
			for (int d = 1; fixed + d < 16 && (axis == 0 ? road[(fixed + d) * 16 + along] : road[along * 16 + fixed + d]); d++) w++;
			sum += w;
		}
		return sum / Math.max(1, to - from);
	}

	/** Finds long straight runs of blue/packed ice with open air above: the classic nether or ocean ice highway. */
	void scanIceHighways(ChunkSnapshot s, long now, List<Tracker.Signal> out, List<Integer> baseYs) {
		int bx = s.chunkX << 4, bz = s.chunkZ << 4;
		int minLen = Math.max(6, s.iceRunMin);
		ChunkSnapshot.SectionData[] secs = s.sections;
		int minSec = s.minSectionY;
		double weight = s.iceW;
		boolean[] road = iceRoad;
		for (int baseY : baseYs) {
			int si0 = (baseY >> 4) - minSec;
			ChunkSnapshot.SectionData sd0 = (si0 >= 0 && si0 < secs.length) ? secs[si0] : null;
			if (sd0 == null || sd0.hasOnlyAir) continue;
			ChunkSnapshot.SectionData sdAbove = (si0 + 1 < secs.length) ? secs[si0 + 1] : null;
			for (int ly = 0; ly < 16; ly++) {
				int y = baseY + ly;
				ChunkSnapshot.SectionData sdY1 = ly + 1 < 16 ? sd0 : sdAbove;
				int ly1 = (ly + 1) & 15;
				ChunkSnapshot.SectionData sdY2 = ly + 2 < 16 ? sd0 : sdAbove;
				int ly2 = (ly + 2) & 15;
				boolean any = false;
				for (int lz = 0; lz < 16; lz++) {
					for (int lx = 0; lx < 16; lx++) {
						BlockState st = sd0.stateAt(lx, ly, lz);
						boolean ok = (st.is(Blocks.BLUE_ICE) || st.is(Blocks.PACKED_ICE))
							&& (sdY1 == null || sdY1.hasOnlyAir || sdY1.stateAt(lx, ly1, lz).isAir())
							&& (sdY2 == null || sdY2.hasOnlyAir || sdY2.stateAt(lx, ly2, lz).isAir());
						road[lz * 16 + lx] = ok;
						any |= ok;
					}
				}
				if (!any) continue;
				for (int axis = 0; axis < 2; axis++) {
					for (int fixed = 0; fixed < 16; fixed++) {
						int run = 0;
						for (int along = 0; along <= 16; along++) {
							boolean ok = along < 16 && (axis == 0 ? road[fixed * 16 + along] : road[along * 16 + fixed]);
							if (ok) {
								run++;
							} else {
								// a highway is a strip a few blocks wide; the flat top of an iceberg or a frozen peak is a
								// field of ice in every direction
								if (run >= minLen && iceStripWidth(road, axis, fixed, along - run, along) <= MAX_ICE_ROAD_WIDTH) {
									int mid = along - run / 2 - 1;
									int mx = axis == 0 ? bx + mid : bx + fixed;
									int mz = axis == 0 ? bz + fixed : bz + mid;
									out.add(new Tracker.Signal(new BlockPos(mx, y, mz), "tracescout:ice_highway", weight, now, false));
								}
								run = 0;
							}
						}
					}
				}
			}
		}
	}
}
