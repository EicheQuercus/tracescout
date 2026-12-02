package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AreaMergeTest {
	private static int[] groups(double[][] pts, int[] zone, double dist) {
		int n = pts.length;
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		for (int i = 0; i < n; i++) {
			x[i] = pts[i][0];
			y[i] = 30;
			z[i] = pts[i][1];
			w[i] = pts[i][2];
		}
		return AreaMerge.groups(x, y, z, w, zone, dist);
	}

	@Test
	void twoShaftsOfOneMineshaftNetworkStaySeparate() {
		// one mineshaft network (zone 0) with a shaft at x 600 and another 100 blocks away: two entries, each at its shaft
		int[] g = groups(new double[][] {{600, 500, 20}, {606, 504, 5}, {700, 520, 15}, {703, 515, 4}}, new int[] {0, 0, 0, 0}, 40);
		assertEquals(g[0], g[1], "parts of the first shaft join");
		assertEquals(g[2], g[3], "parts of the second shaft join");
		assertNotEquals(g[0], g[2], "the two shafts are not one entry in the middle");
	}

	@Test
	void differentStructuresAndOutsideAreasNeverJoin() {
		int[] g = groups(new double[][] {{0, 0, 10}, {5, 0, 10}, {10, 0, 10}}, new int[] {0, 1, -1}, 40);
		assertNotEquals(g[0], g[1]);
		assertNotEquals(g[0], g[2]);
		assertNotEquals(g[1], g[2]);
	}

	@Test
	void outsideStructuresItWorksAsBefore() {
		int[] g = groups(new double[][] {{0, 0, 10}, {30, 0, 5}, {90, 0, 5}}, new int[] {-1, -1, -1}, 40);
		assertEquals(g[0], g[1]);
		assertNotEquals(g[0], g[2]);
	}

	@Test
	void mergingOffJoinsNothing() {
		int[] g = groups(new double[][] {{0, 0, 10}, {1, 0, 10}}, new int[] {0, 0}, 0);
		assertNotEquals(g[0], g[1]);
	}
}
