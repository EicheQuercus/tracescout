package dev.tracescout;

import net.minecraft.client.player.LocalPlayer;

/**
 * Follows an old-chunk trail with Baritone. Off by default and never saved as on: it has to be switched on again
 * every session, so the game never starts walking by itself after a restart.
 *
 * <p>It stops by itself when: the switch is turned off, the panic key is pressed, you disconnect or change dimension,
 * the trail is lost for 30 seconds, or (by default) a strong area shows up, so you arrive near what the trail led to.
 */
public final class TrailFollower {
	private TrailFollower() {}

	private static boolean active = false;
	private static int goalX, goalZ;
	private static long goalAt = 0;
	private static int lostSeconds = 0;
	private static double heading = Double.NaN;
	private static boolean warned = false;
	/** Strong areas that were already there when following began; only new ones stop it. Null until the first tick. */
	private static java.util.List<double[]> known = null;

	public static boolean active() {
		return active;
	}

	/** The heading followed so far (radians), so the trail finder keeps going the same way. NaN when not following. */
	public static double heading() {
		return active ? heading : Double.NaN;
	}

	/** Called when the switch is turned on. Returns false (and turns it back off) when Baritone is missing. */
	public static boolean start() {
		Config cfg = Config.INSTANCE;
		if (!BaritoneBridge.available()) {
			cfg.followTrail = false;
			Message.force("Trail following needs Baritone, and it is not installed (or its API changed)");
			return false;
		}
		if (!warned) {
			warned = true;
			Message.force("Following trails with Baritone. Automatic movement is botting: fine on anarchy servers, bannable on most others");
		} else Message.force("Following old-chunk trails with Baritone (press again to stop)");
		TraceScoutClient.stopWalk();
		lostSeconds = 0;
		known = null;
		return true;
	}

	/** Stops following and cancels Baritone, but only if Trace Scout started it. */
	public static void stop(String why) {
		Config cfg = Config.INSTANCE;
		boolean wasOn = active || cfg.followTrail;
		cfg.followTrail = false;
		if (active) {
			BaritoneBridge.cancel();
			active = false;
			heading = Double.NaN;
		}
		if (wasOn && why != null && !why.isEmpty()) Message.force("Stopped following the trail: " + why);
	}

	private static boolean isKnown(Tracker.Cluster c) {
		for (double[] k : known) {
			double dx = k[0] - c.x, dz = k[1] - c.z;
			if (dx * dx + dz * dz < 64 * 64) return true;
		}
		return false;
	}

	/** Called once a second by the tracker. */
	static void tick(Tracker t, LocalPlayer p, Config cfg) {
		if (!cfg.followTrail) {
			if (active) stop(null);
			return;
		}
		if (!BaritoneBridge.available()) {
			stop("Baritone stopped responding");
			cfg.followTrail = false;
			return;
		}
		if (cfg.followStopOnArea) {
			if (known == null) { // remember what was already strong when following began
				known = new java.util.ArrayList<>();
				for (Tracker.Cluster c : t.clusters) if (c.confidence >= cfg.pingConfidence) known.add(new double[] {c.x, c.z});
			}
			for (Tracker.Cluster c : t.clusters) {
				if (c.confidence < cfg.pingConfidence || isKnown(c)) continue;
				stop("found " + c.label + " " + c.confidence + "% at " + Math.round(c.x) + ", " + Math.round(c.y) + ", " + Math.round(c.z));
				return;
			}
		}
		ChunkAges.Trail tr = t.oldChunkTrail(p);
		if (tr == null || !tr.line()) {
			if (++lostSeconds >= 30) stop("the trail was lost");
			return;
		}
		lostSeconds = 0;
		heading = tr.heading();
		// aim a few chunks past the far end, so Baritone keeps going into land that is still loading
		int tx = tr.targetX() * 16 + 8 + (int) Math.round(Math.cos(heading) * 48);
		int tz = tr.targetZ() * 16 + 8 + (int) Math.round(Math.sin(heading) * 48);
		long now = System.currentTimeMillis();
		double moved = Math.hypot(tx - goalX, tz - goalZ);
		if (!active || moved > 24 || (now - goalAt > 15_000 && !BaritoneBridge.isPathing())) {
			if (BaritoneBridge.goXZ(tx, tz)) {
				active = true;
				goalX = tx;
				goalZ = tz;
				goalAt = now;
			} else {
				stop("Baritone did not accept the goal");
			}
		}
	}
}
