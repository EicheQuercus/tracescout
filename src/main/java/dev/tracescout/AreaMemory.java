package dev.tracescout;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Remembers strong areas per server in config/tracescout/areas-<server>.json, with a "visited" mark. */
public final class AreaMemory {
	public static final AreaMemory INSTANCE = new AreaMemory();

	public static final class Area {
		public String dim = "minecraft:overworld";
		public int x, y, z;
		public String label = "";
		public int confidence;
		public double score;
		public long firstSeen, lastSeen;
		public boolean visited;
		public boolean starred;
		public String tag = "";
		/** When the score last grew noticeably (milliseconds), 0 if never. */
		public long grewAt;
		/** Snapshot of the signal blocks (signal key → count) around the centre, for "watch for changes"; null when not watched. */
		public Map<String, Integer> watch = null;
		/** When the snapshot above was taken (milliseconds). */
		public long watchAt = 0;
		/** A watch was asked for, but the area's chunks are not loaded, so the snapshot is still pending. */
		public boolean watchPending = false;
		/** Not saved: when this area was last compared against its snapshot (milliseconds). */
		transient long watchCheckedAt = 0;
	}

	public static final String[] TAGS = {"", "Base", "Farm", "Mine", "Trap", "Storage", "Other"};

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Type LIST_TYPE = new TypeToken<List<Area>>() {}.getType();
	private static final int MAX_AREAS = 500;

	private final List<Area> areas = new ArrayList<>();
	private String loadedKey = null;
	private boolean dirty = false;
	private long lastSave = 0;

	private AreaMemory() {}

	public List<Area> all() {
		return areas;
	}

	public void markDirty() {
		dirty = true;
	}

	/** Called when joining a server so the right file is loaded for the new connection. */
	public void onJoin() {
		save();
		areas.clear();
		dirty = false;
		loadedKey = null;
	}

	/**
	 * Server address, or for single player "local-" and the world's save folder, looked up by reflection so it does not
	 * depend on ServerData's shape. Keying single-player worlds by save folder keeps each world's chunk ages,
	 * remembered areas, mutes, learning, and typed seed separate.
	 */
	static String serverKey(Minecraft mc) {
		try {
			Object sd = mc.getClass().getMethod("getCurrentServer").invoke(mc);
			if (sd == null) return localKey(mc);
			Object ip;
			try {
				ip = sd.getClass().getField("ip").get(sd);
			} catch (ReflectiveOperationException e) {
				ip = sd.getClass().getMethod("ip").invoke(sd);
			}
			String s = String.valueOf(ip).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
			return s.isEmpty() ? "server" : s;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return "server";
		}
	}

	private static java.lang.ref.WeakReference<Object> localServer = new java.lang.ref.WeakReference<>(null);
	private static String localKeyCached = "local";

	/** "local-<save folder>" for the single-player world being played ("local" if it cannot be read). */
	private static String localKey(Minecraft mc) {
		Object server;
		try {
			Object m = mc;
			server = m.getClass().getMethod("getSingleplayerServer").invoke(m);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return "local";
		}
		if (server == null) return "local";
		if (localServer.get() == server) return localKeyCached;
		String name = null;
		try {
			for (Class<?> c = server.getClass(); c != null && name == null; c = c.getSuperclass()) {
				try {
					java.lang.reflect.Field f = c.getDeclaredField("storageSource");
					f.setAccessible(true);
					Object access = f.get(server);
					Object id = access == null ? null : access.getClass().getMethod("getLevelId").invoke(access);
					if (id != null) name = id.toString();
				} catch (NoSuchFieldException ignored) {
					// look in the parent class
				}
			}
		} catch (ReflectiveOperationException | RuntimeException ignored) {
			// fall back to the world's name
		}
		if (name == null) {
			try {
				Object data = server.getClass().getMethod("getWorldData").invoke(server);
				Object n = data == null ? null : data.getClass().getMethod("getLevelName").invoke(data);
				if (n != null) name = n.toString();
			} catch (ReflectiveOperationException | RuntimeException ignored) {
				// keep "local"
			}
		}
		localKeyCached = sanitizeLocalKey(name);
		localServer = new java.lang.ref.WeakReference<>(server);
		return localKeyCached;
	}

