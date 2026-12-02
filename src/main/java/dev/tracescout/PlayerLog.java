package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Who joined and left the server, taken from the tab list and saved per server. */
public final class PlayerLog {
	public static final PlayerLog INSTANCE = new PlayerLog();

	public record Event(String name, boolean joined, long time) {}

	private final List<Event> events = new ArrayList<>();
	private Set<String> known = new HashSet<>();
	private boolean baseline = false;

	private PlayerLog() {}

	public void reset() {
		events.clear();
		known = new HashSet<>();
		baseline = false;
	}

	public List<Event> events() {
		return events;
	}

	/** Names currently on the tab list, sorted, as of the last poll. */
	public List<String> online() {
		return new ArrayList<>(new TreeSet<>(known));
	}

	/** Checks the tab list; call every few seconds. */
	public void tick(Minecraft mc, ClientLevel level) {
		Set<String> now = Labels.onlineNamesExact(mc);
		if (now.isEmpty()) return;
		if (!baseline) { // the first list is everyone who was already there, not a wave of joins
			known = now;
			baseline = true;
			return;
		}
		long t = System.currentTimeMillis();
		String self = mc.player == null ? "" : mc.player.getName().getString();
		String key = AreaMemory.serverKey(mc);
		for (String n : now) {
			if (known.contains(n) || n.equals(self)) continue;
			add(new Event(n, true, t), key);
			if (Config.INSTANCE.watchAlerts && Config.INSTANCE.watchList.contains(n.toLowerCase(Locale.ROOT))) Ping.notifyArea("Watched player " + n + " joined the server");
		}
		for (String n : known) {
			if (now.contains(n) || n.equals(self)) continue;
			add(new Event(n, false, t), key);
		}
		known = now;
	}

	private void add(Event e, String serverKey) {
		events.add(e);
		while (events.size() > 100) events.remove(0);
		if (Config.INSTANCE.logPlayers) {
			LogFiles.append("players-" + serverKey + ".log", java.time.Instant.ofEpochMilli(e.time()) + "," + e.name() + "," + (e.joined() ? "joined" : "left"));
		}
	}
}
