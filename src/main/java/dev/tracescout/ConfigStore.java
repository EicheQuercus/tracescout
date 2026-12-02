package dev.tracescout;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reading, writing and migrating the settings files: the main settings, the per-server profiles, and the
 * versioned upgrades that bring an older file up to date. The fields themselves live on {@link Config}.
 */
final class ConfigStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** The main settings file. Resolved per call so this class can be loaded in tests without Fabric. */
	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("tracescout.json");
	}

	/** The main settings file. With per-server profiles on, INSTANCE is a different object while you are on a server. */
	private static Config GLOBAL = null;
	private static int REV = 1;

	static int bump() {
		return ++REV;
	}

	static Config global() {
		return GLOBAL;
	}

	static void setGlobal(Config c) {
		GLOBAL = c;
	}

	static void load() {
		loadFrom(path());
		Config.INSTANCE.save();
	}

	/** Loads the settings from a specific file (the main settings file in game, a temp file in tests). */
	static void loadFrom(Path path) {
		Config c = readFile(path, true);
		Config.INSTANCE = c != null ? c : new Config();
		fix(Config.INSTANCE);
		migrate(Config.INSTANCE);
		Config.INSTANCE.revision = bump();
		GLOBAL = Config.INSTANCE;
	}

	/**
	 * Brings a config (or a per-server profile) up to date with everything added after it was first written.
	 * Returns true if anything was applied.
	 */
	static boolean migrate(Config c) {
		boolean changed = false;
		if (c.configVersion < 2) {
			c.placementMinWeight = 0.0; // old default of 1.0 hid placements of low-point blocks
			c.configVersion = 2;
			changed = true;
		}
		if (c.configVersion < 4) {
			if (c.placementWatchSeconds < 3) c.placementWatchSeconds = 3; // fewer rescans of nearby chunks
			c.configVersion = 4;
			changed = true;
		}
		if (c.configVersion < 6) {
			c.configVersion = 6;
			changed = true;
		}
		if (c.configVersion < 7) {
			// plain blackstone covers whole basalt delta biomes, so it made bases there look like bastions
			for (Map.Entry<String, List<String>> e : Structures.retiredMarkers().entrySet()) {
				List<String> have = c.structureMarkers.get(e.getKey());
				if (have != null) {
					List<String> kept = new ArrayList<>(have);
					kept.removeAll(e.getValue());
					c.structureMarkers.put(e.getKey(), kept);
				}
			}
			// new default markers (spawners in nether structures)
			for (Map.Entry<String, List<String>> e : Structures.defaultMarkers().entrySet()) {
				List<String> have = c.structureMarkers.get(e.getKey());
				List<String> merged = have == null ? new ArrayList<>() : new ArrayList<>(have);
				for (String id : e.getValue()) if (!merged.contains(id)) merged.add(id);
				c.structureMarkers.put(e.getKey(), merged);
			}
			if (c.stripMineMinLength > 16) c.stripMineMinLength = 16;
			c.configVersion = 7;
			changed = true;
		}
		if (c.configVersion < 8) {
			// new structure groups (ruined portals) and their markers
			for (Map.Entry<String, List<String>> e : Structures.defaultMarkers().entrySet()) {
				c.structureMarkers.putIfAbsent(e.getKey(), new ArrayList<>(e.getValue()));
			}
			c.configVersion = 8;
			changed = true;
		}
		if (c.configVersion < 9) {
			// whole-structure detection: new structures (woodland mansion, ruins) and more markers for mineshafts and trial chambers
			for (Map.Entry<String, List<String>> e : Structures.defaultMarkers().entrySet()) {
				List<String> have = c.structureMarkers.get(e.getKey());
				List<String> merged = have == null ? new ArrayList<>() : new ArrayList<>(have);
				for (String id : e.getValue()) if (!merged.contains(id)) merged.add(id);
				c.structureMarkers.put(e.getKey(), merged);
			}
			c.configVersion = 9;
			changed = true;
		}
		if (c.configVersion < 10) {
			// ancient cities: more of their building blocks, skulls, and the ice room
			List<String> defaults = Structures.defaultMarkers().get("ancient city");
			if (defaults != null) {
				List<String> have = c.structureMarkers.get("ancient city");
				List<String> merged = have == null ? new ArrayList<>() : new ArrayList<>(have);
				for (String id : defaults) if (!merged.contains(id)) merged.add(id);
				c.structureMarkers.put("ancient city", merged);
			}
			c.configVersion = 10;
			changed = true;
		}
		if (c.configVersion < 11) {
			// logs and plain terracotta made forests and badlands look like structures
			for (Map.Entry<String, List<String>> e : Structures.retiredMarkers().entrySet()) {
				List<String> have = c.structureMarkers.get(e.getKey());
				if (have != null) {
					List<String> kept = new ArrayList<>(have);
					kept.removeAll(e.getValue());
					c.structureMarkers.put(e.getKey(), kept);
				}
			}
			c.configVersion = 11;
			changed = true;
		}
		if (c.configVersion < 12) {
			// 26.3's abandoned camps
			List<String> camp = Structures.defaultMarkers().get("abandoned camp");
			if (camp != null) c.structureMarkers.putIfAbsent("abandoned camp", new ArrayList<>(camp));
			c.configVersion = 12;
			changed = true;
		}
		if (c.configVersion < 13) {
			// spawners only mark dungeons: as a mineshaft, fortress or bastion marker every dungeon was two structures
			for (Map.Entry<String, List<String>> e : Structures.retiredMarkers().entrySet()) {
				List<String> have = c.structureMarkers.get(e.getKey());
				if (have != null && have.contains("minecraft:spawner") && e.getValue().contains("minecraft:spawner")) {
					List<String> kept = new ArrayList<>(have);
					kept.remove("minecraft:spawner");
					c.structureMarkers.put(e.getKey(), kept);
				}
			}
			// and cobwebs no longer mark camps (mineshafts are full of them)
			List<String> camp = c.structureMarkers.get("abandoned camp");
			if (camp != null && camp.contains("minecraft:cobweb")) {
				List<String> kept = new ArrayList<>(camp);
				kept.remove("minecraft:cobweb");
				c.structureMarkers.put("abandoned camp", kept);
			}
			c.configVersion = 13;
			changed = true;
		}
		if (c.configVersion < 14) {
			if (c.sightingMinDistance == 32) c.sightingMinDistance = 0; // old default of 32 hid nearby players from the HUD
			c.configVersion = 14;
			changed = true;
		}
		if (c.configVersion < 15) {
			c.fastSectionReads = true; // the old default (off) predates the reflection-free read path
			c.configVersion = 15;
			changed = true;
		}
		if (c.configVersion < 16) {
			c.offThreadDeepScan = true; // the deep scan moved off the render thread; the old configs predate the toggle
			c.configVersion = 16;
			changed = true;
		}
		return changed;
	}

	private static Config readFile(Path path, boolean backupOnFailure) {
		try {
			String text = Saver.read(path); // includes a save still waiting to be written
			if (text == null) return null;
			return GSON.fromJson(text, Config.class);
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not read " + path.getFileName() + ", using defaults", e);
			if (backupOnFailure) {
				Path copy = SafeFiles.backupBroken(path);
				if (copy != null) TraceScoutClient.LOGGER.warn("A copy of the unreadable file was saved as " + copy.getFileName());
			}
			return null;
		}
	}

	/** Lower-cases, trims and de-duplicates a list of player names (friends and watch list are matched in lower case). */
	private static List<String> cleanNames(List<String> in) {
		List<String> out = new ArrayList<>();
		if (in == null) return out;
		for (String n : in) {
			if (n == null) continue;
			String s = n.trim().toLowerCase(java.util.Locale.ROOT);
			if (!s.isEmpty() && !out.contains(s)) out.add(s);
		}
		return out;
	}

	/** Fills in anything missing and pulls every value back into a sane range. */
	static void fix(Config c) {
		if (c.weights == null) c.weights = Config.defaultWeights();
		if (c.ignoredDrops == null) c.ignoredDrops = new ArrayList<>(Drops.defaults());
		for (Map.Entry<String, Double> e : Config.defaultWeights().entrySet()) c.weights.putIfAbsent(e.getKey(), e.getValue());
		c.weights.replaceAll((k, v) -> v == null || v.isNaN() || v.isInfinite() ? 0.0 : Math.max(0.0, Math.min(100.0, v)));
		if (c.structureMarkers == null || c.structureMarkers.isEmpty()) c.structureMarkers = Structures.defaultMarkers();
		if (c.quietZones == null) c.quietZones = new ArrayList<>();
		if (c.worldSeeds == null) c.worldSeeds = new LinkedHashMap<>();
		c.quietZones.removeIf(z -> z == null);
		for (Config.QuietZone z : c.quietZones) { // the HUD reads these every frame, so gaps from a hand-edited file are filled in
			if (z.dimension == null) z.dimension = "minecraft:overworld";
			if (z.name == null) z.name = "zone";
			z.radius = Math.max(1, z.radius);
		}
		if (c.arrowDefault == null) c.arrowDefault = new Config.Arrow();
		if (c.arrowDefault.mode == null) c.arrowDefault.mode = Config.ArrowMode.NEAREST_SIGNAL;
		if (c.signKeywords == null) c.signKeywords = new ArrayList<>();
		c.friends = cleanNames(c.friends);
		c.watchList = cleanNames(c.watchList);
		c.watchList.removeAll(c.friends);
		c.radiusChunks = clamp(c.radiusChunks, 1, 64);
		c.rescanSeconds = clamp(c.rescanSeconds, 2, 900);
		c.rescanMinutes = clamp(c.rescanMinutes, 0, 120);
		c.deepScanSeconds = clamp(c.deepScanSeconds, 20, 3600);
		c.scanBudgetMs = clamp(c.scanBudgetMs, 0.25, 20.0);
		c.confidenceThreshold = clamp(c.confidenceThreshold, 0, 100);
		c.pointsFor100 = clamp(c.pointsFor100, 1.0, 10000.0);
		c.typeCap = clamp(c.typeCap, 0.1, 1000.0);
		c.clusterRadius = clamp(c.clusterRadius, 6.0, 128.0);
		c.suppressionStrength = clamp(c.suppressionStrength, 0.0, 1.0);
		c.areaMergeRadius = clamp(c.areaMergeRadius, 0, 128);
		c.suppressionMinMarkers = clamp(c.suppressionMinMarkers, 1, 64);
		c.pingConfidence = clamp(c.pingConfidence, 0, 100);
		c.memoryMinConfidence = clamp(c.memoryMinConfidence, 0, 100);
		c.fpsFloor = clamp(c.fpsFloor, 10, 240);
		c.presenceRadius = clamp(c.presenceRadius, 8, 128);
		c.newZoneRadius = clamp(c.newZoneRadius, 4, 256);
		c.placementMinWeight = clamp(c.placementMinWeight, 0.0, 100.0);
		c.undergroundLightMaxY = clamp(c.undergroundLightMaxY, -64, 320);
		c.builtMinY = clamp(c.builtMinY, -64, 320);
		if (c.stripOwMin > c.stripOwMax) { int t = c.stripOwMin; c.stripOwMin = c.stripOwMax; c.stripOwMax = t; }
		if (c.stripOwPrimeMin > c.stripOwPrimeMax) { int t = c.stripOwPrimeMin; c.stripOwPrimeMin = c.stripOwPrimeMax; c.stripOwPrimeMax = t; }
		if (c.stripNeMin > c.stripNeMax) { int t = c.stripNeMin; c.stripNeMin = c.stripNeMax; c.stripNeMax = t; }
		if (c.stripNePrimeMin > c.stripNePrimeMax) { int t = c.stripNePrimeMin; c.stripNePrimeMin = c.stripNePrimeMax; c.stripNePrimeMax = t; }
		if (c.stripEnMin > c.stripEnMax) { int t = c.stripEnMin; c.stripEnMin = c.stripEnMax; c.stripEnMax = t; }
		c.placementWatchChunks = clamp(c.placementWatchChunks, 0, 8);
		c.placementWatchSeconds = clamp(c.placementWatchSeconds, 1, 120);
		c.placementReportRadius = clamp(c.placementReportRadius, 8, 512);
		c.litCaveLight = clamp(c.litCaveLight, 1, 15);
		if (!c.structureFilterV2) { // the filter now works per signal type: move old values over and add the new markers
			if (Math.abs(c.suppressionStrength - 0.35) < 0.0001) c.suppressionStrength = 0.1;
			if (c.suppressionMinMarkers == 8) c.suppressionMinMarkers = 4;
			if (c.structureMarkers != null) {
				for (Map.Entry<String, List<String>> e : Structures.defaultMarkers().entrySet()) {
					List<String> have = c.structureMarkers.get(e.getKey());
					if (have == null) {
						c.structureMarkers.put(e.getKey(), new ArrayList<>(e.getValue()));
					} else {
						List<String> merged = new ArrayList<>(have);
						for (String id : e.getValue()) if (!merged.contains(id)) merged.add(id);
						c.structureMarkers.put(e.getKey(), merged);
					}
				}
			}
			c.structureFilterV2 = true;
		}
		if (c.hudInfo == null) c.hudInfo = new Config.HudBox(true, 56);
		if (c.hudCompass == null) c.hudCompass = new Config.HudBox(true, 44);
		if (c.hudPerf == null) c.hudPerf = new Config.HudBox(false, 56);
		if (c.hudMap == null) c.hudMap = new Config.HudBox(false, 50);
		if (!c.hudBoxesMigrated) { // carry the old single-box settings over once
			c.hudInfo.background = c.hudBackground;
			c.hudCompass.enabled = c.compassBar;
			c.hudBoxesMigrated = true;
		}
		fixBox(c.hudInfo);
		fixBox(c.hudCompass);
		fixBox(c.hudPerf);
		fixBox(c.hudMap);
		c.maxHudLines = clamp(c.maxHudLines, 1, 20);
		c.muteRadius = clamp(c.muteRadius, 8, 200);
		c.stripMineMinLength = clamp(c.stripMineMinLength, 4, 16);
		c.stairMinSteps = clamp(c.stairMinSteps, 4, 16);
		c.shaftMinHeight = clamp(c.shaftMinHeight, 5, 100);
		c.wideMinLength = clamp(c.wideMinLength, 6, 16);
		c.stripPrimeMult = clamp(c.stripPrimeMult, 1.0, 5.0);
		c.joinLeaveSeconds = clamp(c.joinLeaveSeconds, 10, 600);
		c.autoMuteSeconds = clamp(c.autoMuteSeconds, 30, 3600);
		c.spawnIgnoreRadius = clamp(c.spawnIgnoreRadius, 16, 512);
		// values that older versions never checked; out-of-range ones could stop features working
		c.signalTtlSeconds = clamp(c.signalTtlSeconds, 5, 3600);
		c.placementBaselineSeconds = clamp(c.placementBaselineSeconds, 2, 300);
		c.placementMaxDistance = clamp(c.placementMaxDistance, 2, 64);
		c.placementTtlSeconds = clamp(c.placementTtlSeconds, 10, 3600);
		c.maxPlacementLines = clamp(c.maxPlacementLines, 1, 8);
		c.maxSightingLines = clamp(c.maxSightingLines, 1, 8);
		c.sightingTtlSeconds = clamp(c.sightingTtlSeconds, 10, 7200);
		c.sightingMinDistance = clamp(c.sightingMinDistance, 0, 256);
		c.memoryMergeRadius = clamp(c.memoryMergeRadius, 4, 256);
		c.visitedRadius = clamp(c.visitedRadius, 2, 128);
		c.xaeroMinDistance = clamp(c.xaeroMinDistance, 8, 4096);
		c.xaeroCooldownSeconds = clamp(c.xaeroCooldownSeconds, 1, 3600);
		c.iceRunMin = clamp(c.iceRunMin, 6, 16);
		c.builtMinPerCell = clamp(c.builtMinPerCell, 4, 512);
		c.penMinAnimals = clamp(c.penMinAnimals, 3, 64);
		c.hallMinVillagers = clamp(c.hallMinVillagers, 2, 64);
		c.builtCap = clamp(c.builtCap, 0.1, 1000.0);
		c.litCap = clamp(c.litCap, 0.1, 1000.0);
		c.dimNetherMult = clamp(c.dimNetherMult, 0.0, 10.0);
		c.dimEndOuterMult = clamp(c.dimEndOuterMult, 0.0, 10.0);
		c.dimEndMainMult = clamp(c.dimEndMainMult, 0.0, 10.0);
		c.dimEndOuterDistance = clamp(c.dimEndOuterDistance, 0, 100000);
		c.dimEndMainRadius = clamp(c.dimEndMainRadius, 0, 100000);
		c.suppressionRadius = clamp(c.suppressionRadius, 8.0, 256.0);
		c.trailLinkDistance = clamp(c.trailLinkDistance, 4.0, 512.0);
		c.trailTtlSeconds = clamp(c.trailTtlSeconds, 10, 3600);
		c.trailMinPoints = clamp(c.trailMinPoints, 2, 64);
		c.trailMinSpacing = clamp(c.trailMinSpacing, 1.0, 128.0);
		c.trailMinLength = clamp(c.trailMinLength, 1.0, 4096.0);
		c.trailMinStraightness = clamp(c.trailMinStraightness, 0.0, 1.0);
		c.trailMaxGapSeconds = clamp(c.trailMaxGapSeconds, 1, 3600);
		c.trailShowSeconds = clamp(c.trailShowSeconds, 1, 3600);
		c.memoryMinConfidence = clamp(c.memoryMinConfidence, 0, 100);
		c.pingConfidence = clamp(c.pingConfidence, 0, 100);
		c.newChunkMult = clamp(c.newChunkMult, 0.0, 1.0);
		c.oldChunkBonus = clamp(c.oldChunkBonus, 1.0, 5.0);
		c.trailMinChunks = clamp(c.trailMinChunks, ChunkAges.TRAIL_FLOOR, 400); // older saved values (3 to 12) are below the floor
		c.linkBonus = clamp(c.linkBonus, 1.0, 3.0);
		c.obsidianMinY = clamp(c.obsidianMinY, -64, 320);
		c.worldEventSeconds = clamp(c.worldEventSeconds, 10, 3600);
		c.mapRadius = clamp(c.mapRadius, 4, 32);
		c.fullMapZoom = ChunkMapView.clampZoom(c.fullMapZoom);
		if (c.fullMapPpc != 0) c.fullMapPpc = ChunkMapView.clampPpc(c.fullMapPpc);
		c.mapCell = clamp(c.mapCell, 2, 6);
	}

	private static void fixBox(Config.HudBox b) {
		b.scale = clamp(b.scale, 0.5, 3.0);
		b.opacity = clamp(b.opacity, 0, 100);
		b.x = b.x < 0 || Double.isNaN(b.x) ? -1 : clamp(b.x, 0.0, 1.0);
		b.y = b.y < 0 || Double.isNaN(b.y) ? -1 : clamp(b.y, 0.0, 1.0);
	}

	private static int clamp(int v, int lo, int hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	private static double clamp(double v, double lo, double hi) {
		if (Double.isNaN(v)) return lo;
		return Math.max(lo, Math.min(hi, v));
	}

	// ---------------------------------------------------------------- per-server profiles

	private static Path profilePath(String key) {
		return FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("profile-" + key + ".json");
	}

	/** Called when joining a server: switches to that server's own settings when profiles are on. */
	static void enterServer(String serverKey) {
		if (serverKey == null || serverKey.isEmpty()) return;
		if (GLOBAL == null) GLOBAL = Config.INSTANCE;
		if (!GLOBAL.perServerProfiles) {
			Config.INSTANCE = GLOBAL;
			return;
		}
		Config c = readFile(profilePath(serverKey), true);
		if (c == null) c = GSON.fromJson(GSON.toJson(GLOBAL), Config.class); // first visit: start from the main settings
		if (c == null) c = new Config();
		fix(c);
		int oldVersion = c.configVersion;
		boolean migrated = migrate(c);
		// Friends and the watch list are global across servers. Only merge legacy pre-v16 profile lists once
		// so deleting a friend on one server is never resurrected by a stale profile file on another server.
		if (oldVersion < 16) {
			for (String n : c.friends) if (!GLOBAL.friends.contains(n)) GLOBAL.friends.add(n);
			for (String n : c.watchList) if (!GLOBAL.watchList.contains(n) && !GLOBAL.friends.contains(n)) GLOBAL.watchList.add(n);
			GLOBAL.watchList.removeAll(GLOBAL.friends);
		}
		c.friends = GLOBAL.friends;
		c.worldSeeds = GLOBAL.worldSeeds;
		c.watchList = GLOBAL.watchList;
		c.profileKey = serverKey;
		c.perServerProfiles = true;
		c.revision = bump();
		Config.INSTANCE = c;
		if (migrated) c.save();
	}

	/** Called when leaving a server: saves its profile and goes back to the main settings. */
	static void leaveServer() {
		if (GLOBAL == null) return;
		if (Config.INSTANCE != GLOBAL && Config.INSTANCE.profileKey != null) Config.INSTANCE.save();
		Config.INSTANCE = GLOBAL;
		Config.INSTANCE.revision = bump();
	}

	/** Turns per-server profiles on or off; {@code key} is the current server. */
	static void setPerServer(boolean on, String key) {
		if (GLOBAL == null) GLOBAL = Config.INSTANCE;
		GLOBAL.perServerProfiles = on;
		GLOBAL.save();
		Config.INSTANCE = GLOBAL;
		if (on) enterServer(key);
		else Config.INSTANCE.revision = bump();
	}

	/**
	 * Saves a settings object (the main settings or a server profile). The text is taken now (so later changes do not
	 * slip into it half-way) and written by the background saver; clicking through a setting several times writes the
	 * file once or twice.
	 */
	static void save(Config c) {
		try {
			Path target = c.profileKey != null ? profilePath(c.profileKey) : path();
			Saver.write(target, GSON.toJson(c), "settings");
			// a profile shares the friend lists with the main settings, so keep the main file up to date as well
			if (c.profileKey != null && GLOBAL != null && GLOBAL != c) Saver.write(path(), GSON.toJson(GLOBAL), "settings");
		} catch (Exception e) {
			TraceScoutClient.LOGGER.warn("Could not save config", e);
		}
	}
}
