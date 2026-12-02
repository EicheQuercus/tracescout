package dev.tracescout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** User configuration, stored as JSON in the Fabric config directory. File I/O and migration live in {@link ConfigStore}. */
public final class Config {
	public enum ArrowMode {
		NEAREST_SIGNAL("Nearest signal"),
		STRONGEST_AREA("Strongest area"),
		NEAREST_UNDISCOVERED_PORTAL("Nearest undiscovered portal"),
		NEAREST_REMEMBERED("Nearest remembered area"),
		OLD_CHUNK_TRAIL("Old-chunk trail"),
		BEST_NEXT("Best next area"),
		WORLD_EVENT("Last world event");

		private final String label;

		ArrowMode(String label) {
			this.label = label;
		}

		public String label() {
			return label;
		}

		public ArrowMode next() {
			ArrowMode[] v = values();
			return v[(ordinal() + 1) % v.length];
		}
	}

	public static final class QuietZone {
		public String name = "zone";
		public String dimension = "minecraft:overworld";
		public int x;
		public int z;
		public int radius = 32;
	}

	public static volatile Config INSTANCE = new Config();

	// Toggles
	public boolean detectionEnabled = true;
	public boolean hudVisible = true;
	public boolean hudBackground = true;
	public transient boolean investigationMode = false;
	public boolean showPortalLine = true;

	// Recent placement detection (signal blocks that appear in chunks you have already scanned)
	public boolean trackPlacements = true;
	public int placementWatchChunks = 3;
	public int placementWatchSeconds = 3;
	public boolean slowWatchWhenAlone = true; // watch nearby chunks less often when no other player is around
	public int placementMaxDistance = 10;
	public int placementBaselineSeconds = 10;
	public int placementReportRadius = 64;
	public boolean trackRemovals = true;

	// Remembered areas (saved per server)
	public boolean memoryEnabled = true;
	public int memoryMinConfidence = 70;
	public int memoryMergeRadius = 48;
	public int visitedRadius = 12;
	public boolean showMemoryLine = true;

	// Player sightings
	public boolean trackSightings = true;
	public int sightingTtlSeconds = 600;
	public int sightingMinDistance = 0;
	public boolean sighting3dDistance = false; // measure sighting min distance in 3D (height included), not just horizontally
	public int maxSightingLines = 2;

	// New-area notification
	public boolean pingEnabled = true;
	public boolean pingSound = true;
	public int pingConfidence = 80;
	public int placementTtlSeconds = 300;
	public double placementMinWeight = 0.0;
	public int maxPlacementLines = 3;
	public int newZoneRadius = 32;

	// Detection tuning
	public int radiusChunks = 8;
	public int confidenceThreshold = 40;
	public double scanBudgetMs = 2.0;
	public int rescanSeconds = 30;
	/** Safety rescan in minutes; 0 = only rescan when the server resends a chunk. */
	public int rescanMinutes = 0;
	public double clusterRadius = 24.0;
	public double pointsFor100 = 60.0; // an area with this many points shows as 100%
	public double typeCap = 25.0;      // max points any single signal type can add to one area
	public int configVersion = 0;

	// Dimension-aware scoring and natural-structure suppression
	public boolean dimensionScoring = true;
	public double dimNetherMult = 1.25;
	public double dimEndOuterMult = 1.75;
	public int dimEndOuterDistance = 1000;
	public boolean suppressStructures = true;
	public double suppressionStrength = 0.1;  // share of a structure's own signals (chests, rails, corridors...) that still counts
	public int suppressionMinMarkers = 4;     // evidence needed to call an area part of a natural structure
	public boolean structureFilterV2 = false; // set once the old saved values have been moved to the new meaning
	public double suppressionRadius = 40.0;
	public boolean labelNatural = true;   // show natural-structure areas greyed out with "(might be a...)" instead of hiding them
	public boolean mergeAreas = true;     // join areas inside one structure, and areas close together, into one
	public int areaMergeRadius = 40;      // areas whose centres are this close (blocks across) are joined
	public int undergroundLightMaxY = 30;
	public int iceRunMin = 12;

	public Map<String, List<String>> structureMarkers = Structures.defaultMarkers();
	public int signalTtlSeconds = 120;
	public int stripMineMinLength = 12;

