package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrouperTest {
	@Test
	void gridMatchesNaive() {
		Random r = new Random(7);
		for (int t = 0; t < 100; t++) {
			int n = 400;
			double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
			for (int i = 0; i < n; i++) {
				x[i] = r.nextInt(400) - 200;
				y[i] = r.nextInt(80) - 40;
				z[i] = r.nextInt(400) - 200;
				w[i] = 0.5 + r.nextInt(8);
			}
			Grouper.Result a = Grouper.group(x, y, z, w, n, 24), b = Grouper.groupNaive(x, y, z, w, n, 24);
			assertEquals(b.count, a.count);
			assertArrayEquals(b.of, a.of);
		}
	}

	@Test
	void farPointsStaySeparate() {
		double[] x = {0, 1000}, y = {0, 0}, z = {0, 0}, w = {1, 1};
		assertEquals(2, Grouper.group(x, y, z, w, 2, 24).count);
	}
	// ---- condensing instead of cutting the weakest signals

	@Test
	void underTheLimitNothingChanges() {
		Random r = new Random(3);
		int n = 500;
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		int[] t = new int[n];
		for (int i = 0; i < n; i++) {
			x[i] = r.nextInt(200);
			y[i] = r.nextInt(60);
			z[i] = r.nextInt(200);
			w[i] = 0.5 * (1 + r.nextInt(6));
			t[i] = r.nextInt(4);
		}
		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, n, 6000, 4, 12);
		assertEquals(n, p.count);
		assertEquals(0.0, p.cell, 0.0);
		assertEquals(0, p.dropped);
		// the same stable strongest-first order the old list sort gave
		Integer[] idx = new Integer[n];
		for (int i = 0; i < n; i++) idx[i] = i;
		java.util.Arrays.sort(idx, (a, b) -> Double.compare(w[b], w[a]));
		for (int i = 0; i < n; i++) {
			assertEquals(x[idx[i]], p.x[i], 0.0);
			assertEquals(z[idx[i]], p.z[i], 0.0);
			assertEquals(w[idx[i]], p.w[i], 0.0);
			assertEquals(1, p.mult[i]);
		}
	}

	@Test
	void condensingKeepsEveryTypesTotal() {
		Random r = new Random(11);
		int n = 40000, types = 5;
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		int[] t = new int[n];
		double[] want = new double[types];
		for (int i = 0; i < n; i++) {
			int base = r.nextInt(60); // 60 busy bases in a 17x17-chunk view, 40000 signals
			x[i] = (base * 37 % 272) - 136 + r.nextGaussian() * 8;
			y[i] = 30 + (base % 40) + r.nextGaussian() * 3;
			z[i] = (base * 91 % 272) - 136 + r.nextGaussian() * 8;
			w[i] = 0.5 * (1 + r.nextInt(8));
			t[i] = r.nextInt(types);
			want[t[i]] += w[i];
		}
		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, n, 6000, 4, 24);
		assertTrue(p.count <= 6000, "within the limit: " + p.count);
		assertEquals(0, p.dropped);
		double[] got = new double[types];
		int mult = 0;
		for (int i = 0; i < p.count; i++) {
			got[p.type[i]] += p.w[i];
			mult += p.mult[i];
		}
		assertEquals(n, mult, "every signal is still accounted for");
		for (int k = 0; k < types; k++) assertEquals(want[k], got[k], 1e-6, "type " + k);
	}

	@Test
	void aFarmOnlyAreaIsNoLongerCutInABigView() {
		// a town with 7000 chests and furnaces (2 points each), and far away a farm of 300 farmland (1 point each)
		int town = 7000, farm = 300, n = town + farm;
		Random r = new Random(5);
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		int[] t = new int[n];
		for (int i = 0; i < town; i++) {
			x[i] = r.nextInt(160);
			y[i] = 64 + r.nextInt(8);
			z[i] = r.nextInt(160);
			w[i] = 2.0;
			t[i] = 0;
		}
		for (int i = town; i < n; i++) {
			x[i] = 600 + r.nextInt(20);
			y[i] = 64;
			z[i] = 600 + r.nextInt(15);
			w[i] = 1.0;
			t[i] = 1;
		}
		// the old way: strongest first, cut at 6000. The farm is gone completely.
		int farmLeftOld = 0;
		Grouper.Prepared old = Grouper.prepare(x, y, z, w, t, n, n, 4, 12); // sorted, not condensed
		for (int i = 0; i < 6000; i++) if (old.type[i] == 1) farmLeftOld++;
		assertEquals(0, farmLeftOld, "cutting at 6000 dropped every farmland");

		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, n, 6000, 4, 24);
		assertEquals(0, p.dropped);
		Grouper.Result g = Grouper.group(p.x, p.y, p.z, p.w, p.count, 24);
		double farmPoints = 0;
		for (int i = 0; i < p.count; i++) {
			int c = g.of[i];
			if (p.type[i] == 1 && g.x[c] > 500) farmPoints += p.w[i];
		}
		assertEquals(300.0, farmPoints, 1e-9, "the farm keeps all its points, in an area of its own");
	}

	@Test
	void theCentreIsWeighted() {
		double[] x = {0, 2}, y = {64, 64}, z = {0, 0}, w = {1, 3};
		int[] t = {0, 0};
		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, 2, 1, 4, 12);
		assertEquals(1, p.count);
		assertEquals(1.5, p.x[0], 1e-9);
		assertEquals(4.0, p.w[0], 1e-9);
		assertEquals(2, p.mult[0]);
	}

	@Test
	void differentTypesAreNeverCombined() {
		double[] x = {0, 1}, y = {64, 64}, z = {0, 0}, w = {1, 1};
		int[] t = {0, 1};
		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, 2, 1, 4, 12);
		assertEquals(1, p.count, "still over the limit after condensing, so the weaker is left out");
		assertEquals(1, p.dropped);
	}

	@Test
	void onlyWhatCubesCannotHoldIsLeftOutAndCounted() {
		int n = 1000;
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		int[] t = new int[n];
		for (int i = 0; i < n; i++) {
			x[i] = i * 1000; // every signal far from every other
			y[i] = 64;
			w[i] = i; // the weakest have the lowest index
		}
		Grouper.Prepared p = Grouper.prepare(x, y, z, w, t, n, 100, 4, 12);
		assertEquals(100, p.count);
		assertEquals(900, p.dropped);
		for (int i = 0; i < p.count; i++) assertTrue(p.w[i] >= 900, "only the weakest were left out");
	}
	@Test
	void zeroWeightSignalsNeverMakeNaNPositions() {
		double[] x = {10, 11, 12}, y = {64, 64, 64}, z = {5, 5, 6}, w = {0, 0, 0};
		Grouper.Result r = Grouper.group(x, y, z, w, 3, 24);
		assertEquals(1, r.count);
		assertTrue(!Double.isNaN(r.x[0]) && !Double.isNaN(r.z[0]), "centre stays a number: " + r.x[0]);
		Grouper.Result n = Grouper.groupNaive(x, y, z, w, 3, 24);
		assertTrue(!Double.isNaN(n.x[0]));
	}

	/** Combining chunk by chunk first gives the same points as combining everything at once. */
	@Test
	void condensedPerChunkMatchesPrepare() {
		Random r = new Random(19);
		for (int t = 0; t < 20; t++) {
			int n = 9000 + r.nextInt(6000), limit = 6000; // above the limit, but nothing left out (ties make that order-dependent)
			double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
			int[] type = new int[n];
			for (int i = 0; i < n; i++) {
				x[i] = r.nextInt(200) - 100;
				y[i] = r.nextInt(40) - 20;
				z[i] = r.nextInt(200) - 100;
				w[i] = r.nextInt(4) == 0 ? 0 : 0.25 + r.nextInt(8) * 0.25;
				type[i] = r.nextInt(5);
			}
			double maxCell = t % 2 == 0 ? 12.0 : 16.0;
			Grouper.Prepared ref = Grouper.prepare(x, y, z, w, type, n, limit, 4.0, maxCell);
			// the last 500 are "plain" signals (mobs and such); the rest grouped by chunk and combined first
			int plain = t % 4 == 3 ? 500 : 0;
			java.util.Map<Long, java.util.List<Integer>> byChunk = new java.util.HashMap<>();
			for (int i = 0; i < n - plain; i++) byChunk.computeIfAbsent(((long) ((int) x[i] >> 4) << 32) ^ ((int) z[i] >> 4), k -> new java.util.ArrayList<>()).add(i);
			java.util.List<double[]> rows = new java.util.ArrayList<>(); // x y z w cw mult type
			for (java.util.List<Integer> idx : byChunk.values()) {
				int m = idx.size();
				double[] cx = new double[m], cy = new double[m], cz = new double[m], cwt = new double[m];
				int[] ct = new int[m];
				for (int j = 0; j < m; j++) {
					int i = idx.get(j);
					cx[j] = x[i];
					cy[j] = y[i];
					cz[j] = z[i];
					cwt[j] = w[i];
					ct[j] = type[i];
				}
				Grouper.Prepared p = Grouper.condenseSmall(cx, cy, cz, cwt, ct, m);
				double[] pcw = Grouper.centreWeights(p);
				for (int j = 0; j < p.count; j++) rows.add(new double[] {p.x[j], p.y[j], p.z[j], p.w[j], pcw[j], p.mult[j], p.type[j]});
			}
			for (int i = n - plain; i < n; i++) rows.add(new double[] {x[i], y[i], z[i], w[i], w[i] > 0 ? w[i] : 1e-9, 1, type[i]});
			int c = rows.size();
			double[] ax = new double[c], ay = new double[c], az = new double[c], aw = new double[c], acw = new double[c];
			int[] am = new int[c], at = new int[c];
			for (int j = 0; j < c; j++) {
				double[] q = rows.get(j);
				ax[j] = q[0];
				ay[j] = q[1];
				az[j] = q[2];
				aw[j] = q[3];
				acw[j] = q[4];
				am[j] = (int) q[5];
				at[j] = (int) q[6];
			}
			Grouper.Prepared got = Grouper.prepareCondensed(ax, ay, az, aw, acw, am, at, c, n, limit, 4.0, maxCell);
			assertTrue(c < n, "chunks combined first: fewer points");
			assertEquals(ref.count, got.count);
			assertEquals(ref.cell, got.cell);
			assertEquals(0, ref.dropped);
			assertEquals(0, got.dropped);
			// the same points (order can differ between equal weights): compare as sorted rows
			assertEquals(rowsOf(ref), rowsOf(got));
		}
	}

	private static java.util.List<String> rowsOf(Grouper.Prepared p) {
		java.util.List<String> out = new java.util.ArrayList<>();
		for (int i = 0; i < p.count; i++) {
			out.add(String.format(java.util.Locale.ROOT, "%d %.6f %.6f %.6f %.6f %d", p.type[i], p.x[i], p.y[i], p.z[i], p.w[i], p.mult[i]));
		}
		java.util.Collections.sort(out);
		return out;
	}
}
