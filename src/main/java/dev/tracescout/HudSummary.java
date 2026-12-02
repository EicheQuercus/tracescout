package dev.tracescout;

import net.minecraft.client.player.LocalPlayer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure HUD string formatting: the chunk-age line, the nearest Nether link line, the /tracescout why explanation,
 * and the probable-movement-trail line. Holds no state of its own; the age line is cached on the tracker's state.
 */
final class HudSummary {
	private final Tracker t;

	HudSummary(Tracker t) {
		this.t = t;
	}

	/** One HUD line about chunk ages, or null when there is nothing worth saying. Worked out at most once a second. */
	String chunkAgeSummary(LocalPlayer player) {
		Config cfg = Config.INSTANCE;
		if (!cfg.detectNewChunks) return null;
		long nowMs = System.currentTimeMillis();
		if (nowMs - t.state.ageLineAt < 1000) return t.state.cachedAgeLine;
		t.state.ageLineAt = nowMs;
		t.state.cachedAgeLine = buildAgeLine(player, cfg);
		return t.state.cachedAgeLine;
	}

	private String buildAgeLine(LocalPlayer player, Config cfg) {
		int pcx = player.getBlockX() >> 4, pcz = player.getBlockZ() >> 4;
		int r = Math.max(8, Math.min(48, cfg.radiusChunks * 2));
		ChunkAges.Trail tr = t.oldChunkTrail(player);
		if (tr != null) {
			int bx = tr.targetX() * 16 + 8, bz = tr.targetZ() * 16 + 8;
			double dx = bx + 0.5 - player.getX(), dz = bz + 0.5 - player.getZ();
			return (tr.line() ? "Old-chunk trail: " : "Old patch: ") + tr.size() + " chunks, end " + Math.round(Math.sqrt(dx * dx + dz * dz))
				+ "m " + Util.compass(dx, dz) + (TrailFollower.active() ? " [following]" : "");
		}
		int[] c = t.ages.counts(pcx, pcz, r);
		int known = c[0] + c[1];
		if (c[1] == 0 && c[0] + c[2] >= 150) return "No new chunks seen: this world may be pre-generated";
		if (known >= 20 && c[0] * 10 >= known * 8) return "Old land: " + Math.round(100.0 * c[0] / known) + "% of chunks around were loaded before";
		return null;
	}

	/** HUD line for the nearest linked spot within 1000 blocks, or null. */
	String linkSummary(LocalPlayer p) {
		return t.clusterEngine.linkSummary(p);
	}

	/**
	 * Why an area is scored the way it is, for /tracescout why: its strongest signal types, and every structure that
	 * was considered for it with its evidence (units, of which signature or better), how much of the area it explains,
	 * and what was decided.
	 */
	List<String> explainArea(Tracker.Cluster c) {
		Config cfg = Config.INSTANCE;
		double cap = Math.max(0.1, cfg.typeCap), need = Math.max(1, cfg.suppressionMinMarkers);
		List<String> out = new ArrayList<>();
		out.add(c.label + ": " + c.confidence + "% (score " + Math.round(c.score) + ") at " + (int) Math.floor(c.x) + ", "
			+ (int) Math.floor(c.y) + ", " + (int) Math.floor(c.z) + (c.structure != null ? ", inside " + c.structure : ", in no structure"));
		List<Map.Entry<String, Double>> types = new ArrayList<>(c.typeW.entrySet());
		types.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
		StringBuilder sb = new StringBuilder("Signals:");
		for (int i = 0; i < Math.min(8, types.size()); i++) {
			sb.append(' ').append(Util.pretty(types.get(i).getKey())).append(' ').append(String.format(Locale.ROOT, "%.1f", types.get(i).getValue()));
			if (i < Math.min(8, types.size()) - 1) sb.append(',');
		}
		out.add(sb.toString());
		if (!cfg.suppressStructures) {
			out.add("Natural structure filter is off");
			return out;
		}
		List<StructureZones.Zone> zs = t.zones.allAt(c.x, c.y, c.z);
		if (zs.isEmpty()) out.add("Inside no recognised structure (" + t.zones.provenCount() + " recognised near you)");
		for (StructureZones.Zone z : zs) {
			out.add("Inside " + z.group + ": evidence " + String.format(Locale.ROOT, "%.1f", z.units) + " (" + String.format(Locale.ROOT, "%.1f", z.anchored)
				+ " signature), explains " + Math.round(Structures.explained(z.group, c.typeW, cap)) + " points");
		}
		if (c.near.isEmpty()) out.add("No structure blocks within reach");
		for (Map.Entry<String, double[]> e : c.near.entrySet()) {
			if (!Structures.isStructure(e.getKey())) continue;
			double[] v = e.getValue();
			String verdict = !ClusterEngine.allowStructure(e.getKey(), t.dim) ? "wrong dimension"
				: v[0] < need ? "not enough (needs " + (int) need + ")"
				: Structures.best(Map.of(e.getKey(), v), need) != null ? "enough"
				: e.getKey().equals("village") && Structures.villageByMakeup(c.near, need, c.typeW, cap, c.villagersNear) ? "no bell, but the area is a village's make-up"
				: "only everyday blocks (needs a bell, cobweb, spawner...)";
			out.add("Near: " + e.getKey() + " evidence " + String.format(Locale.ROOT, "%.1f", v[0]) + " (" + String.format(Locale.ROOT, "%.1f", v[1])
				+ " signature), explains " + Math.round(Structures.explained(e.getKey(), c.typeW, cap)) + " points: " + verdict);
		}
		return out;
	}