	// Strip mine search ranges per dimension. "Prime" is the band where players really mine
	// (diamonds in the overworld, ancient debris in the Nether); strip mines there score extra.
	public int stripOwMin = -63;
	public int stripOwMax = 64;
	public int stripOwPrimeMin = -63;
	public int stripOwPrimeMax = 16;
	public int stripNeMin = 5;
	public int stripNeMax = 122;
	public int stripNePrimeMin = 8;
	public int stripNePrimeMax = 22;
	public int stripEnMin = 0;
	public int stripEnMax = 100;
	public double stripPrimeMult = 1.5;

	// End: the main island is busy with vanilla stuff, so it scores lower
	public double dimEndMainMult = 0.6;
	public int dimEndMainRadius = 160;

	// Tool switches (see Tools.java for the full list and what each one does)
	public boolean detectBlocks = true;      // chests, workstations, redstone, beds, lights, item frames, armor stands...
	public boolean detectPortals = true;     // nether portals as signals, and the portal finder
	public boolean detectIce = true;         // blue/packed ice highways
	public boolean detectStrips = true;      // 1x2 strip mines
	public boolean detectDrops = true;       // dropped items and XP orbs (and the trail built from them)
	public boolean detectCustomMobs = true;  // mobs you gave points to yourself
	public boolean detectCopperAge = true;   // [old]/[new] tags from copper oxidation
	public boolean trackJoinLeave = true;    // read the tab list for joins and leaves
	public boolean watchAlerts = true;       // notices for players on the watch list
	public boolean presence = false;         // tell when players enter or leave your area, and from which direction (a QoL alert, off by default)
	public int presenceRadius = 32;          // how far around you counts as "your area" for presence
	public boolean quietZonesEnabled = true; // hide the HUD inside quiet zones

	// Chunk tracing (new and old chunks) and the block-update hook
	public boolean useBlockEvents = true;     // react to the server's block updates (instant placements, fewer rescans)
	public boolean chunkActivity = true;       // chunks with many recent block changes are "hot": areas there get a small bonus
	public boolean soundLocator = true;        // sounds the server sends to everyone (players, blocks): areas with a fresh one get a small bonus
	public boolean detectNewChunks = true;    // tell newly generated chunks from ones loaded before
	public boolean newChunkBlockGuess = false; // also guess "new" from bursts of block updates (weaker, off by default)
	public boolean newChunkPalette = true;    // also judge chunks by the order of their block lists (works without liquid)
	public double newChunkMult = 0.25;        // areas in a chunk generated just now (nothing player-made can be there)
	public double oldChunkBonus = 1.25;       // areas in an old chunk inside otherwise new land
	public int trailMinChunks = 20;           // densely old chunks a trail needs (see ChunkAges.findTrail)
	public boolean rememberChunkAges = true;  // save chunk ages per server and dimension, so trails build up over sessions

	// Smarter scanning and scoring (v6.9)
	public boolean scanAhead = true;          // when travelling fast, scan the chunks in front of you first
	public boolean learnFromMarks = true;     // "real base" / "false alarm" marks adjust the points per signal type
	public boolean netherLinks = true;        // remembered areas in the Nether point to Overworld spots (x8), and back
	public double linkBonus = 1.2;            // score multiplier for an area near a linked spot
	public boolean stashLabel = true;         // label storage-only areas "Possible stash"
	public int obsidianMinY = 40;             // Overworld obsidian below this is usually natural (lava meeting water)
	public boolean worldEvents = true;        // wither spawns, End portals opening and dragon deaths the server announces
	public boolean journeyMapLinks = true;    // with JourneyMap installed: new strong areas also appear in your chat as a click-to-add waypoint
	public int worldEventSeconds = 300;       // how long a world event stays on the HUD
	public int mapRadius = 16;                // chunk map: chunks shown in each direction
	public int mapCell = 3;                   // chunk map: pixels per chunk
	public boolean mapGaps = true;            // chunk map: a thin gap between chunks (with cells of 3 px or more)
	public boolean mapRound = false;          // chunk map: round instead of square
	public boolean mapUnknownPattern = true;  // chunk map: a faint checker where a chunk's age is not known yet
	public boolean mapTrailLine = true;       // chunk map: the old-chunk trail drawn as a magenta line (a box for a patch)
	// full-screen chunk map: zoom level and layers (remembered between openings)
	public int fullMapZoom = 5;
	// World seeds the player typed in, per server (see SeedStructures). Kept in the main settings and shared by every
	// profile, like the friends list. Never guessed or worked out: only what the player gives.
	public Map<String, String> worldSeeds = new LinkedHashMap<>();
	public boolean seedMode = true;           // use a known seed to place natural structures exactly
	public boolean seedFromSingleplayer = true; // in your own single-player world, read its seed automatically
	public boolean templateMatching = true;   // recognise structure pieces by their exact shape
	public double fullMapPpc = 0;             // full-screen map: exact zoom in pixels per chunk (0 = use fullMapZoom)
	public boolean fmAreas = true, fmRemembered = true, fmBanners = true, fmEvents = true, fmPlayers = true, fmLinks = true, fmTrail = true;
	public boolean fmStructures = true, fmPlacements = true, fmLogouts = true;

