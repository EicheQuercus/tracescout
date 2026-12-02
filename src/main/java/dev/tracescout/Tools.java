package dev.tracescout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/**
 * Every feature of the mod that can be switched on or off, in one list. The Tools page of the menu, the quick menu
 * and the {@code /tracescout tool} command are all built from it, so a switch only has to be described once.
 *
 * <p>Switching a tool off also removes its cost: the scans skip the blocks, mobs and shapes it would look for.
 * Switches always act on the active settings (a server profile when one is in use).
 */
public final class Tools {
	private Tools() {}

	public record Tool(String id, String group, String name, String desc, boolean lowCost,
					   Predicate<Config> getter, BiConsumer<Config, Boolean> setter) {
		public boolean on() {
			return getter.test(Config.INSTANCE);
		}

		/** Changes the switch and saves. Scans that depend on it are redone automatically. */
		public void set(boolean v) {
			Config c = Config.INSTANCE;
			setter.accept(c, v);
			if (id.equals("xaero")) XaeroBridge.resetSession();
			c.changed();
			c.save();
		}
	}

	public static final String SCAN = "Scanning", MINING = "Mining shapes", CHUNKS = "Chunk tracing", MOBS = "Mobs and objects",
		PLAYERS = "Players", AREAS = "Areas and alerts", AUTO = "Automation", DISPLAY = "Display", LOGS = "Logging";

	private static final List<Tool> ALL = new ArrayList<>();
	private static final Map<String, Tool> BY_ID = new LinkedHashMap<>();

	/** lowCost: stays on in low-cost mode (cheap, and the core of what the mod is for). */
	private static void add(String id, String group, String name, String desc, boolean lowCost, Predicate<Config> g, BiConsumer<Config, Boolean> s) {
		Tool t = new Tool(id, group, name, desc, lowCost, g, s);
		ALL.add(t);
		BY_ID.put(id, t);
	}

