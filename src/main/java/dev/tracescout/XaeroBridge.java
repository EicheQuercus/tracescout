package dev.tracescout;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional Xaero's Minimap integration, done with reflection so the mod has no compile-time dependency.
 *
 * NOTE: Xaero's internals change between versions. The reflection path below follows the structure used by
 * recent releases (session -> waypoints manager -> current world -> current set -> list). If it fails, the
 * mod logs one warning and disables the integration for the session; nothing else is affected.
 */
public final class XaeroBridge {
	/** One saved waypoint: the dimension it was saved in and the position. */
	public record Saved(String dim, BlockPos pos) {}

	private static final List<Saved> saved = new ArrayList<>();
	private static long lastSave = 0;
	private static boolean broken = false;

	private XaeroBridge() {}

	public static boolean available() {
		FabricLoader l = FabricLoader.getInstance();
		return !broken && (l.isModLoaded("xaerominimap") || l.isModLoaded("xaerominimapfair"));
	}

	public static void resetSession() {
		saved.clear();
		broken = false;
		lastSave = 0;
	}

	static void tick(List<Tracker.Cluster> clusters, LocalPlayer player, String dim) {
		Config cfg = Config.INSTANCE;
		if (Perf.stealth) return;
		if (!cfg.xaeroEnabled || !available()) return;
		if (player == null) return;
		long now = System.currentTimeMillis();
		if (now - lastSave < cfg.xaeroCooldownSeconds * 1000L) return;

		Tracker.Cluster pick = null;
		for (Tracker.Cluster c : clusters) {
			if (c.confidence < cfg.confidenceThreshold) continue;
			boolean near = false;
			for (Saved s : saved) {
				if (!s.dim().equals(dim)) continue;
				double dx = s.pos().getX() - c.x, dz = s.pos().getZ() - c.z;
				if (dx * dx + dz * dz < (double) cfg.xaeroMinDistance * cfg.xaeroMinDistance) {
					near = true;
					break;
				}
			}
			if (near) continue;
			if (pick == null || c.confidence > pick.confidence) pick = c;
		}
		if (pick == null) return;

		BlockPos p = pick.pos();
		String name = "TS " + pick.label + " " + pick.confidence + "%";
		if (addWaypoint(p.getX(), p.getY(), p.getZ(), name, "T", 12)) {
			saved.add(new Saved(dim, p));
			lastSave = now;
		}
	}

	private static boolean addWaypoint(int x, int y, int z, String name, String initials, int color) {
		try {
			Class<?> sessionC = Class.forName("xaero.common.XaeroMinimapSession");
			Object session = sessionC.getMethod("getCurrentSession").invoke(null);
			if (session == null) return false;
			Object wm = session.getClass().getMethod("getWaypointsManager").invoke(session);
			if (wm == null) return false;
			Object world = wm.getClass().getMethod("getCurrentWorld").invoke(wm);
			if (world == null) return false;
			Object set = world.getClass().getMethod("getCurrentSet").invoke(world);
			if (set == null) return false;
			Method getList = set.getClass().getMethod("getList");
			@SuppressWarnings("unchecked")
			List<Object> list = (List<Object>) getList.invoke(set);
			if (list == null) return false;

			Class<?> wpC = Class.forName("xaero.common.minimap.waypoints.Waypoint");
			Constructor<?> ctor = wpC.getConstructor(int.class, int.class, int.class, String.class, String.class, int.class);
			Object wp = ctor.newInstance(x, y, z, name, initials, color);
			list.add(wp);

			try {
				// Persist to disk if the method exists in this version.
				Method save = wm.getClass().getMethod("saveWaypoints", world.getClass());
				save.invoke(wm, world);
			} catch (NoSuchMethodException ignored) {
				// Xaero saves periodically on its own.
			}
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			broken = true;
			TraceScoutClient.LOGGER.warn("Xaero's Minimap integration failed (API likely changed); disabled for this session", e);
			return false;
		}
	}
}