	// Baritone trail following. Never saved as on: it must be switched on again every session.
	public transient boolean followTrail = false;
	public boolean followStopOnArea = true;   // stop when a strong area shows up

	// Extra detection switches
	public boolean detectSigns = true;
	public boolean signKeywordsEnabled = true;
	public boolean signPlayerNames = true;
	public List<String> signKeywords = new ArrayList<>(List.of(
		"base", "home", "house", "spawn", "farm", "storage", "shop", "mine", "stash", "portal", "trap", "private",
		"keep out", "warp", "vault", "claim"));
	public boolean detectDecor = true;      // player heads, banners, maps in item frames
	public boolean detectVillagers = true;  // villager halls and iron golems
	public boolean detectPens = true;       // livestock pens
	public boolean detectPets = true;       // tamed pets and leashed mobs
	public boolean detectNamed = true;      // name-tagged mobs and named armor stands
	public boolean detectVehicles = true;   // parked boats and minecarts
	public boolean detectLit = true;        // lit-up areas with no natural light source nearby
	public boolean detectCrops = true;      // mature crops (kelp, amethyst, cocoa, nether wart, sugar cane, cactus): a farm is a base
	public boolean detectBuilt = true;      // dense clusters of crafted building blocks
	public boolean detectNetherRoof = true; // blocks above the nether roof
	public boolean detectBackfill = true;  // straight stone runs in deep sections: refilled tunnels
	public boolean detectOreGap = true;    // deep chunks with no ore left: mined out for a base
	public boolean detectGhostCaves = true; // a mob rendered inside solid rock: the server revealed hidden cave geometry
	public boolean terrainDelta = true;    // on demand (N): sample points around each area, clustered hits mark where the terrain deviates (TerrainDelta)
	public int penMinAnimals = 7;
	public int hallMinVillagers = 4;
	public int litCaveLight = 12;
	public int builtMinPerCell = 12;
	public double builtCap = 10.0;          // built blocks alone can never add more than this many points
	public double litCap = 12.0;            // same for lit areas
	public int builtMinY = 60;              // overworld only: structures underground are mostly natural
	public boolean screenMarker = true;     // marker on screen where the arrow target is

	// Performance
	public int deepScanSeconds = 240;	   // shapes (mines, shafts, lit areas, building blocks) are rechecked this often
	public boolean adaptiveBudget = true;   // shrink the scan budget when the frame rate drops
	public int fpsFloor = 40;
	public boolean pauseScanWhenPaused = true;
	public boolean fastSectionReads = true; // read a section's blocks straight from its packed storage (falls back if it fails)
	public boolean offThreadDeepScan = true; // run the heavy deep pass on a background thread (falls back to inline if the queue is full)