	static {
		add("blocks", SCAN, "Signal blocks", "Chests, ender chests, shulkers, workstations, redstone, beds, rails, lights, item frames and armor stands.", true,
			c -> c.detectBlocks, (c, v) -> c.detectBlocks = v);
		add("signs", SCAN, "Signs", "Signs, and extra points for keywords and player names on them.", true,
			c -> c.detectSigns, (c, v) -> c.detectSigns = v);
		add("portals", SCAN, "Portals", "Lit nether portals as signals, the portal line and the portal arrow mode.", true,
			c -> c.detectPortals, (c, v) -> c.detectPortals = v);
		add("netherroof", SCAN, "Nether roof", "Anything built above the Nether ceiling.", true,
			c -> c.detectNetherRoof, (c, v) -> c.detectNetherRoof = v);
		add("lit", SCAN, "Lit areas", "Brightly lit caves with no natural light source. Part of the deep scan.", false,
			c -> c.detectLit, (c, v) -> c.detectLit = v);
		add("crops", SCAN, "Crops", "Clusters of mature crops (kelp, amethyst, cocoa, nether wart, sugar cane, cactus): a farm is a base. Part of the deep scan.", false,
			c -> c.detectCrops, (c, v) -> c.detectCrops = v);
		add("built", SCAN, "Built blocks", "Dense clusters of planks, concrete, glass and similar. Part of the deep scan.", false,
			c -> c.detectBuilt, (c, v) -> c.detectBuilt = v);
		add("backfill", SCAN, "Refilled tunnels", "Straight runs of stone deep underground: tunnels a player refilled with stone. Part of the deep scan.", false,
			c -> c.detectBackfill, (c, v) -> c.detectBackfill = v);
		add("oregap", SCAN, "Mined-out areas", "Deep chunks with solid stone but no ore left: someone mined the ores out. Part of the deep scan.", false,
			c -> c.detectOreGap, (c, v) -> c.detectOreGap = v);
		add("sounds", SCAN, "Sound locator", "Sounds the server sends to every player (a player hurt, a block broken): an area with a fresh one nearby gets a small bonus.", false,
			c -> c.soundLocator, (c, v) -> c.soundLocator = v);
		// on-demand terrain deviation (press N); the sampling and clustering live in TerrainDelta
		add("terraindelta", SCAN, "Terrain delta", "Press N to sample points around each area and mark where the terrain deviates from its natural shape, as small boxes on the chunk map.", false,
			c -> c.terrainDelta, (c, v) -> c.terrainDelta = v);
		add("ice", SCAN, "Ice highways", "Long straight runs of blue or packed ice.", false,
			c -> c.detectIce, (c, v) -> c.detectIce = v);
		add("drops", SCAN, "Dropped items and XP", "Items and XP orbs on the ground (they stop counting after a while).", true,
			c -> c.detectDrops, (c, v) -> c.detectDrops = v);
		add("copperage", SCAN, "Copper age tags", "Marks areas [old] or [new] from how oxidised nearby copper is.", false,
			c -> c.detectCopperAge, (c, v) -> c.detectCopperAge = v);

		add("strips", MINING, "Strip mines", "1x2 tunnels dug for ores. Part of the deep scan.", true,
			c -> c.detectStrips, (c, v) -> c.detectStrips = v);
		add("stairs", MINING, "Stair mines", "Diagonal staircases, 2 or 3 blocks tall.", false,
			c -> c.detectStairs, (c, v) -> c.detectStairs = v);
		add("shafts", MINING, "Shafts", "Vertical 1x1 and 2x2 shafts.", false,
			c -> c.detectShafts, (c, v) -> c.detectShafts = v);
		add("wide", MINING, "Wide tunnels", "Straight 3x3 tunnels.", false,
			c -> c.detectWide, (c, v) -> c.detectWide = v);

		add("newchunks", CHUNKS, "New-chunk detection", "Tells chunks generated just now from ones loaded before (from liquid starting to flow). Finds old-chunk trails and lowers areas in brand-new chunks.", true,
			c -> c.detectNewChunks, (c, v) -> c.detectNewChunks = v);
		add("newchunkpalette", CHUNKS, "Palette method", "Also judges chunks by the order of their block lists, so dry chunks with no liquid get an answer too. Switches itself off if it keeps disagreeing with the liquid method (for example with anti-xray on).", true,
			c -> c.newChunkPalette, (c, v) -> c.newChunkPalette = v);
		add("chunkmemory", CHUNKS, "Remember chunk ages", "Saves new and old chunks per server and dimension, so trails build up across sessions. A chunk keeps its first verdict.", true,
			c -> c.rememberChunkAges, (c, v) -> c.rememberChunkAges = v);
		add("newchunkguess", CHUNKS, "Guess from block updates", "Also marks a chunk as probably new after a burst of block updates. Weaker; can be wrong when standing still.", true,
			c -> c.newChunkBlockGuess, (c, v) -> c.newChunkBlockGuess = v);
		add("chunkactivity", CHUNKS, "Chunk activity heat", "Chunks with many recent block changes are 'hot': areas in them get a small bonus. Catches construction with unweighted blocks.", true,
			c -> c.chunkActivity, (c, v) -> c.chunkActivity = v);

		add("decor", MOBS, "Heads, banners, maps, paintings", "Decorations players put in bases.", true,
			c -> c.detectDecor, (c, v) -> c.detectDecor = v);
		add("villagers", MOBS, "Villagers and golems", "Trading halls and iron golems.", false,
			c -> c.detectVillagers, (c, v) -> c.detectVillagers = v);
		add("pens", MOBS, "Livestock pens", "Tight groups of farm animals.", false,
			c -> c.detectPens, (c, v) -> c.detectPens = v);
		add("pets", MOBS, "Pets and leashed mobs", "Tamed animals left away from players, and mobs on leads.", false,
			c -> c.detectPets, (c, v) -> c.detectPets = v);
		add("named", MOBS, "Named mobs and stands", "Mobs and armor stands with a name tag.", true,
			c -> c.detectNamed, (c, v) -> c.detectNamed = v);
		add("vehicles", MOBS, "Parked boats and minecarts", "Boats and minecarts standing still with nobody in them.", false,
			c -> c.detectVehicles, (c, v) -> c.detectVehicles = v);
		add("live", MOBS, "Live activity", "Another player's fishing bobbers, ender pearls, fireworks, primed TNT, arrows and tridents.", true,
			c -> c.detectLive, (c, v) -> c.detectLive = v);
		add("custommobs", MOBS, "Custom mobs", "Mobs you gave points to yourself (for example /tracescout weight warden 3).", true,
			c -> c.detectCustomMobs, (c, v) -> c.detectCustomMobs = v);
		add("ghostcave", MOBS, "Ghost caves", "A mob rendered inside solid stone: the server sent hidden cave geometry.", false,
			c -> c.detectGhostCaves, (c, v) -> c.detectGhostCaves = v);

		add("inuse", PLAYERS, "Storage and workstations in use", "Another player opening a chest, barrel, ender chest or shulker box, or using an anvil, grindstone, smithing table, lectern or jukebox near you, from the packets your game uses to show it. Your own use is ignored.", true,
			c -> c.detectInUse, (c, v) -> c.detectInUse = v);
		add("breaking", PLAYERS, "Who is mining", "The crack on a block someone is breaking comes with who is breaking it. Removals are then credited to that player exactly instead of the nearest one, and active mining counts as live activity. Only players your game already shows are named.", true,
			c -> c.detectBreaking, (c, v) -> c.detectBreaking = v);
		add("instant", PLAYERS, "Instant placements", "Reports placements the moment the server sends the block change, instead of rescanning nearby chunks every few seconds. Cheaper and exact.", true,
			c -> c.useBlockEvents, (c, v) -> c.useBlockEvents = v);
		add("placements", PLAYERS, "New placements", "Signal blocks that appear near you, credited to the nearest other player.", true,
			c -> c.trackPlacements, (c, v) -> c.trackPlacements = v);
		add("removals", PLAYERS, "Removals", "Also report signal blocks that disappear.", true,
			c -> c.trackRemovals, (c, v) -> c.trackRemovals = v);
		add("sightings", PLAYERS, "Player sightings", "Remember where other players were seen, and what they wore.", true,
			c -> c.trackSightings, (c, v) -> c.trackSightings = v);
		add("joinleave", PLAYERS, "Join and leave tracking", "Read the tab list for players joining and leaving.", true,
			c -> c.trackJoinLeave, (c, v) -> c.trackJoinLeave = v);
		add("logoutspots", PLAYERS, "Logout spots", "Where another player was last seen before vanishing: a logout spot is a base. Keeps the 50 most recent spots.", true,
			c -> c.logLogoutSpots, (c, v) -> c.logLogoutSpots = v);
		add("watch", PLAYERS, "Watch list alerts", "A notice when a watched player joins or comes into view.", true,
			c -> c.watchAlerts, (c, v) -> c.watchAlerts = v);
		add("trail", PLAYERS, "Trail", "A line of fresh drops leading somewhere. Needs dropped items.", false,
			c -> c.trailEnabled, (c, v) -> c.trailEnabled = v);
		add("presence", PLAYERS, "Presence", "A notice when another player enters or leaves the area around you, and from which direction they came. Off by default: it is a QoL alert, not detection.", false,
			c -> c.presence, (c, v) -> c.presence = v);

		add("scanahead", SCAN, "Scan ahead when fast", "When flying or riding, scan the chunks in front of you first and skip deep scans of chunks behind you.", true,
			c -> c.scanAhead, (c, v) -> c.scanAhead = v);
		add("learning", AREAS, "Learn from your marks", "Your \"real base\" and \"false alarm\" marks adjust the points of each signal type on this server.", true,
			c -> c.learnFromMarks, (c, v) -> c.learnFromMarks = v);
		add("netherlinks", AREAS, "Nether links", "Remembered areas in the other dimension point here (Nether x8, Overworld /8); areas near those spots score higher.", true,
			c -> c.netherLinks, (c, v) -> c.netherLinks = v);
		add("stash", AREAS, "Stash label", "Labels areas that are almost all storage (shulkers, ender chests, chests) and little else \"Possible stash\".", true,
			c -> c.stashLabel, (c, v) -> c.stashLabel = v);
		add("worldevents", AREAS, "World events", "Wither spawns, End portals opening and dragon kills that the server announces to everyone, with where they happened.", true,
			c -> c.worldEvents, (c, v) -> c.worldEvents = v);
		add("mapbanners", AREAS, "Map banners", "Banners players marked on maps hanging in item frames near you (or a map in your hand) become remembered areas. The map's position comes from its own frame marker, so it is exact, not guessed; maps without one are skipped. X and Z only.", true,
			c -> c.detectMapBanners, (c, v) -> c.detectMapBanners = v);
		add("structures", AREAS, "Natural structure filter", "Turns down what villages, mineshafts and other structures create by themselves.", true,
			c -> c.suppressStructures, (c, v) -> c.suppressStructures = v);
		add("shapes", AREAS, "Structure shapes", "Recognises structure pieces (village houses, camp tents, trial chamber rooms...) by their exact shape; "
			+ "ignores their own beds and chests, and counts what was added to them or broken. Costs some scan time.", false,
			c -> c.templateMatching, (c, v) -> c.templateMatching = v);
		add("seed", AREAS, "Seed mode", "With a world seed you give (/tracescout seed) or your own single-player world's, places natural "
			+ "structures exactly. Cheap.", true,
			c -> c.seedMode, (c, v) -> c.seedMode = v);
		add("dimscore", AREAS, "Dimension scoring", "Weigh areas differently in the Nether and the End.", true,
			c -> c.dimensionScoring, (c, v) -> c.dimensionScoring = v);
		add("memory", AREAS, "Remembered areas", "Save strong areas per server so you can come back to them.", true,
			c -> c.memoryEnabled, (c, v) -> c.memoryEnabled = v);
		add("automute", AREAS, "Auto-mute", "Mute an area after you stay next to it for a few minutes without leaving.", true,
			c -> c.autoMute, (c, v) -> c.autoMute = v);
		add("spawnfilter", AREAS, "Spawn filter", "Ignore signs, banners, named mobs and similar near the world spawn.", true,
			c -> c.ignoreNearSpawn, (c, v) -> c.ignoreNearSpawn = v);
		add("quietzones", AREAS, "Quiet zones", "Hide the HUD inside your quiet zones.", true,
			c -> c.quietZonesEnabled, (c, v) -> c.quietZonesEnabled = v);
		add("ping", AREAS, "New-area ping", "An action-bar message when a strong new area shows up.", true,
			c -> c.pingEnabled, (c, v) -> c.pingEnabled = v);
		add("pingsound", AREAS, "Ping sound", "Play a sound with the ping.", true,
			c -> c.pingSound, (c, v) -> c.pingSound = v);
		add("journeymap", AREAS, "JourneyMap waypoints", "With JourneyMap installed, new strong areas and world events become waypoints in a Trace Scout group (or clickable chat locations if the plugin could not start).", true,
			c -> c.journeyMapLinks, (c, v) -> c.journeyMapLinks = v);
		add("xaero", AREAS, "Xaero's waypoints", "Add strong areas to Xaero's Minimap (if installed).", true,
			c -> c.xaeroEnabled, (c, v) -> c.xaeroEnabled = v);

		add("follow", AUTO, "Follow trails (Baritone)", "Walks along an old-chunk trail with Baritone and stops at the first strong area. Needs Baritone. Automatic movement is botting: fine on anarchy servers, bannable on most others. Switches itself off every session.", true,
			c -> c.followTrail, (c, v) -> {
				if (v) {
					c.followTrail = true;
					TrailFollower.start();
				} else TrailFollower.stop("switched off");
			});
		add("followstop", AUTO, "Stop at strong areas", "While following, stop as soon as an area at or above the ping confidence shows up.", true,
			c -> c.followStopOnArea, (c, v) -> c.followStopOnArea = v);

		add("hud", DISPLAY, "HUD", "All on-screen boxes and the marker.", true,
			c -> c.hudVisible, (c, v) -> c.hudVisible = v);
		add("infobox", DISPLAY, "Info box", "The main text box.", true,
			c -> c.hudInfo.enabled, (c, v) -> c.hudInfo.enabled = v);
		add("compass", DISPLAY, "Compass bar", "The bar that shows where the target is.", true,
			c -> c.hudCompass.enabled, (c, v) -> c.hudCompass.enabled = v);
		add("chunkmap", DISPLAY, "Chunk map", "A small map of new (blue) and old (orange) chunks around you, with areas (yellow) and the target (cyan).", true,
			c -> c.hudMap.enabled, (c, v) -> c.hudMap.enabled = v);
		add("perfbox", DISPLAY, "Performance box", "FPS, scan time and chunk numbers on screen.", true,
			c -> c.hudPerf.enabled, (c, v) -> c.hudPerf.enabled = v);
		add("marker", DISPLAY, "Screen marker", "A marker over the target, or an edge arrow when it is off screen.", true,
			c -> c.screenMarker, (c, v) -> c.screenMarker = v);
		add("portalline", DISPLAY, "Portal line", "A HUD line pointing to the nearest portal you have not visited.", true,
			c -> c.showPortalLine, (c, v) -> c.showPortalLine = v);
		add("memoryline", DISPLAY, "Remembered line", "A HUD line pointing to the nearest remembered area you have not visited.", true,
			c -> c.showMemoryLine, (c, v) -> c.showMemoryLine = v);
		add("crossdim", DISPLAY, "Other-dimension coords", "The matching Nether or Overworld coordinates.", true,
			c -> c.showCrossDim, (c, v) -> c.showCrossDim = v);
		add("gear", DISPLAY, "Gear on sightings", "What a sighted player wears and holds.", true,
			c -> c.showGear, (c, v) -> c.showGear = v);
		add("joinlines", DISPLAY, "Join and leave lines", "Recent joins and leaves on the HUD.", true,
			c -> c.showJoinLeave, (c, v) -> c.showJoinLeave = v);

		add("logplacements", LOGS, "Placement log", "Write placements to config/tracescout/logs.", true,
			c -> c.logPlacements, (c, v) -> c.logPlacements = v);
		add("logplayers", LOGS, "Player log", "Write joins and leaves to config/tracescout/logs.", true,
			c -> c.logPlayers, (c, v) -> c.logPlayers = v);
	}

