package dev.tracescout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Structure marker evidence around a spot, fast. For every area, the rebuild adds up the marker blocks of each
 * structure within that structure's reach: inside {@code reach} blocks horizontally and {@code vertical} blocks up or down,
 * or, for "sphere" groups (block age), inside a ball of {@code reach}. Near an ancient city that is thousands of markers
 * for each of a thousand or more areas, which made the once-a-second rebuild take 40 to 250 ms.
 *
 * <p>Markers are kept per structure and chunk column, sorted by height with running totals. A column wholly inside the
 * reach is added from its totals (two binary searches); only columns the edge of the reach crosses are gone through
 * marker by marker. The sums are the same as checking every marker (see MarkerReachTest).
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class MarkerReach {
	private final int groups;
	private final double[] reach;
	private final boolean[] sphere;
	private final double vertical, signature;
	/** Markers as they are added: x, y, z, group; and units. */
	private int[] xyzg = new int[64];
	private float[] units = new float[16];
	private int count;
	/** Per group: column grid over the group's markers, or null for a group without markers. */
	private Grid[] grids;

	private static final class Column {
		int[] x, y, z;
		float[] u;
		/** Running totals over the markers sorted by height: all units, and units of signature markers. */
		double[] sumU, sumS;
		int n;
	}

	private static final class Grid {
		int minCx, minCz, w, h;
		Column[] cols;
	}

	/**
	 * @param reach per group, the horizontal reach (or the ball's radius for a sphere group); a group with reach below 0
	 * is never counted (not allowed in this dimension)
	 * @param signature units from which a marker also counts as signature evidence (the second sum)
	 */
	public MarkerReach(double[] reach, boolean[] sphere, double vertical, double signature) {
		this.groups = reach.length;
		this.reach = reach;
		this.sphere = sphere;
		this.vertical = vertical;
		this.signature = signature;
	}

	public void add(int x, int y, int z, int group, float u) {
		if (group < 0 || group >= groups || reach[group] < 0) return;
		if (count * 4 + 4 > xyzg.length) xyzg = Arrays.copyOf(xyzg, xyzg.length * 2);
		if (count + 1 > units.length) units = Arrays.copyOf(units, units.length * 2);
		xyzg[count * 4] = x;
		xyzg[count * 4 + 1] = y;
		xyzg[count * 4 + 2] = z;
		xyzg[count * 4 + 3] = group;
		units[count] = u;
		count++;
	}

	public boolean isEmpty() {
		return count == 0;
	}

	/** Sorts the markers into their columns. Call once after the last {@link #add}. */
	public void build() {
		grids = new Grid[groups];
		// per group: which markers, and the column box
		int[] n = new int[groups];
		int[] minCx = new int[groups], minCz = new int[groups], maxCx = new int[groups], maxCz = new int[groups];
		Arrays.fill(minCx, Integer.MAX_VALUE);
		Arrays.fill(minCz, Integer.MAX_VALUE);
		Arrays.fill(maxCx, Integer.MIN_VALUE);
		Arrays.fill(maxCz, Integer.MIN_VALUE);
		for (int i = 0; i < count; i++) {
			int g = xyzg[i * 4 + 3], cx = xyzg[i * 4] >> 4, cz = xyzg[i * 4 + 2] >> 4;
			n[g]++;
			minCx[g] = Math.min(minCx[g], cx);
			maxCx[g] = Math.max(maxCx[g], cx);
			minCz[g] = Math.min(minCz[g], cz);
			maxCz[g] = Math.max(maxCz[g], cz);
		}
		List<List<Integer>> perCell = new ArrayList<>();
		for (int g = 0; g < groups; g++) {
			if (n[g] == 0) continue;
			Grid gr = new Grid();
			gr.minCx = minCx[g];
			gr.minCz = minCz[g];
			gr.w = maxCx[g] - minCx[g] + 1;
			gr.h = maxCz[g] - minCz[g] + 1;
			if ((long) gr.w * gr.h > 1_048_576L) { // markers absurdly far apart (never with loaded chunks): the far ones are left out
				gr.w = Math.min(gr.w, 1024);
				gr.h = Math.min(gr.h, 1024);
			}
			gr.cols = new Column[gr.w * gr.h];
			grids[g] = gr;
		}
		// count per column, then fill
		int[] colOf = new int[count];
		java.util.Map<Long, int[]> sizes = new java.util.HashMap<>();
		for (int i = 0; i < count; i++) {
			int g = xyzg[i * 4 + 3];
			Grid gr = grids[g];
			int ix = (xyzg[i * 4] >> 4) - gr.minCx, iz = (xyzg[i * 4 + 2] >> 4) - gr.minCz;
			if (ix >= gr.w || iz >= gr.h) {
				colOf[i] = -1;
				continue;
			}
			int c = ix * gr.h + iz;
			colOf[i] = c;
			Column col = gr.cols[c];
			if (col == null) {
				col = new Column();
				gr.cols[c] = col;
			}
			col.n++;
		}
		for (Grid gr : grids) {
			if (gr == null) continue;
			for (Column col : gr.cols) {
				if (col == null) continue;
				col.x = new int[col.n];
				col.y = new int[col.n];
				col.z = new int[col.n];
				col.u = new float[col.n];
				col.n = 0;
			}
		}
		for (int i = 0; i < count; i++) {
			if (colOf[i] < 0) continue;
			Column col = grids[xyzg[i * 4 + 3]].cols[colOf[i]];
			int k = col.n++;
			col.x[k] = xyzg[i * 4];
			col.y[k] = xyzg[i * 4 + 1];
			col.z[k] = xyzg[i * 4 + 2];
			col.u[k] = units[i];
		}
		for (Grid gr : grids) {
			if (gr == null) continue;
			for (Column col : gr.cols) if (col != null) sortColumn(col);
		}
	}

	private void sortColumn(Column c) {
		Integer[] idx = new Integer[c.n];
		for (int i = 0; i < c.n; i++) idx[i] = i;
		final int[] ys = c.y;
		Arrays.sort(idx, (a, b) -> Integer.compare(ys[a], ys[b]));
		int[] x = new int[c.n], y = new int[c.n], z = new int[c.n];
		float[] u = new float[c.n];
		for (int i = 0; i < c.n; i++) {
			x[i] = c.x[idx[i]];
			y[i] = c.y[idx[i]];
			z[i] = c.z[idx[i]];
			u[i] = c.u[idx[i]];
		}
		c.x = x;
		c.y = y;
		c.z = z;
		c.u = u;
		c.sumU = new double[c.n + 1];
		c.sumS = new double[c.n + 1];
		for (int i = 0; i < c.n; i++) {
			c.sumU[i + 1] = c.sumU[i] + u[i];
			c.sumS[i + 1] = c.sumS[i] + (u[i] >= signature ? u[i] : 0);
		}
	}

	/** First index with y >= v. */
	private static int lower(int[] ys, int n, double v) {
		int lo = 0, hi = n;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (ys[mid] < v) lo = mid + 1;
			else hi = mid;
		}
		return lo;
	}

	/** First index with y > v. */
	private static int upper(int[] ys, int n, double v) {
		int lo = 0, hi = n;
		while (lo < hi) {
			int mid = (lo + hi) >>> 1;
			if (ys[mid] <= v) lo = mid + 1;
			else hi = mid;
		}
		return lo;
	}

	/**
	 * Adds up the markers within reach of (x, y, z): {@code out[g * 2]} all units of group g, {@code out[g * 2 + 1]} its
	 * signature units, and {@code found[g]} true if any marker of g is in reach. Both arrays are cleared first.
	 */
	public void query(double x, double y, double z, double[] out, boolean[] found) {
		Arrays.fill(out, 0);
		Arrays.fill(found, false);
		if (grids == null) return;
		for (int g = 0; g < groups; g++) {
			Grid gr = grids[g];
			if (gr == null) continue;
			double r = reach[g], r2 = r * r;
			boolean ball = sphere[g];
			double vy = ball ? r : vertical;
			int cx0 = Math.max(gr.minCx, (int) Math.floor((x - r) / 16.0)), cx1 = Math.min(gr.minCx + gr.w - 1, (int) Math.floor((x + r) / 16.0));
			int cz0 = Math.max(gr.minCz, (int) Math.floor((z - r) / 16.0)), cz1 = Math.min(gr.minCz + gr.h - 1, (int) Math.floor((z + r) / 16.0));
			double su = 0, ss = 0;
			boolean any = false;
			for (int cx = cx0; cx <= cx1; cx++) {
				// the column's blocks run from cx*16 to cx*16+15; how far its nearest and farthest block are, across
				double ax = cx * 16 - x, bx = cx * 16 + 15 - x;
				double nearX = ax > 0 ? ax : bx < 0 ? -bx : 0, farX = Math.max(Math.abs(ax), Math.abs(bx));
				for (int cz = cz0; cz <= cz1; cz++) {
					Column col = gr.cols[(cx - gr.minCx) * gr.h + (cz - gr.minCz)];
					if (col == null) continue;
					double az = cz * 16 - z, bz = cz * 16 + 15 - z;
					double nearZ = az > 0 ? az : bz < 0 ? -bz : 0, farZ = Math.max(Math.abs(az), Math.abs(bz));
					if (nearX * nearX + nearZ * nearZ > r2) continue; // wholly out of reach
					int lo = lower(col.y, col.n, y - vy), hi = upper(col.y, col.n, y + vy);
					if (lo >= hi) continue;
					if (!ball && farX * farX + farZ * farZ <= r2) { // wholly in reach: the totals
						su += col.sumU[hi] - col.sumU[lo];
						ss += col.sumS[hi] - col.sumS[lo];
						any = true;
						continue;
					}
					for (int i = lo; i < hi; i++) {
						double ex = col.x[i] - x, ey = col.y[i] - y, ez = col.z[i] - z;
						if (ball ? ex * ex + ey * ey + ez * ez > r2 : ex * ex + ez * ez > r2) continue;
						su += col.u[i];
						if (col.u[i] >= signature) ss += col.u[i];
						any = true;
					}
				}
			}
			if (any) {
				out[g * 2] = su;
				out[g * 2 + 1] = ss;
				found[g] = true;
			}
		}
	}
}
