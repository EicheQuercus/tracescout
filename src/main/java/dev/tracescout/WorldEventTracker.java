package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * The world events: a wither spawning, an End portal opening, the dragon dying, an eye placed in a portal frame.
 * The server sends the first three to every player, so they are remembered per dimension and shown for a while.
 */
final class WorldEventTracker {
	private final Tracker t;
	private final List<Tracker.WorldEvent> events = new ArrayList<>();

	WorldEventTracker(Tracker t) {
		this.t = t;
	}

	List<Tracker.WorldEvent> events() {
		return events;
	}

	/** Forgets every world event of the last dimension (called from {@link Tracker#reset()}). */
	void reset() {
		events.clear();
	}

	/** The most recent world event still worth showing, or null. */
	Tracker.WorldEvent last() {
		if (events.isEmpty() || !Config.INSTANCE.worldEvents) return null;
		Tracker.WorldEvent ev = events.get(events.size() - 1);
		return System.currentTimeMillis() - ev.time() > Config.INSTANCE.worldEventSeconds * 1000L ? null : ev;
	}

	/**
	 * A level event packet arrived (packet hook). Vanilla sends a few of these to every player on the server with the
	 * spot where it happened, so the sound can be heard from that direction: a wither spawning (1023), the ender dragon
	 * dying (1028) and an End portal opening (1038). Servers can limit or hide them; when the position given is right
	 * next to you, it was probably moved there by the server and is shown as direction-only.
	 */
	void onWorldEvent(ClientLevel level, int type, BlockPos pos, boolean global) {
		Config cfg = Config.INSTANCE;
		t.syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.worldEvents || !global || pos == null) return;
		String what;
		String evDim;
		switch (type) {
			case 1023 -> {
				what = "Wither spawned";
				evDim = null; // sent to everyone in every dimension, so the dimension is not known
			}
			case 1028 -> {
				what = "Ender dragon killed";
				evDim = "minecraft:the_end";
			}
			case 1038 -> {
				what = "End portal opened";
				evDim = "minecraft:overworld"; // strongholds are in the Overworld
			}
			default -> {
				return;
			}
		}
		LocalPlayer self = Minecraft.getInstance().player;
		boolean sameDim = evDim == null || evDim.equals(t.dimension());
		boolean hidden = sameDim && self != null && self.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < 40 * 40;
		add(new Tracker.WorldEvent(what, pos.immutable(), evDim, System.currentTimeMillis(), hidden));
		if (!hidden) {
			AreaMemory.INSTANCE.addEvent(evDim != null ? evDim : t.dimension(), pos.getX(), pos.getY(), pos.getZ(),
				what + (evDim == null ? " (dimension unknown)" : ""));
		}
		if (cfg.logPlacements) {
			LogFiles.append("events-" + t.logKey() + ".log", java.time.Instant.now() + "," + what + "," + (evDim == null ? "unknown" : evDim)
				+ "," + pos.getX() + "," + pos.getY() + "," + pos.getZ() + (hidden ? ",position-hidden" : ""));
		}
		if (cfg.pingEnabled) Ping.notifyArea(what + (hidden ? " (position hidden by the server)" : " at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()));
		if (!hidden && cfg.journeyMapLinks && JourneyMapBridge.installed()) JourneyMapBridge.send(pos, evDim != null ? evDim : t.dimension(), what, JourneyMapBridge.RED, false);
	}

	/** Someone placed an Eye of Ender in an End portal frame: a stronghold is being opened. Kept like a world event. */
	void onPortalFrameFilled(ClientLevel level, BlockPos pos, Config cfg) {
		LocalPlayer self = Minecraft.getInstance().player;
		if (self == null) return;
		Player nearest = null;
		double bd = Tracker.USE_REACH * Tracker.USE_REACH;
		for (Player p : level.players()) {
			double d = p.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
			if (d < bd) {
				bd = d;
				nearest = p;
			}
		}
		if (nearest == self) return; // our own eye
		if (nearest != null && t.isFriend(nearest.getName().getString())) return;
		long now = System.currentTimeMillis();
		for (Tracker.WorldEvent w : events) { // a portal has 12 frames: one entry per portal room
			if (w.what().startsWith("Eye placed") && t.dimension().equals(w.dim()) && w.pos().distManhattan(pos) <= 12 && now - w.time() < 10 * 60_000L) return;
		}
		String what = "Eye placed in an End portal frame" + (nearest != null ? " by " + nearest.getName().getString() : "");
		add(new Tracker.WorldEvent(what, pos.immutable(), t.dimension(), now, false));
		AreaMemory.INSTANCE.addEvent(t.dimension(), pos.getX(), pos.getY(), pos.getZ(), "Stronghold portal (eye placed)");
		if (cfg.logPlacements) {
			LogFiles.append("events-" + t.logKey() + ".log", java.time.Instant.ofEpochMilli(now) + "," + what + "," + t.dimension() + ","
				+ pos.getX() + "," + pos.getY() + "," + pos.getZ());
		}
		if (cfg.pingEnabled) Ping.notifyArea(what + " at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
		if (cfg.journeyMapLinks && JourneyMapBridge.installed()) JourneyMapBridge.send(pos, t.dimension(), "Stronghold portal", JourneyMapBridge.RED, false);
	}

	private void add(Tracker.WorldEvent ev) {
		events.add(ev);
		while (events.size() > 20) events.remove(0);
	}
}