	public static List<Tool> all() {
		return ALL;
	}

	public static List<String> groups() {
		List<String> g = new ArrayList<>();
		for (Tool t : ALL) if (!g.contains(t.group())) g.add(t.group());
		return g;
	}

	/** A tool by its id (as used by the command), or null. */
	public static Tool byId(String id) {
		return id == null ? null : BY_ID.get(id.toLowerCase(Locale.ROOT));
	}

	public static List<String> ids() {
		return new ArrayList<>(BY_ID.keySet());
	}

	/** How many tools are on right now. */
	public static int countOn() {
		int n = 0;
		for (Tool t : ALL) if (t.on()) n++;
		return n;
	}

	/** True for the groups that find things (the ones "all on" and "all off" act on). */
	public static boolean isDetection(Tool t) {
		String g = t.group();
		return g.equals(SCAN) || g.equals(MINING) || g.equals(CHUNKS) || g.equals(MOBS) || g.equals(PLAYERS);
	}

	/** Switches every detection tool (scanning, mining, chunk tracing, mobs, players) on or off at once, then saves once. */
	public static void setAll(boolean v) {
		Config c = Config.INSTANCE;
		for (Tool t : ALL) if (isDetection(t)) t.setter().accept(c, v);
		c.changed();
		c.save();
	}

