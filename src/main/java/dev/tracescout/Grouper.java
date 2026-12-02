package dev.tracescout;

import java.util.HashMap;
import java.util.Map;

/**
 * Greedy grouping of weighted points into areas: each point joins the nearest existing area whose centre is within the
 * radius (the centre then moves towards the point, weighted), otherwise it starts a new area. Points should be given
 * strongest first. A hash grid makes this fast for thousands of points. Plain numbers only, so it can be tested alone.
 */
public final class Grouper {
	private Grouper() {}

	public static final class Result {
		public int count;
		public int[] of;
		public double[] x, y, z, sumW;
		public int[] n;
	}

	private static final class IntList {
		int[] a = new int[2];
		int size;

		void add(int v) {
			if (size == a.length) a = java.util.Arrays.copyOf(a, size * 2);
			a[size++] = v;
		}

		void remove(int v) {
			for (int i = 0; i < size; i++) {
				if (a[i] == v) {
					a[i] = a[--size];
					return;
				}
			}
		}
	}

	private static long key(int cx, int cy, int cz) {
		return ChunkKey.spread(((cx & 0x1FFFFFL) << 42) | ((cy & 0x1FFFFFL) << 21) | (cz & 0x1FFFFFL)); // spread: plain packing hashes badly
	}

	private static int cell(double v, double size) {
		return (int) Math.floor(v / size);
	}

