package dev.tracescout;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

import java.lang.reflect.Type;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Spots you do not want to hear about (your own base, a friend's base). Detection results inside a muted spot are hidden,
 * and areas you spend a long time next to are muted automatically. Saved per server.
 */
public final class Mutes {
	public static final Mutes INSTANCE = new Mutes();

	public static final class Spot {
		public String dim = "minecraft:overworld";
		public int x, y, z;
		public int radius = 40;
		public String label = "";
		public boolean auto;
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Type LIST_TYPE = new TypeToken<List<Spot>>() {}.getType();

	/** Changes whenever the list changes, so cached results can be rebuilt. */
	public static int version = 0;

	private final List<Spot> spots = new ArrayList<>();
	private String loadedKey = null;
	private boolean dirty = false;

	private Mutes() {}

	public List<Spot> all() {
		return spots;
	}

	public void markDirty() {
		dirty = true;
		version++;
	}

	public void onJoin() {
		save();
		spots.clear();
		version++;
		loadedKey = null;
		resetDwell();
	}

	private static Path fileFor(String key) {
		return FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("mutes-" + key + ".json");
	}

	public void ensureLoaded(Minecraft mc) {
		String key = AreaMemory.serverKey(mc);
		if (key.equals(loadedKey)) return;
		save();
		spots.clear();
		loadedKey = key;
		try {
			String text = Saver.read(fileFor(key)); // includes a save still waiting to be written
			if (text != null) {
				List<Spot> read = GSON.fromJson(text, LIST_TYPE);
				if (read != null) {
					for (Spot s : read) { // a hand-edited or damaged file may have gaps; repair them rather than crash later
						if (s == null) continue;
						if (s.dim == null) s.dim = "minecraft:overworld";
						if (s.label == null) s.label = "";
						s.radius = Math.max(1, s.radius);
						spots.add(s);
					}
				}
			}
		} catch (Exception e) {
			Path copy = SafeFiles.backupBroken(fileFor(key));
			TraceScoutClient.LOGGER.warn("Could not read muted spots" + (copy != null ? "; kept a copy as " + copy.getFileName() : ""), e);
		}
		dirty = false;
		version++;
	}

	public void save() {
		if (!dirty || loadedKey == null) return;
		try {
			Saver.write(fileFor(loadedKey), GSON.toJson(spots, LIST_TYPE), "muted spots"); // written in the background
			dirty = false;
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not save muted spots", e);
		}
	}

	public boolean contains(String dim, double x, double y, double z) {
		for (Spot s : spots) {
			if (!s.dim.equals(dim)) continue;
			double dx = s.x - x, dz = s.z - z;
			if (dx * dx + dz * dz <= (double) s.radius * s.radius && Math.abs(s.y - y) <= Math.max(48, s.radius)) return true;
		}
		return false;
	}

	public boolean add(String dim, int x, int y, int z, int radius, String label, boolean auto) {
		for (Spot s : spots) {
			if (s.dim.equals(dim) && Math.abs(s.x - x) < 8 && Math.abs(s.z - z) < 8 && Math.abs(s.y - y) < 24) return false; // already muted here
		}
		Spot s = new Spot();
		s.dim = dim;
		s.x = x;
		s.y = y;
		s.z = z;
		s.radius = radius;
		s.label = label;
		s.auto = auto;
		spots.add(s);
		markDirty();
		save();
		return true;
	}

	public void remove(Spot s) {
		spots.remove(s);
		markDirty();
		save();
	}

	/** Drops every muted spot and persists it. */
	public void clear() {
		spots.clear();
		markDirty();
		save();
	}

	/** How long you may step out of range before the auto-mute timer starts over, in seconds. */
	private static final int DWELL_GRACE = 15;
	private boolean dwelling = false;
	private String dwellDim = "";
	private double dwellX, dwellY, dwellZ;
	private int dwellSeconds = 0, awaySeconds = 0;

	private void resetDwell() {
		dwelling = false;
		dwellSeconds = 0;
		awaySeconds = 0;
	}

	/**
	 * Called once a second. Counts how long you stay next to one detected area without leaving; after the configured
	 * time the area is muted, because an area you hang around in for minutes is almost certainly yours. The time must be
	 * one continuous stay: walking away for more than a few seconds starts it over, so visiting someone else's base a few
	 * times never adds up to a mute.
	 */
	public void tickDwell(String dim, double px, double py, double pz, List<Tracker.Cluster> clusters, Config cfg) {
		if (!cfg.autoMute || cfg.investigationMode) {
			resetDwell();
			return;
		}
		Tracker.Cluster near = null;
		double bd = 48.0 * 48.0;
		for (Tracker.Cluster c : clusters) {
			if (Math.abs(c.y - py) > 48) continue; // the same stay means the same height, not flying over it
			double dx = c.x - px, dz = c.z - pz;
			double d = dx * dx + dz * dz;
			if (d < bd) {
				bd = d;
				near = c;
			}
		}
		// the same stay continues while the nearest area is still the one we started next to (its centre may drift a bit)
		boolean same = near != null && dwelling && dim.equals(dwellDim)
			&& Math.abs(near.y - dwellY) <= 48.0
			&& (near.x - dwellX) * (near.x - dwellX) + (near.z - dwellZ) * (near.z - dwellZ) <= 24.0 * 24.0;
		if (near == null || (dwelling && !same)) {
			if (dwelling && ++awaySeconds <= DWELL_GRACE && near == null) return; // a short step away is fine
			resetDwell();
			if (near == null) return;
		}
		if (!dwelling) {
			dwelling = true;
			dwellDim = dim;
			dwellX = near.x;
			dwellY = near.y;
			dwellZ = near.z;
			dwellSeconds = 0;
		}
		awaySeconds = 0;
		dwellSeconds++;
		if (dwellSeconds >= Math.max(30, cfg.autoMuteSeconds)) {
			resetDwell();
			if (add(dim, (int) Math.round(near.x), (int) Math.round(near.y), (int) Math.round(near.z), cfg.muteRadius, near.label, true)) {
				Message.say("Muted the area you have been staying at (" + near.label + "). Undo it in the Library > Muted spots.");
			}
		}
		save();
	}
}