	/**
	 * Low-cost mode: switches off the tools that cost the most to run (most of the deep scan, mob grouping, the trail)
	 * and leaves every other switch as it is.
	 */
	public static void lowCost() {
		Config c = Config.INSTANCE;
		for (Tool t : ALL) if (!t.lowCost()) t.setter().accept(c, false);
		c.changed();
		c.save();
	}

	/** Low-cost mode off: the expensive tools go back to their defaults; nothing else changes. */
	public static void leaveLowCost() {
		Config c = Config.INSTANCE;
		Config d = new Config();
		for (Tool t : ALL) if (!t.lowCost()) t.setter().accept(c, t.getter().test(d));
		c.changed();
		c.save();
	}

	public static void toggleLowCost() {
		if (isLowCost()) leaveLowCost();
		else lowCost();
	}

	/** True when all the expensive tools are off. */
	public static boolean isLowCost() {
		for (Tool t : ALL) if (!t.lowCost() && t.on()) return false;
		return true;
	}

	/** Puts every tool back to its default. */
	public static void defaults() {
		Config c = Config.INSTANCE;
		Config d = new Config();
		for (Tool t : ALL) t.setter().accept(c, t.getter().test(d));
		XaeroBridge.resetSession();
		c.changed();
		c.save();
	}
}