	/** Sanitizes a single-player world name into a filesystem-safe key, adding a short hash when characters are replaced so non-ASCII names do not collide. */
	static String sanitizeLocalKey(String name) {
		if (name == null || name.isEmpty()) return "local";
		String lower = name.toLowerCase(Locale.ROOT);
		String clean = lower.replaceAll("[^a-z0-9._-]", "_");
		if (clean.isEmpty()) return "local";
		if (!clean.equals(lower)) {
			String suffix = Integer.toHexString(name.hashCode());
			return "local-" + clean + "-" + suffix;
		}
		return "local-" + clean;
	}

	private static Path fileFor(String key) {
		return FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("areas-" + key + ".json");
	}

	private long lastKeyCheck = 0;

	public void ensureLoaded(Minecraft mc) {
		if (mc == null || mc.level == null) return;
		long t = System.currentTimeMillis();
		if (loadedKey != null && t - lastKeyCheck < 10_000L) return; // the server rarely changes; avoid looking it up every second
		lastKeyCheck = t;
		String key = serverKey(mc);
		if (key.equals(loadedKey)) return;
		save();
		areas.clear();
		loadedKey = key;
		try {
			String text = Saver.read(fileFor(key)); // includes a save still waiting to be written
			if (text != null) {
				List<Area> read = GSON.fromJson(text, LIST_TYPE);
				if (read != null) {
					for (Area a : read) { // a hand-edited or damaged file may have gaps; repair them rather than crash later
						if (a == null) continue;
						if (a.dim == null) a.dim = "minecraft:overworld";
						if (a.label == null) a.label = "";
						if (a.tag == null) a.tag = "";
						areas.add(a);
					}
				}
			}
		} catch (Exception e) {
			// keep the unreadable file so the next save does not wipe whatever could still be rescued from it
			Path copy = SafeFiles.backupBroken(fileFor(key));
			TraceScoutClient.LOGGER.warn("Could not read remembered areas" + (copy != null ? "; kept a copy as " + copy.getFileName() : ""), e);
		}
		dirty = false;
	}

	public void save() {
		if (!dirty || loadedKey == null) return;
		try {
			Saver.write(fileFor(loadedKey), GSON.toJson(areas, LIST_TYPE), "remembered areas"); // written in the background
			dirty = false;
			lastSave = System.currentTimeMillis();
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not save remembered areas", e);
		}
	}

