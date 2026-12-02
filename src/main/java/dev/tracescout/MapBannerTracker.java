package dev.tracescout;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The banners players marked on maps, worked out to world positions. The banner list is
 * per-dimension, so it lives here and is forgotten with the dimension state.
 */
final class MapBannerTracker {
	private final Tracker t;
	private final Map<String, Tracker.MapBanner> banners = new LinkedHashMap<>();

	MapBannerTracker(Tracker t) {
		this.t = t;
	}

	List<Tracker.MapBanner> banners() {
		return new ArrayList<>(banners.values());
	}

	/** Forgets every banner of the last dimension (called from {@link Tracker#reset()}). */
	void reset() {
		banners.clear();
	}

	/**
	 * Reads the maps in nearby item frames and in your hands, works out where each map is (see MapMath) and turns the
	 * banners players marked on them into remembered areas. A map is only used when one of its markers is at a spot
	 * the game knows exactly: the frame it hangs in, or you holding it. Otherwise it is skipped, never guessed.
	 */
	void scan(ClientLevel level, LocalPlayer player, List<Entity> frames, Config cfg) {
		// per map (the same object for every copy): its markers, and the known positions that may anchor it
		Map<Object, MapReader.View> views = new java.util.IdentityHashMap<>();
		Map<Object, List<MapMath.Ref>> refs = new java.util.IdentityHashMap<>();
		Map<Object, Integer> refY = new java.util.IdentityHashMap<>();
		for (Entity f : frames) {
			MapReader.View v = MapReader.read(MapReader.frameItem(f), level);
			if (v == null) continue;
			views.put(v.identity(), v);
			BlockPos bp = f.blockPosition();
			refs.computeIfAbsent(v.identity(), k -> new ArrayList<>()).add(new MapMath.Ref(bp.getX(), bp.getZ()));
			refY.putIfAbsent(v.identity(), bp.getY());
		}
		for (Object stack : new Object[] {player.getMainHandItem(), player.getOffhandItem()}) {
			MapReader.View v = MapReader.read(stack, level);
			if (v == null) continue;
			views.put(v.identity(), v);
			refs.computeIfAbsent(v.identity(), k -> new ArrayList<>()).add(new MapMath.Ref(player.getX(), player.getZ()));
			refY.putIfAbsent(v.identity(), player.getBlockY());
		}
		int unanchored = 0;
		long now = System.currentTimeMillis();
		for (Map.Entry<Object, MapReader.View> me : views.entrySet()) {
			MapReader.View v = me.getValue();
			List<MapReader.Deco> list = new ArrayList<>();
			List<MapMath.Mark> anchors = new ArrayList<>();
			for (MapReader.Deco d : v.decos()) {
				if (MapMath.isBannerType(d.type())) list.add(d);
				else if (MapMath.isFrameType(d.type()) || MapMath.isPlayerType(d.type())) anchors.add(new MapMath.Mark(d.bx(), d.bz()));
			}
			if (list.isEmpty()) continue;
			MapMath.Centre c = MapMath.solve(refs.getOrDefault(me.getKey(), List.of()), anchors, v.scale());
			if (c == null) {
				unanchored++;
				continue;
			}
			int err = (int) Math.ceil(MapMath.maxError(v.scale()));
			int y = refY.getOrDefault(me.getKey(), player.getBlockY());
			for (MapReader.Deco d : list) {
				int x = (int) Math.floor(MapMath.decode(d.bx(), c.x(), v.scale()));
				int z = (int) Math.floor(MapMath.decode(d.bz(), c.z(), v.scale()));
				record(x, y, z, d.name(), err, now, cfg);
			}
		}
		t.mapsUnanchored = unanchored;
	}

	private void record(int x, int y, int z, String name, int err, long now, Config cfg) {
		if (Mutes.INSTANCE.contains(t.dimension(), x, y, z)) return; // your own base's map room, once muted
		String key = t.dimension() + "|" + Math.floorDiv(x, 8) + "|" + Math.floorDiv(z, 8) + "|" + (name == null ? "" : name);
		boolean fresh = !banners.containsKey(key);
		banners.remove(key);
		banners.put(key, new Tracker.MapBanner(t.dimension(), x, y, z, name, err, now));
		while (banners.size() > 200) banners.remove(banners.keySet().iterator().next());
		if (!fresh) return;
		String label = "Map banner" + (name != null ? " \"" + name + "\"" : "") + " (\u00b1" + err + ", height unknown)";
		AreaMemory.INSTANCE.addEvent(t.dimension(), x, y, z, label);
		if (cfg.logPlacements) {
			LogFiles.append("events-" + t.logKey() + ".log", java.time.Instant.ofEpochMilli(now) + "," + label + "," + t.dimension() + "," + x + ",?," + z);
		}
		if (cfg.pingEnabled) Ping.notifyArea(label + " at " + x + ", " + z);
		if (cfg.journeyMapLinks && JourneyMapBridge.installed()) {
			JourneyMapBridge.send(new BlockPos(x, y, z), t.dimension(), name != null ? "Map banner " + name : "Map banner", JourneyMapBridge.ORANGE, false);
		}
	}
}