	public static Result group(double[] px, double[] py, double[] pz, double[] w, int count, double radius) {
		Result r = new Result();
		r.of = new int[count];
		r.x = new double[count];
		r.y = new double[count];
		r.z = new double[count];
		r.sumW = new double[count];
		r.n = new int[count];
		double size = Math.max(1.0, radius);
		double r2 = radius * radius;
		Map<Long, IntList> grid = new HashMap<>();
		int clusters = 0;
		for (int i = 0; i < count; i++) {
			double sx = px[i], sy = py[i], sz = pz[i];
			int gx = cell(sx, size), gy = cell(sy, size), gz = cell(sz, size);
			int best = -1;
			double bd = Double.MAX_VALUE;
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						IntList list = grid.get(key(gx + dx, gy + dy, gz + dz));
						if (list == null) continue;
						for (int k = 0; k < list.size; k++) {
							int c = list.a[k];
							double ex = r.x[c] - sx, ey = r.y[c] - sy, ez = r.z[c] - sz;
							double d = ex * ex + ey * ey + ez * ez;
							if (d < bd || (d == bd && c < best)) {
								bd = d;
								best = c;
							}
						}
					}
				}
			}
			if (best >= 0 && bd <= r2) {
				long ok = key(cell(r.x[best], size), cell(r.y[best], size), cell(r.z[best], size));
				double total = r.sumW[best] + w[i];
				if (total > 0) { // a zero-weight signal (points set to 0) joins without moving the centre, never to NaN
					r.x[best] = (r.x[best] * r.sumW[best] + sx * w[i]) / total;
					r.y[best] = (r.y[best] * r.sumW[best] + sy * w[i]) / total;
					r.z[best] = (r.z[best] * r.sumW[best] + sz * w[i]) / total;
				}
				r.sumW[best] = total;
				r.n[best]++;
				r.of[i] = best;
				long nk = key(cell(r.x[best], size), cell(r.y[best], size), cell(r.z[best], size));
				if (nk != ok) {
					IntList from = grid.get(ok);
					if (from != null) from.remove(best);
					grid.computeIfAbsent(nk, k -> new IntList()).add(best);
				}
			} else {
				int c = clusters++;
				r.x[c] = sx;
				r.y[c] = sy;
				r.z[c] = sz;
				r.sumW[c] = w[i];
				r.n[c] = 1;
				r.of[i] = c;
				grid.computeIfAbsent(key(gx, gy, gz), k -> new IntList()).add(c);
			}
		}
		r.count = clusters;
		return r;
	}

	/** Signals ready for {@link #group}: strongest first, possibly condensed. Parallel arrays of length {@code count}. */
	public static final class Prepared {
		public int count;
		public double[] x, y, z, w;
		/** Signal type id of each point, and how many original signals it stands for. */
		public int[] type, mult;
		/** Cell size used to condense (0 = not condensed). */
		public double cell;
		/** Signals left out because even the largest cells were not enough (0 almost always). */
		public int dropped;
		/** Weight behind each centre (as w, but a zero-weight signal still counts a tiny bit so its centre is defined). */
		double[] cw;
	}

	/** Smallest cube used for condensing: it keeps the packed cube key exact anywhere inside the world border. */
	private static final double MIN_CELL = 4.0;

	/**
	 * Gets signals ready for grouping, strongest first, keeping the count at most {@code limit} so grouping stays cheap.
	 *
	 * <p>Up to the limit nothing changes: the points come back in a stable strongest-first order, exactly as before.
	 * Above it, signals of the same type in the same small cube are first combined into one point at their weighted
	 * centre, carrying their total weight. That keeps every type's total in every area exactly the same (a farm of 300
	 * farmland still adds 300 farmland's worth, which the per-type cap then limits as usual), where cutting the list
	 * dropped whole kinds of weaker signals across the map. The cube starts at {@code minCell} blocks and doubles up to
	 * {@code maxCell} (the grouping radius: areas closer than that are joined afterwards anyway); each step works on the
	 * points the step before made, so it gets cheaper as it goes. Only if that is still too many are the weakest
	 * combined points left out, and counted.
	 */
	public static Prepared prepare(double[] px, double[] py, double[] pz, double[] w, int[] type, int count, int limit,
		double minCell, double maxCell) {
		Prepared p = new Prepared();
		p.count = count;
		p.x = px;
		p.y = py;
		p.z = pz;
		p.w = w;
		p.type = type;
		if (count > limit) {
			p.mult = new int[count];
			java.util.Arrays.fill(p.mult, 1);
			p.cw = new double[count];
			for (int i = 0; i < count; i++) p.cw[i] = w[i] > 0 ? w[i] : 1e-9;
			double cell = Math.max(MIN_CELL, minCell), top = Math.max(cell, maxCell);
			// a cube seldom holds more than one layer (cell x cell) of one kind of signal, so skip cubes too small to
			// combine the average number of signals per point needed; they would cost a full pass for little
			double need = (double) count / Math.max(1, limit);
			while (cell < top && cell * cell < need) cell = Math.min(cell * 2, top);
			while (p.count > limit) {
				p = condense(p, cell);
				if (cell >= top) break;
				cell = Math.min(cell * 2, top);
			}
		}
		return sortAndCut(p, Math.max(0, limit));
	}

	/**
	 * One chunk's signals combined ahead of time in the smallest cubes (per type), kept until the chunk changes.
	 * A chunk is a whole number of these cubes, so combining chunk by chunk gives the same points as combining all at
	 * once; {@link #prepareCondensed} then goes on from there.
	 */
	public static Prepared condenseSmall(double[] px, double[] py, double[] pz, double[] w, int[] type, int count) {
		Prepared p = new Prepared();
		p.count = count;
		p.x = px;
		p.y = py;
		p.z = pz;
		p.w = w;
		p.type = type;
		p.mult = new int[count];
		java.util.Arrays.fill(p.mult, 1);
		p.cw = new double[count];
		for (int i = 0; i < count; i++) p.cw[i] = w[i] > 0 ? w[i] : 1e-9;
		return condense(p, MIN_CELL);
	}

	/** The centre weights of a prepared set (for joining condensed sets). */
	public static double[] centreWeights(Prepared p) {
		return p.cw;
	}

	/**
	 * Like {@link #prepare} with more than {@code limit} signals, for points of which some were already combined by
	 * {@link #condenseSmall} ({@code cw} and {@code mult} as it left them; 1 for plain signals). {@code rawCount} is the
	 * number of signals behind them, which picks the cube size exactly as prepare would.
	 */
	public static Prepared prepareCondensed(double[] px, double[] py, double[] pz, double[] w, double[] cw, int[] mult, int[] type,
		int count, int rawCount, int limit, double minCell, double maxCell) {
		Prepared p = new Prepared();
		p.count = count;
		p.x = px;
		p.y = py;
		p.z = pz;
		p.w = w;
		p.cw = cw;
		p.mult = mult;
		p.type = type;
		double cell = Math.max(MIN_CELL, minCell), top = Math.max(cell, maxCell);
		double need = (double) rawCount / Math.max(1, limit);
		while (cell < top && cell * cell < need) cell = Math.min(cell * 2, top);
		do { // at least once, as prepare does for more than limit signals (the plain signals are not combined yet)
			p = condense(p, cell);
			if (cell >= top) break;
			cell = Math.min(cell * 2, top);
		} while (p.count > limit);
		return sortAndCut(p, Math.max(0, limit));
	}

	/** Combines the points of one type inside one cube of {@code cell} blocks into a single point. */
	static Prepared condense(Prepared in, double cell) {
		int n = in.count;
		// points by type (a counting sort), so the cube key only needs the cube
		int types = 0;
		for (int i = 0; i < n; i++) types = Math.max(types, in.type[i] + 1);
		int[] start = new int[types + 1];
		for (int i = 0; i < n; i++) start[in.type[i] + 1]++;
		for (int t = 0; t < types; t++) start[t + 1] += start[t];
		int[] order = new int[n], fill = java.util.Arrays.copyOf(start, types);
		for (int i = 0; i < n; i++) order[fill[in.type[i]]++] = i;

		double[] sx = new double[n], sy = new double[n], sz = new double[n], sw = new double[n], sc = new double[n];
		int[] st = new int[n], sm = new int[n], one = new int[n];
		int out = 0;
		LongIntMap at = new LongIntMap();
		for (int t = 0; t < types; t++) {
			int from = start[t], to = start[t + 1];
			if (from == to) continue;
			at.reset(to - from);
			for (int o = from; o < to; o++) {
				int i = order[o];
				long k = cubeKey(cell(in.x[i], cell), cell(in.y[i], cell), cell(in.z[i], cell));
				int j = at.get(k);
				if (j < 0) {
					j = out++;
					at.put(k, j);
					st[j] = t;
					one[j] = i + 1;
				} else {
					one[j] = 0; // more than one point in this cube
				}
				double c = in.cw[i];
				sx[j] += in.x[i] * c;
				sy[j] += in.y[i] * c;
				sz[j] += in.z[i] * c;
				sc[j] += c;
				sw[j] += in.w[i];
				sm[j] += in.mult[i];
			}
		}
		Prepared p = new Prepared();
		p.count = out;
		p.x = new double[out];
		p.y = new double[out];
		p.z = new double[out];
		p.w = java.util.Arrays.copyOf(sw, out);
		p.cw = java.util.Arrays.copyOf(sc, out);
		p.type = java.util.Arrays.copyOf(st, out);
		p.mult = java.util.Arrays.copyOf(sm, out);
		p.cell = cell;
		for (int j = 0; j < out; j++) {
			if (one[j] > 0) { // a point alone in its cube stays exactly where it was (x * c / c can move it by a rounding step)
				p.x[j] = in.x[one[j] - 1];
				p.y[j] = in.y[one[j] - 1];
				p.z[j] = in.z[one[j] - 1];
				continue;
			}
			p.x[j] = sx[j] / sc[j];
			p.y[j] = sy[j] / sc[j];
			p.z[j] = sz[j] / sc[j];
		}
		return p;
	}

	/** Cube coordinates packed into one long: 24 bits each across (exact for cubes of 4+ blocks inside the 30M world border), 16 up. */
	private static long cubeKey(int cx, int cy, int cz) {
		return ((cx & 0xFFFFFFL) << 40) | ((cz & 0xFFFFFFL) << 16) | (cy & 0xFFFFL);
	}

	/** A small open-addressing long -> int map (no boxing), reused for each type. */
	private static final class LongIntMap {
		long[] keys = new long[16];
		int[] vals = new int[16];
		int mask = 15;

		void reset(int expected) {
			int cap = 16;
			while (cap < expected * 2) cap <<= 1;
			if (cap > keys.length) {
				keys = new long[cap];
				vals = new int[cap];
			}
			mask = cap - 1;
			java.util.Arrays.fill(vals, 0, cap, -1);
		}

		private int slot(long k) {
			long h = k * 0x9E3779B97F4A7C15L;
			return (int) (h ^ (h >>> 32)) & mask;
		}

		int get(long k) {
			for (int s = slot(k); ; s = (s + 1) & mask) {
				if (vals[s] < 0) return -1;
				if (keys[s] == k) return vals[s];
			}
		}

		void put(long k, int v) {
			for (int s = slot(k); ; s = (s + 1) & mask) {
				if (vals[s] < 0 || keys[s] == k) {
					keys[s] = k;
					vals[s] = v;
					return;
				}
			}
		}
	}

	/** Strongest first (ties keep their order), then at most {@code limit} points. */
	private static Prepared sortAndCut(Prepared in, int limit) {
		Integer[] idx = new Integer[in.count];
		for (int i = 0; i < in.count; i++) idx[i] = i;
		final double[] w = in.w;
		java.util.Arrays.sort(idx, (a, b) -> Double.compare(w[b], w[a])); // a stable sort, like the list sort it replaces
		int n = Math.min(in.count, limit);
		Prepared p = new Prepared();
		p.count = n;
		p.cell = in.cell;
		p.x = new double[n];
		p.y = new double[n];
		p.z = new double[n];
		p.w = new double[n];
		p.type = new int[n];
		p.mult = new int[n];
		for (int i = 0; i < n; i++) {
			int s = idx[i];
			p.x[i] = in.x[s];
			p.y[i] = in.y[s];
			p.z[i] = in.z[s];
			p.w[i] = in.w[s];
			p.type[i] = in.type[s];
			p.mult[i] = in.mult == null ? 1 : in.mult[s];
		}
		for (int i = n; i < in.count; i++) p.dropped += in.mult == null ? 1 : in.mult[idx[i]];
		return p;
	}

	/** The same grouping done the slow, obvious way. Used by the tests to check the grid version. */
	public static Result groupNaive(double[] px, double[] py, double[] pz, double[] w, int count, double radius) {
		Result r = new Result();
		r.of = new int[count];
		r.x = new double[count];
		r.y = new double[count];
		r.z = new double[count];
		r.sumW = new double[count];
		r.n = new int[count];
		double r2 = radius * radius;
		int clusters = 0;
		for (int i = 0; i < count; i++) {
			int best = -1;
			double bd = Double.MAX_VALUE;
			for (int c = 0; c < clusters; c++) {
				double ex = r.x[c] - px[i], ey = r.y[c] - py[i], ez = r.z[c] - pz[i];
				double d = ex * ex + ey * ey + ez * ez;
				if (d < bd) {
					bd = d;
					best = c;
				}
			}
			if (best >= 0 && bd <= r2) {
				double total = r.sumW[best] + w[i];
				if (total > 0) {
					r.x[best] = (r.x[best] * r.sumW[best] + px[i] * w[i]) / total;
					r.y[best] = (r.y[best] * r.sumW[best] + py[i] * w[i]) / total;
					r.z[best] = (r.z[best] * r.sumW[best] + pz[i] * w[i]) / total;
				}
				r.sumW[best] = total;
				r.n[best]++;
				r.of[i] = best;
			} else {
				int c = clusters++;
				r.x[c] = px[i];
				r.y[c] = py[i];
				r.z[c] = pz[i];
				r.sumW[c] = w[i];
				r.n[c] = 1;
				r.of[i] = c;
			}
		}
		r.count = clusters;
		return r;
	}
}