	/** Records strong areas, merges nearby ones, and marks areas you have walked up to as visited. */
	public void update(Minecraft mc, List<Tracker.Cluster> clusters, LocalPlayer player, String dim) {
		Config cfg = Config.INSTANCE;
		if (!cfg.memoryEnabled) return;
		ensureLoaded(mc);
		long now = System.currentTimeMillis();
		double mergeR2 = (double) cfg.memoryMergeRadius * cfg.memoryMergeRadius;

		for (Tracker.Cluster c : clusters) {
			if (c.natural || c.confidence < cfg.memoryMinConfidence) continue;
			Area match = null;
			double best = mergeR2;
			for (Area a : areas) { // the nearest remembered area in range, not just the first one found
				if (!a.dim.equals(dim)) continue;
				double dx = a.x - c.x, dy = a.y - c.y, dz = a.z - c.z;
				double d = dx * dx + dy * dy + dz * dz;
				if (d <= best) {
					best = d;
					match = a;
				}
			}
			if (match == null) {
				if (areas.size() >= MAX_AREAS) continue;
				match = new Area();
				match.dim = dim;
				match.x = (int) Math.round(c.x);
				match.y = (int) Math.round(c.y);
				match.z = (int) Math.round(c.z);
				match.label = c.label;
				match.confidence = c.confidence;
				match.score = c.score;
				match.firstSeen = now;
				areas.add(match);
				dirty = true;
			} else if (shouldReplace(match, c.score, c.confidence)) {
				if (c.score > match.score * 1.15 && match.score > 0) match.grewAt = now;
				// keep a watched area's centre anchored so its ±24 block diff box never drifts
				if (match.watch == null && !match.watchPending) {
					match.x = (int) Math.round(c.x);
					match.y = (int) Math.round(c.y);
					match.z = (int) Math.round(c.z);
				}
				match.label = c.label;
				match.confidence = c.confidence;
				match.score = c.score;
				dirty = true;
			}
			match.lastSeen = now;
		}

		// Forget areas remembered by mistake: one remembered before the structure it is part of was recognised (a desert
		// village before its bell loaded, a mineshaft before its cobwebs) is now found inside that structure, with at
		// least 80% of the evidence it was remembered with, and judged natural. Starred or tagged areas are always kept,
		// and so is anything only partly loaded now, or with a real area still next to it.
		List<double[]> explained = Tracker.INSTANCE.explainedSpots();
		if (!explained.isEmpty()) {
			double forgetR2 = Math.max(16.0, (double) cfg.memoryMergeRadius * cfg.memoryMergeRadius);
			List<double[]> live = new ArrayList<>();
			for (Tracker.Cluster c : clusters) if (!c.natural) live.add(new double[] {c.x, c.y, c.z});
			boolean removed = areas.removeIf(a -> forgetExplained(a, dim, explained, live, forgetR2));
			if (removed) dirty = true;
		}

		double vr2 = (double) cfg.visitedRadius * cfg.visitedRadius;
		for (Area a : areas) {
			if (a.visited || !a.dim.equals(dim)) continue;
			double dx = a.x + 0.5 - player.getX(), dz = a.z + 0.5 - player.getZ();
			// at the same height too: flying over an underground base is not "walked up to" it
			if (dx * dx + dz * dz <= vr2 && Math.abs(a.y - player.getY()) <= 24.0) {
				a.visited = true;
				dirty = true;
			}
		}
		if (dirty && now - lastSave > 20_000) save();
	}

	/** True if this remembered area should be forgotten: see the comment in {@link #update}. */
	static boolean forgetExplained(Area a, String dim, List<double[]> explained, List<double[]> live, double r2) {
		if (a.starred || a.watch != null || a.watchPending || (a.tag != null && !a.tag.isEmpty()) || !a.dim.equals(dim)) return false;
		if (a.label != null && a.label.contains("(inside ")) return false; // a real base inside a structure
		for (double[] l : live) {
			double dx = a.x - l[0], dy = a.y - l[1], dz = a.z - l[2];
			if (dx * dx + dy * dy + dz * dz <= r2) return false; // a real area is still here
		}
		for (double[] e : explained) {
			double dx = a.x - e[0], dy = a.y - e[1], dz = a.z - e[2];
			if (dx * dx + dy * dy + dz * dz <= r2 && e[3] >= 0.8 * a.confidence) return true;
		}
		return false;
	}

	/** The remembered area nearest to (x, y, z) in a dimension within {@code r} blocks, or null. */
	public Area nearestTo(String dim, double x, double y, double z, double r) {
		return near(dim, x, y, z, r);
	}

	private Area near(String dim, double x, double y, double z, double r) {
		Area best = null;
		double bd = r * r;
		for (Area a : areas) {
			if (!a.dim.equals(dim)) continue;
			double d = (a.x - x) * (a.x - x) + (a.y - y) * (a.y - y) + (a.z - z) * (a.z - z);
			if (d <= bd) {
				bd = d;
				best = a;
			}
		}
		return best;
	}