	/**
	 * Summary of a probable movement path, or null. A trail must be several well-spaced points, close together in time,
	 * long enough, roughly straight, and recent. Clusters of drops in one place (farms, fights) never qualify.
	 */
	String trailSummary(LocalPlayer player) {
		Config cfg = Config.INSTANCE;
		if (!cfg.trailEnabled || !cfg.detectDrops || t.state.trail.size() < Math.max(2, cfg.trailMinPoints)) return null;
		List<Tracker.Trail> sorted = new ArrayList<>(t.state.trail);
		sorted.sort(Comparator.comparingLong(Tracker.Trail::time));

		// walk backwards from the newest point, chaining points that are close in space and time
		List<Tracker.Trail> chain = new ArrayList<>();
		chain.add(sorted.get(sorted.size() - 1));
		long maxGap = cfg.trailMaxGapSeconds * 1000L;
		for (int i = sorted.size() - 2; i >= 0; i--) {
			Tracker.Trail tr = sorted.get(i);
			Tracker.Trail prev = chain.get(chain.size() - 1);
			double d = Math.sqrt(Tracker.sq(tr.pos().getX() - prev.pos().getX()) + Tracker.sq(tr.pos().getZ() - prev.pos().getZ()));
			if (prev.time() - tr.time() > maxGap || d > cfg.trailLinkDistance) break;
			if (d < cfg.trailMinSpacing) continue;
			chain.add(tr);
		}
		if (chain.size() < Math.max(2, cfg.trailMinPoints)) return null;
		Collections.reverse(chain);

		double path = 0;
		for (int i = 1; i < chain.size(); i++) {
			path += Math.sqrt(Tracker.sq(chain.get(i).pos().getX() - chain.get(i - 1).pos().getX())
				+ Tracker.sq(chain.get(i).pos().getZ() - chain.get(i - 1).pos().getZ()));
		}
		Tracker.Trail first = chain.get(0), last = chain.get(chain.size() - 1);
		double dx = last.pos().getX() - first.pos().getX();
		double dz = last.pos().getZ() - first.pos().getZ();
		double net = Math.sqrt(dx * dx + dz * dz);
		if (path < cfg.trailMinLength || net / Math.max(1.0, path) < cfg.trailMinStraightness) return null;

		long ageSec = (System.currentTimeMillis() - last.time()) / 1000L;
		if (ageSec > cfg.trailShowSeconds) return null;
		return "Trail: " + chain.size() + " pts heading " + Util.compass(dx, dz) + ", " + (int) Math.round(net) + "m long, last "
			+ Util.distance(player, last.pos()) + "m away (" + ageSec + "s ago)";
	}
}
