package dev.tracescout.jm;

import dev.tracescout.JourneyMapBridge;
import dev.tracescout.TraceScoutClient;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;
import journeymap.api.v2.common.waypoint.Waypoint;
import journeymap.api.v2.common.waypoint.WaypointFactory;
import journeymap.api.v2.common.waypoint.WaypointGroup;
import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * JourneyMap plugin (API 2.0.0). JourneyMap finds it through the "journeymap" entrypoint in fabric.mod.json and calls
 * {@link #initialize}. Everything JourneyMap-specific lives in this one class, which only JourneyMap loads, so the
 * rest of Trace Scout runs the same with or without JourneyMap installed.
 *
 * <p>Waypoints go into a "Trace Scout" group. One waypoint per chunk and dimension: a second one for the same spot
 * replaces the first instead of piling up. Automatic waypoints (new areas, world events) are not saved by JourneyMap
 * and go away when you leave the dimension or the game; ones you send yourself are saved.
 */
@JourneyMapPlugin(apiVersion = "2.0.0")
public class TraceScoutJourneyMapPlugin implements IClientPlugin {
	private static final String MOD_ID = "tracescout";

	private IClientAPI api;
	private WaypointGroup group;
	private final Map<String, Waypoint> bySpot = new HashMap<>();

	@Override
	public String getModId() {
		return MOD_ID;
	}

	@Override
	public void initialize(IClientAPI jmClientApi) {
		this.api = jmClientApi;
		JourneyMapBridge.setSink(new JourneyMapBridge.Sink() {
			@Override
			public boolean add(BlockPos pos, String dimension, String name, int rgb, boolean keep) {
				return addWaypoint(pos, dimension, name, rgb, keep);
			}

			@Override
			public void clear() {
				clearAll();
			}

			@Override
			public void reset() {
				bySpot.clear();
				group = null;
			}
		});
		TraceScoutClient.LOGGER.info("JourneyMap plugin ready: Trace Scout adds waypoints directly");
	}

	private WaypointGroup group() {
		if (group == null) {
			try {
				group = api.getWaypointGroupByName(MOD_ID, "Trace Scout");
				if (group == null) {
					group = WaypointFactory.createWaypointGroup(MOD_ID, "Trace Scout");
					api.addWaypointGroup(group);
				}
			} catch (Throwable t) {
				group = null; // waypoints still work, they just land in JourneyMap's default group
			}
		}
		return group;
	}

	private boolean addWaypoint(BlockPos pos, String dimension, String name, int rgb, boolean keep) {
		if (api == null) return false;
		try {
			String spot = dimension + ":" + (pos.getX() >> 4) + ":" + (pos.getZ() >> 4);
			Waypoint old = bySpot.get(spot);
			if (old != null) {
				// replace it rather than change it in place, so JourneyMap redraws and (if kept) saves it
				api.removeWaypoint(MOD_ID, old);
				bySpot.remove(spot);
				keep |= old.isPersistent();
			}
			Waypoint w = WaypointFactory.createWaypoint(MOD_ID, pos, name, dimension, keep);
			w.setColor(rgb);
			WaypointGroup g = group();
			if (g != null) g.addWaypoint(w);
			api.addWaypoint(MOD_ID, w);
			bySpot.put(spot, w);
			return true;
		} catch (Throwable t) {
			TraceScoutClient.LOGGER.warn("Could not add a JourneyMap waypoint", t);
			return false;
		}
	}

	private void clearAll() {
		if (api == null) return;
		try {
			api.removeAllWaypoints(MOD_ID);
		} catch (Throwable t) {
			TraceScoutClient.LOGGER.warn("Could not remove the JourneyMap waypoints", t);
		}
		bySpot.clear();
	}
}