	/**
	 * Forgets remembered areas that turned out to be part of a natural structure: a natural area is seen right there
	 * now (so the structure is loaded and judged), no player-made area is near, the area was never saved as a base
	 * inside a structure, and you never starred or tagged it (world events are tagged).
	 */
	public void forgetNatural(String dim, StructureZones zones, List<Tracker.Cluster> live, List<Tracker.Cluster> natural) {
		if (loadedKey == null) ensureLoaded(Minecraft.getInstance());
		if (areas.isEmpty() || natural.isEmpty()) return;
		int before = areas.size();
		areas.removeIf(a -> {
			if (!a.dim.equals(dim) || a.starred || a.watch != null || a.watchPending || (a.tag != null && !a.tag.isEmpty())) return false;
			if (a.label != null && a.label.contains("(inside ")) return false;
			if (zones.at(a.x, a.y, a.z) == null) return false;
			boolean seenNatural = false;
			for (Tracker.Cluster c : natural) {
				double dx = c.x - a.x, dz = c.z - a.z;
				// at about the same height too: a mineshaft far below a surface base is not "right there"
				if (dx * dx + dz * dz <= 48.0 * 48.0 && Math.abs(c.y - a.y) <= 2 * StructureZones.Y_MARGIN) {
					seenNatural = true;
					break;
				}
			}
			if (!seenNatural) return false;
			for (Tracker.Cluster c : live) {
				double dx = c.x - a.x, dz = c.z - a.z;
				if (dx * dx + dz * dz <= 48.0 * 48.0) return false;
			}
			return true;
		});
		if (areas.size() != before) {
			dirty = true;
			TraceScoutClient.LOGGER.info("Trace Scout: forgot " + (before - areas.size()) + " remembered areas that are part of natural structures");
		}
	}

	/** A detected area you marked as a real base: remembered (even below "remember at"), starred, tagged Base, visited. */
	public void markReal(String dim, Tracker.Cluster c) {
		if (loadedKey == null) ensureLoaded(Minecraft.getInstance());
		Area a = near(dim, c.x, c.y, c.z, Config.INSTANCE.memoryMergeRadius);
		long now = System.currentTimeMillis();
		if (a == null) {
			if (areas.size() >= MAX_AREAS) return;
			a = new Area();
			a.dim = dim;
			a.x = (int) Math.round(c.x);
			a.y = (int) Math.round(c.y);
			a.z = (int) Math.round(c.z);
			a.firstSeen = now;
			areas.add(a);
		}
		a.label = c.label;
		a.confidence = Math.max(a.confidence, c.confidence);
		a.score = Math.max(a.score, c.score);
		a.lastSeen = now;
		a.starred = true;
		a.visited = true;
		a.tag = "Base";
		dirty = true;
		save();
	}

	/** Whether a live cluster should replace a remembered area's label, coordinates and score. */
	static boolean shouldReplace(Area match, double clusterScore, int clusterConfidence) {
		if ("Other".equals(match.tag) && clusterConfidence < match.confidence) return false;
		return clusterScore > match.score;
	}

	/** Remembers a world event (a wither spawning, an End portal opening) as an area, so you can come back to it. */
	public void addEvent(String dim, int x, int y, int z, String label) {
		if (loadedKey == null) ensureLoaded(Minecraft.getInstance());
		if (!Config.INSTANCE.memoryEnabled) return;
		Area a = near(dim, x, y, z, 32);
		long now = System.currentTimeMillis();
		if (a == null) {
			if (areas.size() >= MAX_AREAS) return;
			a = new Area();
			a.dim = dim;
			a.x = x;
			a.y = y;
			a.z = z;
			a.firstSeen = now;
			a.confidence = 90;
			a.score = Math.max(1.0, Config.INSTANCE.pointsFor100 * 0.9);
			a.label = label;
			a.tag = "Other";
			areas.add(a);
		}
		a.lastSeen = now;
		dirty = true;
	}

