package dev.tracescout;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What other players are doing right now, read from packets the server already sends to every player nearby so that
 * their game can show it: a chest lid opening, the crack on a block someone is mining, the sound of an anvil.
 *
 * <p><b>The line this keeps to.</b> Only packets vanilla sends to every client in range, for something vanilla shows or
 * plays to that player anyway. Nothing is ever sent to the server. Nothing the server chooses to hide is recovered:
 * a breaker the server does not show you (not loaded, or hidden by a vanish plugin) is ignored, not guessed, and no
 * packet is used beyond the range and purpose vanilla gives it (no triangulating far-away sounds, no anti-xray
 * workarounds, no server bugs).
 *
 * <p>This class decides what an event means and keeps the short-lived memory. Finding out who is nearby needs the
 * world, so that part is in {@link Tracker}. No Minecraft classes are used here, so it can be tested on its own.
 */
public final class PacketActivity {
	/** Someone opened a chest, trapped chest, barrel, ender chest or shulker box. */
	public static final String STORAGE = "tracescout:storage_in_use";
	/** Someone used an anvil, grindstone, smithing table, lectern, jukebox, brewing stand or waxed/scraped copper. */
	public static final String WORKSTATION = "tracescout:workstation_used";
	/** Another player is breaking blocks here. */
	public static final String MINING = "tracescout:mining_now";

	/** Level event: an Eye of Ender placed into an End portal frame (a stronghold being found). */
	public static final int EV_PORTAL_FRAME_FILLED = 1503;

	/**
	 * Level events that only a player's own action causes, with what they mean. Vanilla plays these to players near
	 * the block. Ids are the long-stable vanilla level-event numbers (see LevelEvent in the game).
	 */
	private static final Map<Integer, String> PLAYER_LEVEL_EVENTS = Map.of(
		1010, "Jukebox played",
		1030, "Anvil used",
		1035, "Brewing stand finished", // a player started it moments before
		1042, "Grindstone used",
		1043, "Lectern page turned",
		1044, "Smithing table used",
		3003, "Copper waxed",
		3004, "Copper unwaxed",
		3005, "Copper scraped");

	/** What a local level event means, or null if it is not one we use. */
	public static String levelEventKind(int type) {
		return PLAYER_LEVEL_EVENTS.get(type);
	}

	/** All level events used here (for the hook's quick filter). */
	public static boolean wantsLevelEvent(int type) {
		return type == EV_PORTAL_FRAME_FILLED || PLAYER_LEVEL_EVENTS.containsKey(type);
	}

	/**
	 * What a block event means, or null. Chests, ender chests and shulker boxes send event 1 with the number of
	 * players looking inside whenever that changes; above 0 means the lid just opened (or another viewer joined).
	 * Bells and pistons also use block events and are ignored: redstone runs whenever a chunk is loaded, so it says
	 * nothing about a person being there.
	 */
	public static String blockEventKind(String blockId, int b0, int b1) {
		if (blockId == null || b0 != 1 || b1 <= 0) return null;
		String id = blockId.startsWith("minecraft:") ? blockId.substring(10) : blockId;
		if (id.equals("chest") || id.equals("trapped_chest") || id.endsWith("copper_chest") || id.equals("ender_chest") || id.endsWith("shulker_box")) {
			return "Opened " + id.replace('_', ' ');
		}
		return null;
	}

	/** True for a barrel whose open flag was just set (barrels show opening through their block state, not an event). */
	public static boolean isBarrelOpening(String blockId, boolean open) {
		return open && blockId != null && (blockId.equals("minecraft:barrel") || blockId.equals("barrel"));
	}

	// ---------------------------------------------------------------- who is breaking what

	/** How long a crack on a block is remembered, to name who broke it when the block disappears. */
	public static final long BREAK_MEMORY_MS = 15_000L;
	private static final int MAX_BREAKS = 512;

	private record Break(String who, long time) {}

	private final LinkedHashMap<Long, Break> breaking = new LinkedHashMap<>(64, 0.75f, false);

	/** Another player (named) is cracking the block at this packed position. */
	public void noteBreaking(long pos, String who, long now) {
		if (who == null) return;
		breaking.remove(pos); // re-insert so the newest is last
		breaking.put(pos, new Break(who, now));
		while (breaking.size() > MAX_BREAKS) {
			Iterator<Long> it = breaking.keySet().iterator();
			it.next();
			it.remove();
		}
	}

	/** Who was breaking the block at this position within the last {@link #BREAK_MEMORY_MS}, or null. */
	public String breakerAt(long pos, long now) {
		Break b = breaking.get(pos);
		return b != null && now - b.time() <= BREAK_MEMORY_MS ? b.who() : null;
	}

	// ---------------------------------------------------------------- short-lived signals

	/** One activity signal: where, what kind, how many points, when last seen. */
	public record Entry(int x, int y, int z, String type, double weight, long time) {}

	/** The same kind of activity within one 4-block cube is one signal, refreshed, not repeated. */
	private record Cell(int cx, int cy, int cz, String type) {}

	private final Map<Cell, Entry> signals = new LinkedHashMap<>();
	private int version = 0;
	private static final int MAX_SIGNALS = 300;

	/** Records activity of this kind here now. Returns true if it is new (not a refresh of one already counted). */
	public boolean add(int x, int y, int z, String type, double weight, long now) {
		if (type == null || weight <= 0) return false;
		Cell k = new Cell(x >> 2, y >> 2, z >> 2, type);
		Entry old = signals.remove(k); // re-insert so a refreshed signal is the newest, and the oldest go first when full
		signals.put(k, new Entry(x, y, z, type, weight, now));
		if (old == null) {
			version++;
			while (signals.size() > MAX_SIGNALS) {
				Iterator<Cell> it = signals.keySet().iterator();
				it.next();
				it.remove();
			}
			return true;
		}
		return false;
	}

	/** Forgets activity older than {@code ttlMs} and crack memory past its time. Returns true if any signal went. */
	public boolean expire(long now, long ttlMs) {
		boolean changed = signals.values().removeIf(e -> now - e.time() > ttlMs);
		breaking.values().removeIf(b -> now - b.time() > BREAK_MEMORY_MS);
		if (changed) version++;
		return changed;
	}

	public List<Entry> signals() {
		return new ArrayList<>(signals.values());
	}

	public int size() {
		return signals.size();
	}

	/** Bumped whenever the set of signals changes (not on a refresh), so areas are only recomputed when needed. */
	public int version() {
		return version;
	}

	public void clear() {
		signals.clear();
		breaking.clear();
		version++;
	}
}
