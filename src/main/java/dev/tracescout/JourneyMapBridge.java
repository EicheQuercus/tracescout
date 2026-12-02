package dev.tracescout;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;

/**
 * JourneyMap link. With JourneyMap installed, Trace Scout's plugin (src/journeymap) adds waypoints straight onto the map.
 * As a fallback (plugin not started, for example an API mismatch), JourneyMap also turns any location written in chat as
 * {@code [x:#, y:#, z:#, dim:#, name:text]} into a link: click it to make a waypoint, control-click to see the spot on
 * the full-screen map. Trace Scout writes such lines into your own chat window only; nothing is sent to the server
 * (typing a location into chat yourself would share it with everyone).
 */
public final class JourneyMapBridge {
	private JourneyMapBridge() {}

	public static boolean installed() {
		try {
			return FabricLoader.getInstance().isModLoaded("journeymap");
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** JourneyMap's dimension number, or null for dimensions it has no number for (then it uses the one you are in). */
	private static String dimNumber(String dim) {
		if (dim == null) return null;
		if (dim.equals("minecraft:overworld") || dim.equals("overworld")) return "0";
		if (dim.equals("minecraft:the_nether") || dim.equals("the_nether")) return "-1";
		if (dim.equals("minecraft:the_end") || dim.equals("the_end")) return "1";
		return null;
	}

	/** A name JourneyMap accepts: no quotes, commas, brackets or colons. */
	static String cleanName(String s) {
		String n = s == null ? "" : s.replaceAll("§.", "").replaceAll("[\"',:\\[\\]{}]", " ").replaceAll("\\s+", " ").trim();
		if (n.isEmpty()) n = "Trace Scout";
		return n.length() > 56 ? n.substring(0, 56).trim() : n;
	}

	/** The location text for JourneyMap. */
	public static String location(BlockPos pos, String dim, String name) {
		StringBuilder sb = new StringBuilder("[x:").append(pos.getX()).append(", y:").append(pos.getY()).append(", z:").append(pos.getZ());
		String d = dimNumber(dim);
		if (d != null) sb.append(", dim:").append(d);
		sb.append(", name:").append(cleanName(name == null ? null : "TS " + name)).append(']');
		return sb.toString();
	}

	/**
	 * Where waypoints go when Trace Scout's JourneyMap plugin is active. The plugin (src/journeymap) is the only code that
	 * touches JourneyMap's classes; it hands this in when JourneyMap starts it.
	 */
	public interface Sink {
		boolean add(BlockPos pos, String dimension, String name, int rgb, boolean keep);

		void clear();

		default void reset() {}
	}

	private static volatile Sink sink = null;

	public static void setSink(Sink s) {
		sink = s;
	}

	/** Forgets the plugin's per-server state (waypoint map, group) on a world/server switch. */
	public static void resetSession() {
		Sink s = sink;
		if (s != null) s.reset();
	}

	/** True when JourneyMap has started Trace Scout's plugin, so waypoints can be added directly. */
	public static boolean direct() {
		return sink != null;
	}

	public static final int RED = 0xFF5555, ORANGE = 0xFFAA00, CYAN = 0x55FFFF, YELLOW = 0xFFFF55;

	/**
	 * Sends a spot to JourneyMap: returns 1 if added straight onto the map, 2 if posted as a clickable chat location,
	 * or 0 if neither succeeded.
	 */
	public static int sendStatus(BlockPos pos, String dim, String name, int rgb, boolean keep) {
		if (Perf.stealth) return 0;
		Sink s = sink;
		if (s != null && s.add(pos, dim == null || dim.isEmpty() ? "minecraft:overworld" : dim, cleanName(name == null ? null : "TS " + name), rgb, keep)) return 1;
		return post(pos, dim, name) ? 2 : 0;
	}

	/**
	 * Sends a spot to JourneyMap: straight onto the map as a waypoint when the plugin is active ({@code keep}: saved by
	 * JourneyMap), otherwise as a clickable location in your chat window (only you see it). Returns true if it worked.
	 */
	public static boolean send(BlockPos pos, String dim, String name, int rgb, boolean keep) {
		return sendStatus(pos, dim, name, rgb, keep) != 0;
	}

	/** Removes every waypoint Trace Scout added (plugin only). */
	public static boolean clear() {
		Sink s = sink;
		if (s == null) return false;
		s.clear();
		return true;
	}

	/** Puts a clickable JourneyMap location into your chat window (only you see it). */
	public static boolean post(BlockPos pos, String dim, String name) {
		return Message.chat("[Trace Scout] " + cleanName(name) + " " + location(pos, dim, name));
	}
}
