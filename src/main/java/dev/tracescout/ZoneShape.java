package dev.tracescout;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The drawable shape of a set of chunks (a structure on the chunk map): rows of chunks side by side as rectangles, the
 * outline as the chunk sides that do not touch another chunk of the set, and the middle for a label. All in chunk
 * units. No Minecraft classes are used here, so it can be tested on its own.
 */
public final class ZoneShape {
	/** Tint runs (cx, cz, length), outline edges (x0, z0, x1, z1), and the middle. */
	public final int[] tint, edges;
	public final double midX, midZ;

	private ZoneShape(int[] tint, int[] edges, double midX, double midZ) {
		this.tint = tint;
		this.edges = edges;
		this.midX = midX;
		this.midZ = midZ;
	}

	/** {@code columns} holds StructureZones.key(cx, cz) values. */
	public static ZoneShape of(Set<Long> columns) {
		List<long[]> cols = new ArrayList<>();
		double sx = 0, sz = 0;
		for (long k : columns) {
			int cx = StructureZones.keyX(k), cz = StructureZones.keyZ(k);
			cols.add(new long[] {cz, cx});
			sx += cx + 0.5;
			sz += cz + 0.5;
		}
		cols.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
		List<Integer> tint = new ArrayList<>();
		for (int i = 0; i < cols.size(); ) {
			int cz = (int) cols.get(i)[0], start = (int) cols.get(i)[1], len = 1;
			while (i + len < cols.size() && cols.get(i + len)[0] == cz && cols.get(i + len)[1] == start + len) len++;
			tint.add(start);
			tint.add(cz);
			tint.add(len);
			i += len;
		}
		List<Integer> edges = new ArrayList<>();
		for (long k : columns) {
			int cx = StructureZones.keyX(k), cz = StructureZones.keyZ(k);
			if (!columns.contains(StructureZones.key(cx, cz - 1))) add(edges, cx, cz, cx + 1, cz);
			if (!columns.contains(StructureZones.key(cx, cz + 1))) add(edges, cx, cz + 1, cx + 1, cz + 1);
			if (!columns.contains(StructureZones.key(cx - 1, cz))) add(edges, cx, cz, cx, cz + 1);
			if (!columns.contains(StructureZones.key(cx + 1, cz))) add(edges, cx + 1, cz, cx + 1, cz + 1);
		}
		int n = Math.max(1, columns.size());
		return new ZoneShape(toArray(tint), toArray(edges), sx / n, sz / n);
	}

	private static void add(List<Integer> e, int x0, int z0, int x1, int z1) {
		e.add(x0);
		e.add(z0);
		e.add(x1);
		e.add(z1);
	}

	private static int[] toArray(List<Integer> l) {
		int[] a = new int[l.size()];
		for (int i = 0; i < a.length; i++) a[i] = l.get(i);
		return a;
	}
}
