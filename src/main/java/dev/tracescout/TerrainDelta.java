package dev.tracescout;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * On demand, marks where the terrain around each current area deviates from its natural
 * shape. For each area, a deterministic set of sample points is seeded around its centre, each is
 * probed with a block check, and the hits are clustered: two or more hits a few blocks apart are one
 * delta cluster. The result is cached until the next run, a 60 s expiry, or the player moving more
 * than 150 blocks. Finders Keepers' fake 20–40 s progress bar and fake "biome fit %" are dropped —
 * only the seeding and clustering are kept.
 */
public final class TerrainDelta {
	public static final TerrainDelta INSTANCE = new TerrainDelta();

	/** Centres (world x, y, z) of the delta clusters from the last run. */
	private final List<int[]> clusters = new ArrayList<>();
	/** When the last run happened, in milliseconds. */
	private long ranAt = 0;
	/** Where the player was when the last run happened; results clear once they move on. */
	private double lastX = Double.NaN, lastZ = Double.NaN;

	private static final long EXPIRY_MS = 60_000L;
	private static final double CLEAR_DIST_SQ = 150.0 * 150.0;
	/** Hits within this many blocks of a seed belong to the same cluster. */
	private static final int CLUSTER_RADIUS_SQ = 4 * 4;

	private TerrainDelta() {}

	// ---- pure helpers (unit-testable) ---------------------------------------------------------------

	/**
	 * Deterministic sample offsets around an area centre: n points, each with an x/z offset of up to
	 * ±14 and a y offset of up to ±4, seeded so the same seed always gives the same points. Returns
	 * a flat array {@code [ox0, oy0, oz0, ox1, oy1, oz1,...]}.
	 */
	static int[] samplePoints(int seed, int n) {
		Random r = new Random(seed);
		int[] out = new int[3 * n];
		for (int i = 0; i < n; i++) {
			out[i * 3] = r.nextInt(29) - 14; // x: -14..14
			out[i * 3 + 1] = r.nextInt(9) - 4; // y: -4..4
			out[i * 3 + 2] = r.nextInt(29) - 14; // z: -14..14
		}
		return out;
	}

	/**
	 * The centres of the delta clusters in a set of hit points: a cluster is two or more hits within
	 * a few blocks of each other. Returns one centre (the cluster's average) per such cluster.
	 */
	static List<int[]> clusterCenters(List<int[]> hits) {
		int size = hits.size();
		boolean[] used = new boolean[size];
		List<int[]> centers = new ArrayList<>();
		for (int i = 0; i < size; i++) {
			if (used[i]) continue;
			long sx = 0, sy = 0, sz = 0;
			int n = 0;
			for (int j = i; j < size; j++) {
				if (used[j]) continue;
				if (distSq(hits.get(i), hits.get(j)) <= CLUSTER_RADIUS_SQ) {
					used[j] = true;
					sx += hits.get(j)[0];
					sy += hits.get(j)[1];
					sz += hits.get(j)[2];
					n++;
				}
			}
			if (n >= 2) centers.add(new int[] {(int) Math.floorDiv(sx, n), (int) Math.floorDiv(sy, n), (int) Math.floorDiv(sz, n)});
		}
		return centers;
	}

	/** How many delta clusters a set of hit points forms (two or more hits a few blocks apart). */
	static int clusterHits(List<int[]> hits) {
		return clusterCenters(hits).size();
	}

	private static double distSq(int[] a, int[] b) {
		double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
		return dx * dx + dy * dy + dz * dz;
	}

	// ---- on-demand run --------------------------------------------------------------------------------

	/**
	 * For each current area, seeds sample points around its centre, probes each with a block check,
	 * and clusters the hits. Caches the result. Called from a key press, not every tick.
	 */
	public void run(ClientLevel level, double px, double pz, List<Tracker.Cluster> areas) {
		Tracker t = Tracker.INSTANCE;
		List<int[]> hits = new ArrayList<>();
		for (Tracker.Cluster c : areas) {
			int cx = (int) Math.round(c.x), cy = (int) Math.round(c.y), cz = (int) Math.round(c.z);
			// seeded from the chunk, so repeated runs are stable
			int seed = ((cx >> 4) * 73856093) ^ ((cz >> 4) * 19349663);
			int[] pts = samplePoints(seed, 24 + Math.min(40, c.count * 2)); // 24..64 points per area
			for (int i = 0; i < pts.length; i += 3) {
				int x = cx + pts[i], y = cy + pts[i + 1], z = cz + pts[i + 2];
				if (probe(level, x, y, z, t)) hits.add(new int[] {x, y, z});
			}
		}
		clusters.clear();
		clusters.addAll(clusterCenters(hits));
		ranAt = System.currentTimeMillis();
		lastX = px;
		lastZ = pz;
	}

	/** A sample point is a hit when a block a few blocks around it indicates building. */
	private static boolean probe(ClientLevel level, int x, int y, int z, Tracker t) {
		for (int dy = -1; dy <= 1; dy++) {
			BlockState st = level.getBlockState(BlockPos.containing(x, y + dy, z));
			if (t.isBuilt(st)) return true;
		}
		return false;
	}

	// ---- cache accessors (for the HUD) -----------------------------------------------------------------

	/** The cached cluster centres, or none when the result is not fresh. */
	public List<int[]> freshClusters(double px, double pz, long now) {
		if (clusters.isEmpty()) return List.of();
		double dx = px - lastX, dz = pz - lastZ;
		if (now - ranAt > EXPIRY_MS || dx * dx + dz * dz > CLEAR_DIST_SQ) {
			clear();
			return List.of();
		}
		return new ArrayList<>(clusters);
	}

	/** How many delta clusters the last run found. */
	public int clusterCount() {
		return clusters.size();
	}

	/** Forgets cached results (called on dimension change, server join, or disconnect). */
	public void clear() {
		clusters.clear();
		ranAt = 0;
		lastX = Double.NaN;
		lastZ = Double.NaN;
	}
}
