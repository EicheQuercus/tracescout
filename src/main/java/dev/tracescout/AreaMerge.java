package dev.tracescout;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which areas are joined into one entry. Areas are joined by distance: strongest first, each joins the nearest
 * group whose centre is within {@code mergeDist} blocks (see Grouper), so a long town or a row of bases cannot chain
 * into one huge area.
 *
 * <p>Inside a natural structure the same rule applies, but only among areas of that structure. Before, every
 * area inside one structure became a single entry placed at their weighted middle. A mineshaft network can span
 * hundreds of blocks, so that middle could be empty ground between two shafts, and the arrow pointed there. The
 * structure is still recognised as a whole (every fragment knows it is part of it); only the list is by distance.
 * Areas of different structures, or inside one and outside any, are never joined.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class AreaMerge {
	private AreaMerge() {}

	/**
	 * Group number of each area (areas with the same number become one entry). {@code zone} is the structure an area
	 * belongs to, or -1. With {@code mergeDist} 0 nothing is joined.
	 */
	public static int[] groups(double[] x, double[] y, double[] z, double[] w, int[] zone, double mergeDist) {
		int n = x.length;
		int[] parent = new int[n];
		for (int i = 0; i < n; i++) parent[i] = i;
		if (mergeDist <= 0 || n < 2) return parent;
		Map<Integer, List<Integer>> byZone = new HashMap<>();
		for (int i = 0; i < n; i++) byZone.computeIfAbsent(zone[i] < 0 ? -1 : zone[i], k -> new ArrayList<>()).add(i);
		for (List<Integer> members : byZone.values()) {
			if (members.size() < 2) continue;
			members.sort((a, b) -> Double.compare(w[b], w[a]));
			int m = members.size();
			double[] fx = new double[m], fy = new double[m], fz = new double[m], fw = new double[m];
			for (int k = 0; k < m; k++) {
				int i = members.get(k);
				fx[k] = x[i];
				fy[k] = y[i];
				fz[k] = z[i];
				fw[k] = Math.max(1e-6, w[i]);
			}
			Grouper.Result g = Grouper.group(fx, fy, fz, fw, m, mergeDist);
			int[] first = new int[g.count];
			java.util.Arrays.fill(first, -1);
			for (int k = 0; k < m; k++) {
				int gi = g.of[k];
				if (first[gi] < 0) first[gi] = members.get(k);
				else parent[members.get(k)] = first[gi];
			}
		}
		return parent;
	}
}