	// More shapes
	public boolean detectShafts = true;
	public boolean detectStairs = true;
	public boolean detectWide = true;
	public int shaftMinHeight = 10;
	public int stairMinSteps = 8;
	public int wideMinLength = 12;
	public boolean detectLive = true;	   // bobbers, pearls, fireworks, primed TNT, player arrows
	public boolean detectInUse = true;     // chests, barrels, anvils... another player just opened or used (packet hooks)
	public boolean detectBreaking = true;  // the crack on blocks another player is breaking: who mined what (packet hook)
	public boolean logLogoutSpots = true;  // a player's last seen spot before vanishing: a logout spot is a base
	public boolean detectMapBanners = true; // banners players marked on maps in frames near you (or in your hand)

	// Filtering
	public List<String> friends = new ArrayList<>();
	/** Dropped items that do not count: what animals, villagers and dying mobs drop with no player involved (see Drops). */
	public List<String> ignoredDrops = new ArrayList<>(Drops.defaults());
	public List<String> watchList = new ArrayList<>();
	public boolean ignoreNearSpawn = true;  // named mobs/stands near the world spawn are usually server decoration
	public int spawnIgnoreRadius = 96;
	public boolean autoMute = true;		 // areas you spend a long time next to are probably yours
	public int autoMuteSeconds = 180;
	public int muteRadius = 40;
	public boolean perServerProfiles = false;

	// Stealth and messages
	public boolean quietMessages = false;
	public boolean rulesAcknowledged = false;

	// Logs and display
	public boolean logPlacements = true;
	public boolean logPlayers = true;
	public boolean showJoinLeave = true;
	public boolean showGear = true;
	public boolean compassBar = true;
	public boolean hudCompact = false;
	public boolean hudConfidenceBadge = false; // a colored bar (green to red) next to each area line, by confidence
	public boolean showCrossDim = true;     // show the matching Nether / Overworld coordinates
	public int joinLeaveSeconds = 90;       // how long a join/leave line stays on the HUD
	public double trailLinkDistance = 48.0;
	public int trailTtlSeconds = 300;
	public boolean trailEnabled = true;
	public int trailMinPoints = 4;
	public double trailMinSpacing = 6.0;
	public double trailMinLength = 30.0;
	public double trailMinStraightness = 0.6;
	public int trailMaxGapSeconds = 45;
	public int trailShowSeconds = 60;

	/** One movable, resizable piece of the HUD. x and y are fractions of the screen (0..1); -1 means "default spot". */
	public static final class HudBox {
		public boolean enabled = true;
		public boolean background = true;
		public double x = -1;
		public double y = -1;
		public double scale = 1.0;
		public int opacity = 56; // background opacity in percent

		public HudBox() {}

		HudBox(boolean enabled, int opacity) {
			this.enabled = enabled;
			this.opacity = opacity;
		}
	}

	public HudBox hudInfo = new HudBox(true, 56);
	public HudBox hudCompass = new HudBox(true, 44);
	public HudBox hudPerf = new HudBox(false, 56);
	public HudBox hudMap = new HudBox(false, 50);
	public boolean hudBoxesMigrated = false;
	public int maxHudLines = 5;
	public Arrow arrowDefault = new Arrow();

	public static final class Arrow {
		public ArrowMode mode = ArrowMode.NEAREST_SIGNAL;
	}

	// Xaero's Minimap integration
	public boolean xaeroEnabled = false;
	public int xaeroMinDistance = 64;
	public int xaeroCooldownSeconds = 60;

	/** Signal weights. Keys are block ids, entity ids, or the tracescout:* pseudo ids. Set to 0 to disable. */
	public Map<String, Double> weights = defaultWeights();

	public List<QuietZone> quietZones = new ArrayList<>();

	/** Incremented on every change so cached lookups can be rebuilt. */
	public transient int revision = 0;

