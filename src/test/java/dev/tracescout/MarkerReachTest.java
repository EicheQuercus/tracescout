package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MarkerReachTest {
	/** The column totals give the same sums as checking every marker. */
	@Test
	void matchesCheckingEveryMarker() {
		Random r = new Random(23);
		double[] reach = {112, 56, 16, 40, -1};
		boolean[] sphere = {false, false, false, true, false};
		double vertical = 40, signature = 3;
		for (int t = 0; t < 30; t++) {
			MarkerReach mr = new MarkerReach(reach, sphere, vertical, signature);
			int n = 200 + r.nextInt(4000);
			int[][] m = new int[n][4];
			float[] u = new float[n];
			for (int i = 0; i < n; i++) {
				m[i][0] = r.nextInt(600) - 300;
				m[i][1] = r.nextInt(160) - 80;
				m[i][2] = r.nextInt(600) - 300;
				m[i][3] = r.nextInt(reach.length);
				u[i] = r.nextInt(3) == 0 ? 3f : r.nextInt(2) == 0 ? 1f : 0.5f;
				mr.add(m[i][0], m[i][1], m[i][2], m[i][3], u[i]);
			}
			mr.build();
			double[] out = new double[reach.length * 2];
			boolean[] found = new boolean[reach.length];
			for (int q = 0; q < 200; q++) {
				double x = r.nextInt(700) - 350 + r.nextDouble(), y = r.nextInt(200) - 100 + r.nextDouble(), z = r.nextInt(700) - 350 + r.nextDouble();
				mr.query(x, y, z, out, found);
				double[] want = new double[reach.length * 2];
				boolean[] wantFound = new boolean[reach.length];
				for (int i = 0; i < n; i++) {
					int g = m[i][3];
					if (reach[g] < 0) continue;
					double ex = m[i][0] - x, ey = m[i][1] - y, ez = m[i][2] - z;
					if (sphere[g]) {
						if (ex * ex + ey * ey + ez * ez > reach[g] * reach[g]) continue;
					} else if (ex * ex + ez * ez > reach[g] * reach[g] || Math.abs(ey) > vertical) {
						continue;
					}
					want[g * 2] += u[i];
					if (u[i] >= signature) want[g * 2 + 1] += u[i];
					wantFound[g] = true;
				}
				for (int g = 0; g < reach.length; g++) {
					assertEquals(wantFound[g], found[g], "group " + g + " found");
					assertEquals(want[g * 2], out[g * 2], 1e-6, "group " + g + " units");
					assertEquals(want[g * 2 + 1], out[g * 2 + 1], 1e-6, "group " + g + " signature units");
				}
			}
		}
	}
}