	/** One line per area: coordinates first, so it can be pasted into a waypoint tool or a chat with friends. */
	public String asText() {
		StringBuilder sb = new StringBuilder();
		for (Area a : areas) {
			sb.append(a.x).append(' ').append(a.y).append(' ').append(a.z).append(" | ")
				.append(a.dim.replace("minecraft:", "")).append(" | ").append(a.label).append(" | ")
				.append(a.confidence).append("% | ").append(a.visited ? "visited" : "not visited")
				.append(a.starred ? " | starred" : "").append(a.tag == null || a.tag.isEmpty() ? "" : " | " + a.tag)
				.append(a.watch != null || a.watchPending ? " | watching" : "").append('\n');
		}
		return sb.toString();
	}

	/** One cell for a spreadsheet: always quoted, and neutralised against formula injection (=, +, -, @). */
	static String csvCell(String s) {
		String v = s == null ? "" : s;
		if (!v.isEmpty()) {
			char c = v.charAt(0);
			if (c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r') v = "'" + v;
		}
		return '"' + v.replace("\"", "\"\"") + '"';
	}

	/** Writes the remembered areas to config/tracescout/exports as a.csv (spreadsheet) and a.txt. Returns the.csv path. */
	public Path export(Minecraft mc) {
		try {
			String key = loadedKey != null ? loadedKey : serverKey(mc);
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("exports");
			Files.createDirectories(dir);
			String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			Path csv = dir.resolve("areas-" + key + "-" + stamp + ".csv");
			StringBuilder sb = new StringBuilder("dimension,x,y,z,label,confidence,visited,starred,tag,first_seen,last_seen\n");
			for (Area a : areas) {
				sb.append(csvCell(a.dim)).append(',').append(a.x).append(',').append(a.y).append(',').append(a.z).append(',')
					.append(csvCell(a.label)).append(',')
					.append(a.confidence).append(',').append(a.visited).append(',').append(a.starred).append(',').append(csvCell(a.tag)).append(',')
					.append(java.time.Instant.ofEpochMilli(a.firstSeen)).append(',')
					.append(java.time.Instant.ofEpochMilli(a.lastSeen)).append('\n');
			}
			SafeFiles.write(csv, sb.toString());
			SafeFiles.write(dir.resolve("areas-" + key + "-" + stamp + ".txt"), asText());
			return csv;
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not export remembered areas", e);
			return null;
		}
	}

	public Area nearestUnvisited(LocalPlayer p, String dim) {
		Area best = null;
		double bd = Double.MAX_VALUE;
		for (Area a : areas) {
			if (a.visited || !a.dim.equals(dim)) continue;
			double dx = a.x + 0.5 - p.getX(), dy = a.y + 0.5 - p.getY(), dz = a.z + 0.5 - p.getZ();
			double d = dx * dx + dy * dy + dz * dz;
			if (d < bd) {
				bd = d;
				best = a;
			}
		}
		return best;
	}

	/** A visiting order through unvisited areas in this dimension, always walking to the nearest next one. */
	public List<Area> route(LocalPlayer p, String dim, boolean starredOnly) {
		List<Area> left = new ArrayList<>();
		for (Area a : areas) {
			if (a.visited || !a.dim.equals(dim) || (starredOnly && !a.starred)) continue;
			left.add(a);
		}
		List<Area> order = new ArrayList<>();
		double cx = p.getX(), cz = p.getZ();
		while (!left.isEmpty() && order.size() < 25) {
			Area best = null;
			double bd = Double.MAX_VALUE;
			for (Area a : left) {
				double d = (a.x - cx) * (a.x - cx) + (a.z - cz) * (a.z - cz);
				if (d < bd) {
					bd = d;
					best = a;
				}
			}
			order.add(best);
			left.remove(best);
			cx = best.x;
			cz = best.z;
		}
		return order;
	}

	/** Length in blocks of walking the given order, starting at the player. */
	public static double routeLength(LocalPlayer p, List<Area> order) {
		double total = 0, cx = p.getX(), cz = p.getZ();
		for (Area a : order) {
			total += Math.sqrt((a.x - cx) * (a.x - cx) + (a.z - cz) * (a.z - cz));
			cx = a.x;
			cz = a.z;
		}
		return total;
	}
}