	public static Map<String, Double> defaultWeights() {
		Map<String, Double> m = new LinkedHashMap<>();
		m.put("minecraft:ender_chest", 6.0);
		m.put("minecraft:beacon", 8.0);
		m.put("minecraft:conduit", 6.0);
		m.put("minecraft:lodestone", 6.0);
		m.put("minecraft:respawn_anchor", 5.0);
		m.put("minecraft:shulker_box", 5.0);
		m.put("minecraft:double_chest", 5.0);
		m.put("minecraft:chest", 2.0);
		m.put("minecraft:trapped_chest", 2.0);
		m.put("minecraft:barrel", 1.5);
		m.put("minecraft:enchanting_table", 4.0);
		m.put("minecraft:brewing_stand", 2.5);
		m.put("minecraft:anvil", 2.0);
		m.put("minecraft:smithing_table", 2.0);
		m.put("minecraft:blast_furnace", 2.0);
		m.put("minecraft:smoker", 2.0);
		m.put("minecraft:furnace", 1.5);
		m.put("minecraft:crafting_table", 1.0);
		m.put("minecraft:hopper", 2.0);
		m.put("minecraft:dropper", 1.5);
		m.put("minecraft:dispenser", 1.5);
		m.put("minecraft:observer", 1.5);
		m.put("minecraft:piston", 1.5);
		m.put("minecraft:sticky_piston", 1.5);
		m.put("minecraft:repeater", 1.5);
		m.put("minecraft:comparator", 1.5);
		m.put("minecraft:tnt", 2.0);
		m.put("minecraft:item_frame", 2.0);
		m.put("minecraft:armor_stand", 2.5);
		m.put("minecraft:farmland", 1.0);
		m.put("minecraft:bed", 2.0);
		m.put("minecraft:rail", 1.0);
		m.put("tracescout:underground_light", 1.0);
		m.put("tracescout:ice_highway", 3.0);
		m.put("tracescout:nether_portal", 4.0);
		m.put("tracescout:strip_mine", 4.0);
		m.put("tracescout:dropped_item", 0.6);
		m.put("tracescout:xp_orb", 0.8);
		// signs, labels and decor
		m.put("minecraft:sign", 0.5);
		m.put("minecraft:banner", 0.8);
		m.put("minecraft:player_head", 2.0);
		m.put("tracescout:sign_keyword", 3.0);
		m.put("tracescout:sign_player", 4.0);
		m.put("tracescout:framed_map", 2.0);
		m.put("tracescout:named_stand", 2.0);
		// mobs
		m.put("tracescout:villager_hall", 3.0);
		m.put("tracescout:iron_golem", 1.0);
		m.put("tracescout:livestock_pen", 3.0);
		m.put("tracescout:pet", 1.5);
		m.put("tracescout:leashed_mob", 1.5);
		m.put("tracescout:named_mob", 2.0);
		m.put("tracescout:parked_vehicle", 0.6);
		m.put("tracescout:hidden_cave", 0.5);
		// light, building and roof
		m.put("tracescout:lit_cave", 1.5);
		m.put("tracescout:built_blocks", 0.5);
		m.put("tracescout:nether_roof", 3.0);
		// shapes and live activity
		m.put("tracescout:stair_mine", 3.0);
		m.put("tracescout:shaft", 3.0);
		m.put("tracescout:wide_tunnel", 3.0);
		m.put("tracescout:live_activity", 0.8);
		// what other players were just seen doing (packet hooks); these fade after the signal time, like live activity
		m.put("tracescout:storage_in_use", 3.0);
		m.put("tracescout:workstation_used", 2.5);
		m.put("tracescout:mining_now", 1.0);
		m.put("tracescout:logout_spot", 2.0);
		// more player-made blocks and decor (workstations are also found in villages, which the structure reduction handles)
		m.put("minecraft:painting", 1.0);
		m.put("minecraft:waxed_copper", 0.4);
		m.put("minecraft:lectern", 1.0);
		m.put("minecraft:jukebox", 1.5);
		m.put("minecraft:note_block", 1.0);
		m.put("minecraft:cauldron", 0.8);
		m.put("minecraft:composter", 0.5);
		m.put("minecraft:grindstone", 1.0);
		m.put("minecraft:stonecutter", 1.0);
		m.put("minecraft:loom", 0.8);
		m.put("minecraft:cartography_table", 0.8);
		m.put("minecraft:fletching_table", 0.8);
		m.put("minecraft:honey_block", 1.0);
		m.put("minecraft:slime_block", 1.0);
		m.put("minecraft:lightning_rod", 1.0);
		m.put("minecraft:decorated_pot", 0.8);
		m.put("minecraft:chiseled_bookshelf", 1.0);
		m.put("minecraft:daylight_detector", 1.0);
		m.put("minecraft:target", 1.0);
		m.put("minecraft:scaffolding", 0.8);
		m.put("minecraft:cake", 0.8);
		// a structure compared with its template: its own bed or chest gone. Additions keep their own points.
		m.put("tracescout:structure_changed", 0.6);
		m.put("minecraft:candle", 0.6);
		m.put("minecraft:obsidian", 0.5); // only above "obsidianMinY" in the Overworld, never in the End
		return m;
	}

