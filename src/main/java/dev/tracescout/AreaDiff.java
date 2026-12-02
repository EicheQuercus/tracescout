package dev.tracescout;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * "Watch for changes" on a remembered area: a snapshot of the signal blocks around the area's
 * centre, and the comparison of that snapshot with what is there now, so a raid or a renovation is noticed.
 */
final class AreaDiff {
	/** How far around a watched area's centre its snapshot reaches, in blocks. */
	static final int RADIUS = 24;

	/** One signal-block type whose count changed: positive = added, negative = removed. */
	record Change(String type, int delta) {}

	private AreaDiff() {}

	/**
	 * The weighted block signals within {@link #RADIUS} of (x, y, z), counted by signal key, from the scanned
	 * chunks covering the box. Returns null while any of those chunks has not been scanned, so a caller can tell
	 * "not loaded yet" from "loaded and empty".
	 */
	static Map<String, Integer> snapshot(TrackerState state, int x, int y, int z) {
		int x0 = x - RADIUS, x1 = x + RADIUS, y0 = y - RADIUS, y1 = y + RADIUS, z0 = z - RADIUS, z1 = z + RADIUS;
		int cx0 = Math.floorDiv(x0, 16), cx1 = Math.floorDiv(x1, 16);
		int cz0 = Math.floorDiv(z0, 16), cz1 = Math.floorDiv(z1, 16);
		Map<String, Integer> counts = new HashMap<>();
		for (int cx = cx0; cx <= cx1; cx++) {
			for (int cz = cz0; cz <= cz1; cz++) {
				Tracker.ChunkData cd = state.chunks.get(Util.key(cx, cz));
				if (cd == null || cd.fastAt == Tracker.NEVER) return null; // one of the covering chunks has not been fast-scanned yet
				for (Tracker.Signal s : cd.fast) add(s, counts, x0, x1, y0, y1, z0, z1);
			}
		}
		return counts;
	}

	/** Counts one signal if it is a real block type inside the box (the heuristic "tracescout:*" signals are not blocks). */
	private static void add(Tracker.Signal s, Map<String, Integer> counts, int x0, int x1, int y0, int y1, int z0, int z1) {
		String k = s.type();
		if (!k.startsWith("minecraft:")) return;
		BlockPos p = s.pos();
		if (p.getX() < x0 || p.getX() > x1 || p.getY() < y0 || p.getY() > y1 || p.getZ() < z0 || p.getZ() > z1) return;
		counts.merge(k, 1, Integer::sum);
	}

	/** Every type whose count differs between two snapshots, biggest change first, then by name. */
	static List<Change> diff(Map<String, Integer> before, Map<String, Integer> after) {
		Set<String> types = new HashSet<>(before.keySet());
		types.addAll(after.keySet());
		List<Change> out = new ArrayList<>();
		for (String t : types) {
			int d = after.getOrDefault(t, 0) - before.getOrDefault(t, 0);
			if (d != 0) out.add(new Change(t, d));
		}
		out.sort((a, b) -> {
			int c = Integer.compare(Math.abs(b.delta()), Math.abs(a.delta()));
			return c != 0 ? c : a.type().compareTo(b.type());
		});
		return out;
	}

	/** "+2 chests, -1 shulker box": additions first, then removals, at most four terms. */
	static String describe(List<Change> changes) {
		List<String> plus = new ArrayList<>(), minus = new ArrayList<>();
		for (Change c : changes) (c.delta() > 0 ? plus : minus).add(term(c));
		List<String> all = new ArrayList<>(plus);
		all.addAll(minus);
		StringBuilder sb = new StringBuilder();
		int n = Math.min(all.size(), 4);
		for (int i = 0; i < n; i++) {
			if (i > 0) sb.append(", ");
			sb.append(all.get(i));
		}
		if (all.size() > 4) sb.append(", …");
		return sb.toString();
	}

	private static String term(Change c) {
		int n = Math.abs(c.delta());
		String name = name(c.type());
		if (n != 1) name += "s";
		return (c.delta() > 0 ? "+" : "-") + n + " " + name;
	}

	/** "minecraft:shulker_box" → "shulker box". */
	static String name(String key) {
		int i = key.indexOf(':');
		String p = i >= 0 ? key.substring(i + 1) : key;
		return p.replace('_', ' ');
	}
}