	/** Name of the server profile this object belongs to, or null for the main settings. */
	public transient String profileKey = null;

	public void changed() {
		revision = ConfigStore.bump();
	}

	public static void load() {
		ConfigStore.load();
	}

	/** The world seed the player gave for this server (its text, as typed), or null. */
	public static String seedFor(String serverKey) {
		Config g = ConfigStore.global() != null ? ConfigStore.global() : INSTANCE;
		return g.worldSeeds == null || serverKey == null ? null : g.worldSeeds.get(serverKey);
	}

	/** Sets (or with null, forgets) the world seed for this server, in the main settings. */
	public static void setSeedFor(String serverKey, String seed) {
		Config g = ConfigStore.global() != null ? ConfigStore.global() : INSTANCE;
		if (g.worldSeeds == null) g.worldSeeds = new LinkedHashMap<>();
		if (seed == null) g.worldSeeds.remove(serverKey);
		else g.worldSeeds.put(serverKey, seed);
		g.save();
		if (INSTANCE != g) INSTANCE.worldSeeds = g.worldSeeds;
		INSTANCE.changed();
	}

	/** Called when joining a server: switches to that server's own settings when profiles are on. */
	public static void enterServer(String serverKey) {
		ConfigStore.enterServer(serverKey);
	}

	/** Called when leaving a server: saves its profile and goes back to the main settings. */
	public static void leaveServer() {
		ConfigStore.leaveServer();
	}

	/** Turns per-server profiles on or off; {@code key} is the current server. */
	public static void setPerServer(boolean on, String key) {
		ConfigStore.setPerServer(on, key);
	}

	// ---------------------------------------------------------------- presets

	public enum Preset {
		QUIET("Quiet"), BALANCED("Balanced"), SMP("SMP"), ANARCHY("Anarchy");

		public final String label;

		Preset(String label) {
			this.label = label;
		}

		public Preset next() {
			Preset[] v = values();
			return v[(ordinal() + 1) % v.length];
		}
	}

	/** One-click sensitivity settings. Leaves your point values, friends, mutes and display choices alone. */
	public void applyPreset(Preset p) {
		switch (p) {
			case QUIET -> set(60, 100, 20, 90, 85, 0.05, 0.6);
			case SMP -> set(50, 80, 25, 85, 75, 0.1, 0.8);
			case ANARCHY -> set(30, 40, 30, 70, 55, 0.25, 1.0);
			default -> set(40, 60, 25, 80, 70, 0.1, 1.0);
		}
		changed();
		save();
	}

	private void set(int threshold, double for100, double cap, int ping, int memory, double keep, double dimMult) {
		confidenceThreshold = threshold;
		pointsFor100 = for100;
		typeCap = cap;
		pingConfidence = ping;
		memoryMinConfidence = memory;
		suppressionStrength = keep;
		dimNetherMult = 1.0 + (1.25 - 1.0) * dimMult;
	}

	/** Puts every setting except your friends, mutes and logs back to the defaults. */
	public void resetAll() {
		Config d = new Config();
		ConfigStore.fix(d);
		d.friends = friends;
		d.watchList = watchList;
		d.quietZones = quietZones;
		d.worldSeeds = worldSeeds; // typed in by the player, like the friends list
		d.rulesAcknowledged = rulesAcknowledged;
		d.perServerProfiles = perServerProfiles;
		d.profileKey = profileKey;
		d.configVersion = configVersion;
		if (this == INSTANCE) INSTANCE = d;
		if (this == ConfigStore.global()) ConfigStore.setGlobal(d);
		d.changed();
		d.save();
	}

	/**
	 * Saves the settings. The text is taken now (so later changes do not slip into it half-way) and written by the
	 * background saver; clicking through a setting several times writes the file once or twice.
	 */
	public void save() {
		ConfigStore.save(this);
	}
}
