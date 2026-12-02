package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Core detection engine facade: owns the per-dimension {@link TrackerState} and coordinates chunk scanning
 * ({@link ChunkScanner}), entity scanning ({@link EntityScanner}), clustering and structure filtering
 * ({@link ClusterEngine}), map banners ({@link MapBannerTracker}), world events ({@link WorldEventTracker}),
 * and persistence ({@link PersistenceController}), while exposing live queries, packet hooks, and HUD target selection.
 */
public final class Tracker {
	public static final Tracker INSTANCE = new Tracker();

	public record Signal(BlockPos pos, String type, double weight, long time, boolean fleeting) {}

	public record Trail(BlockPos pos, long time) {}

	public record Target(BlockPos pos, String label) {}

	/** A telltale block of a natural structure, or a copper-age hint, near an area. */
	public record Marker(BlockPos pos, String group, float units) {}

	/** A signal block that appeared in an already-scanned chunk, with the nearest other player at that moment. */
	/** {@code exact}: the player was named by the server's block-crack packet, not guessed from who stood nearest. */
	public record Placement(BlockPos pos, String type, String placer, long time, boolean removed, boolean exact) {}

	/** A sound the server sent to every player near it: what, whose source, where, when. */
	public record Sound(String name, String source, BlockPos pos, long time) {}

	/** One thing a player was seen doing: "Opened chest" by Steve. {@code who} is null when nobody was in sight. */
	public record Activity(BlockPos pos, String what, String who, long time) {}

	/** A watched remembered area changed: what was added/removed there, when. */
	public record BaseWatch(String label, BlockPos pos, String what, long time) {}

	/** A banner a player marked on a map, worked out to a world position. */
	public record MapBanner(String dim, int x, int y, int z, String name, int error, long time) {}

	/** A spot in this dimension that a remembered area in the other one points to. */
	public record Link(double x, double z, String label) {}

	/** A place worth visiting, for the summary screen and the best-next arrow. */
	public record Lead(BlockPos pos, String label, int confidence, double score, boolean remembered, boolean visited) {}

	/** A wither spawning, an End portal opening or the dragon dying. {@code dim} is null when it cannot be known. */
	public record WorldEvent(String what, BlockPos pos, String dim, long time, boolean maybeHidden) {}

	public static final class Cluster {
		public double x, y, z, sumW;
		public int count;
		public int confidence;
		public double score;
		public String label = "";
		public String structure = null;
		public String age = null;
		/** The proven structure zone this area lies in, or -1. */
		public int zone = -1;
		/** Structure evidence found near this area on the last rebuild (for /tracescout why). */
		public Map<String, double[]> near = Map.of();
		/** Villagers seen within Structures.VILLAGER_REACH of this area on the last rebuild. */
		public int villagersNear;
		/** Only natural-structure signals: shown (when labelling is on) but never remembered, pinged or pointed at. */
		public boolean natural = false;
		/** Near a spot that a remembered area in the other dimension (Nether x8 / Overworld /8) points to. */
		public boolean linked = false;
		public final Map<String, Double> typeW = new HashMap<>();
		/** The chunks this area's signals lie in (for chunk-activity heat). */
		public final Set<Long> memberChunks = new HashSet<>();

		public BlockPos pos() {
			return BlockPos.containing(x, y, z);
		}
	}

	/** Everything remembered about one chunk. */
	static final class ChunkData {
		List<Signal> fast = List.of();
		List<Signal> deep = List.of();
		List<BlockPos> portals = List.of();
		List<BlockPos> lit = List.of();
		List<Marker> markers = List.of();
		boolean emitter;
		boolean hasSigns;
		/** A block changed here since the last deep scan (block-update hook), so the deep results may be out of date. */
		boolean deepDirty;
		/** The last deep scan ran while a neighbouring chunk was not loaded, so shapes at that border could not be judged. */
		boolean deepPartial;
		int fastAt = NEVER, deepAt = NEVER;
		/** Last tick a block in this chunk changed, so the change makes the chunk due for rescanning. */
		int changedAt = NEVER;
		/** Tick this chunk object was first seen; placement diffs wait until it (and its neighbours) have settled. */
		int loadedAt = NEVER;
		int sig = -1;
		int fastHash, deepHash;
		/** Bumped whenever the chunk's signal lists change, so the rebuild compares one int instead of re-adding
		 * every signal's weight. */
		int contentVersion;
		/** The generation this chunk data was created in; an off-thread result from an older generation is stale. */
		int resetGen;
		/** Weight sums of the current fast and deep lists, kept in step by the scans and the block-update hook. */
		double fastW, deepW;
		WeakReference<LevelChunk> ref;
		/** The LevelChunk the deep scan last read, so a resent chunk is noticed by the deep pass too. */
		WeakReference<LevelChunk> deepRef;
		/** Backfill and ore-gap signals from the last time their pass ran, the settings it ran with, when, and on which chunk. */
		List<Signal> slowSignals;
		int slowFlags;
		long slowAt;
		WeakReference<LevelChunk> slowRef;
		/** Sign signals from the last time the signs were read, and when that was. */
		List<Signal> signs = List.of();
		int signsAt = NEVER, signsNames = -1, signsSig = -1;
		/** Block signals of {@link #fast} by position, built when a block update first needs it. */
		Map<Long, Signal> fastIndex;
		/**
		 * This chunk's signals after the shape, mute and spawn filters, and the same combined in 4-block cubes, kept
		 * between rebuilds while the chunk and the filters stay the same (with tens of thousands of signals, doing
		 * all of them again every second was the once-a-second stutter).
		 */
		List<Signal> kept = List.of();
		Object keptKey;
		int keptVersion;
		Grouper.Prepared small;
		String[] smallTypes;
		/** For {@link #kept}: the template stamp it was filtered with, whether every signal lies inside this
		 * chunk (then the stamp decides), and otherwise the TemplateDiff it was filtered with. */
		long keptStamp;
		boolean keptLocal;
		TemplateDiff keptDiff;
		/** What this chunk gives the structure-zone builder, added up once per scan (see StructureZones.ChunkPart). */
		StructureZones.ChunkPart zonePart;
		List<Marker> zonePartMarkers;
		int zonePartVersion;
		String zonePartDim;
		/** Fingerprint of {@link #markers}, worked out once per markers list (a rescan makes a new list). */
		private List<Marker> hashedMarkers;
		private long markersFp;

		long markerFp() {
			if (hashedMarkers != markers) {
				markersFp = ChunkScanner.markerListFp(markers);
				hashedMarkers = markers;
			}
			return markersFp;
		}

		void setFast(List<Signal> list) {
			fast = list;
			fastIndex = null;
		}

		Map<Long, Signal> index() {
			if (fastIndex == null) {
				fastIndex = new HashMap<>();
				for (Signal s : fast) if (isFastBlockSignal(s.type())) fastIndex.put(s.pos().asLong(), s);
			}
			return fastIndex;
		}
	}

	static final int NEVER = Integer.MIN_VALUE;
	/** How long a kept sound still scores: fresh enough to mean someone is right there. */
	static final long SOUND_TTL_MS = 10_000L;
	/** How many sounds are kept: enough to show and score, few enough to stay cheap. */
	private static final int SOUND_LIMIT = 64;
	/** How long an activity line stays on the HUD and in the summary. */
	private static final long ACTIVITY_SHOWN_MS = 5 * 60_000L;
	/** How often a watched area is compared against its snapshot. */
	private static final long WATCH_CHECK_MS = 15_000L;
	/** Who used a chest or an anvil: the nearest player within this distance (a little more than reach). */
	static final double USE_REACH = 7.0;
	static final int REBUILD_GAP_TICKS = 200;

	// Constants preserved on Tracker for tests and collaborators
	static final long SLOW_PASS_MS = DeepHeuristics.SLOW_PASS_MS;
	static final int CROP_FARM_MIN = DeepHeuristics.CROP_FARM_MIN;
	static final int ORE_GAP_MIN_STONE = DeepHeuristics.ORE_GAP_MIN_STONE;
	static final int BACKFILL_MIN_RUN = DeepHeuristics.BACKFILL_MIN_RUN;

	// Entity classification flags and sets used by EntityScanner
	static final int F_VILLAGER = 1, F_GOLEM = 2, F_LIVESTOCK = 4, F_PET = 8, F_VEHICLE = 16, F_LIVE = 32, F_PAINTING = 64;
	static final int F_LEASHABLE = 128;
	/** Zombie villagers: abandoned villages have them instead of villagers. */
	static final int F_ZOMBIE_VILLAGER = 256;
	static final Set<String> LIVESTOCK = Set.of("cow", "sheep", "pig", "chicken", "mooshroom", "goat", "horse", "donkey", "mule", "llama");
	static final Set<String> PET_TYPES = Set.of("cat", "wolf", "parrot", "horse", "donkey", "mule", "llama");
	static final Set<String> LIVE_TYPES = Set.of("fishing_bobber", "ender_pearl", "firework_rocket", "tnt", "arrow", "spectral_arrow", "trident");
	/** Mobs a player can put on a lead. Only these are checked for leads (the check uses reflection, so it is not free). */
	static final Set<String> LEASHABLE = Set.of(
		"cow", "sheep", "pig", "chicken", "mooshroom", "goat", "horse", "donkey", "mule", "llama", "trader_llama", "cat", "wolf",
		"parrot", "fox", "frog", "axolotl", "camel", "sniffer", "bee", "allay", "polar_bear", "hoglin", "zoglin", "strider",
		"armadillo", "turtle", "rabbit", "ocelot", "panda", "skeleton_horse", "zombie_horse", "iron_golem", "snow_golem",
		"dolphin", "squid", "glow_squid", "happy_ghast", "camel_husk", "nautilus", "zombie_nautilus");

	/** How long a player must have been seen in total for their vanishing to leave a logout spot. */
	static final long LOGOUT_MIN_SEEN_MS = 3_000;
	/** A player not seen for this long is forgotten by the logout tracking. */
	static final long PLAYER_SEEN_TTL_MS = 5 * 60_000;
	/** How long a vanished player still in the tab list is kept before assuming they merely walked out of range. */
	static final long LOGOUT_ONLINE_GRACE_MS = 5_000;

	/** The 16 compass points, each 22.5° wide, from north clockwise. */
	private static final String[] COMPASS = {
		"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"
	};

	// Public snapshots and subsystems
	/** Points grouped on the last rebuild, the cube size signals were combined in (0 = not needed), and signals left out. */
	public volatile int groupedPoints = 0, droppedSignals = 0;
	public volatile double condenseCell = 0;
	/** How many areas were hidden on the last rebuild because they looked like part of a natural structure. */
	public volatile int hiddenStructures = 0;
	/** Areas that look like natural structures (shown greyed out with "(might be a...)" when labelling is on), nearest first. */
	public volatile List<Cluster> naturalAreas = List.of();
	/** Proven natural structures from the last rebuild. */
	public volatile StructureZones zones = new StructureZones.Builder().build(4);
	public volatile List<Cluster> clusters = List.of();
	public volatile List<Signal> allSignals = List.of();
	/** Bumped every time {@link #clusters} is replaced, so displays can cache what they build from it. */
	public volatile int clusterRev = 0;
	public BlockPos lockedCenter = null;
	/** Maps whose centre could not be worked out (no anchor on them, or none that fits the grid), for the Detection page. */
	public volatile int mapsUnanchored = 0;

	/** New and old chunks (see ChunkAges). */
	public final ChunkAges ages = new ChunkAges();
	/** Natural structure pieces recognised by their exact shape. */
	public final TemplateMatches templates = new TemplateMatches();
	public final Learning learning = new Learning();
	/**
	 * What other players were just seen doing, read from packets vanilla sends to every player near the block (see
	 * PacketActivity for the line this keeps to). It adds short-lived signals to scoring and lines to the HUD.
	 */
	public final PacketActivity activity = new PacketActivity();
	/** Per-chunk recency of any block change (see ChunkActivity); hot chunks give their areas a small score bonus. */
	public final ChunkActivity chunkHeat = new ChunkActivity();

	// Collaborators & per-dimension state
	/** Per-dimension mutable state, replaced wholesale by {@link #reset()} (see TrackerState). */
	TrackerState state = new TrackerState();
	final MapBannerTracker mapBanners = new MapBannerTracker(this);
	private final WorldEventTracker worldEvents = new WorldEventTracker(this);
	final EntityScanner entities = new EntityScanner(this);
	final PersistenceController persistence = new PersistenceController(this, learning);
	final ChunkScanner chunkScanner = new ChunkScanner(this);
	final ClusterEngine clusterEngine = new ClusterEngine(this);
	final HudSummary hudSummary = new HudSummary(this);

	// Session / cross-tick state
	/** The level the cached dimension key belongs to (weak, so an old world is not kept in memory). */
	private WeakReference<ClientLevel> dimLevel = new WeakReference<>(null);
	private int trailAgesVersion = -1;
	// the player's chunk and the follower's heading the cached trail was worked out for
	private int trailPcx, trailPcz;
	private double trailHeading;
	private final Set<String> discoveredPortals = new HashSet<>();
	final Set<String> pinged = new HashSet<>();
	record CustomEntityWeight(String id, double weight) {}
	Map<Object, CustomEntityWeight> customEntityW = new HashMap<>();
	/** Entity scans run so far; the reflection-based checks run on every fourth one (see EntityScanner). */
	int scanCount = 0;
	String dim = "";
	private String logKey = "local";
	BlockPos spawnPos = null;
	private int spawnVersion = 0;
	// what the current clusters were built from
	private int dataVersion = 0, builtRev = -1, builtMutes = -1, builtSpawn = -1;
	private int leadsRev = -1;

	private Tracker() {}

	/** Bumps the data version so the clusters get rebuilt (called by collaborators). */
	void dataChanged() {
		dataVersion++;
	}

	/** Drops the cached trail (called by the persistence controller when the ages are forgotten). */
	void clearCachedTrail() {
		state.cachedTrail = null;
	}

	public List<StructureZones.SeedStart> seedStarts() {
		return state.seedNow;
	}

	public double speed() {
		return Math.hypot(state.velX, state.velZ) * 20.0; // blocks per second
	}

	public List<double[]> explainedSpots() {
		return state.explainedSpots;
	}

	/** True if this block state is a block that indicates building (used by the terrain delta). */
	public boolean isBuilt(BlockState st) {
		return chunkScanner.isBuilt(st);
	}

	public void reset() {
		int nextGen = (state == null ? 0 : state.resetGen) + 1;
		state = new TrackerState(); // per-dimension state must not survive a dimension change or a new server
		state.resetGen = nextGen;
		mapBanners.reset();
		worldEvents.reset();
		entities.reset();
		chunkScanner.onReset();
		zones = new StructureZones.Builder().build(4);
		hiddenStructures = 0;
		groupedPoints = 0;
		droppedSignals = 0;
		condenseCell = 0;
		ages.clear();
		templates.clear();
		naturalAreas = List.of();
		clusters = List.of();
		allSignals = List.of();
		clusterRev++;
		dataVersion++;
		lockedCenter = null;
		mapsUnanchored = 0;
		activity.clear();
		chunkHeat.clearAll();
		TerrainDelta.INSTANCE.clear();
		Config.INSTANCE.investigationMode = false;
		Hud.reset();
	}

	/** Dimension key the tracker is currently in, e.g. minecraft:overworld. */
	public String dimension() {
		return dim;
	}

	/** Log-file suffix for the current server (see logKey). */
	String logKey() {
		return logKey;
	}

	public void resetPortalMemory() {
		discoveredPortals.clear();
	}

	/** Called when joining a server: forgets what was announced on the previous one. */
	public void resetSession() {
		pinged.clear();
		discoveredPortals.clear();
	}

	/** Average time of one deep chunk scan in milliseconds (for the performance page). */
	public double deepScanMs() {
		return chunkScanner.deepScanMs();
	}

	public double fastScanMs() {
		return chunkScanner.fastScanMs();
	}

	/** Forget when each chunk was last scanned so everything is rescanned right away (used after weight changes). */
	public void rescanAll() {
		chunkScanner.rescanAll();
	}

	// ---- numbers for the debug screen

	public int loadedChunkCount() {
		return state.chunks.size();
	}

	public int pendingScans() {
		return state.queue.size() + state.deepQueue.size();
	}

	public int signalCount() {
		return allSignals.size();
	}

	public int entitySignalCount() {
		return entities.signals().size();
	}

	// ------------------------------------------------------------------ lifecycle & persistence

	/** Notices a dimension change (also from packet hooks, which can run before the next tick). */
	void syncDim(ClientLevel level) {
		if (dimLevel.get() == level) return; // the dimension key is a string built from the level; only work it out when the level changes
		dimLevel = new WeakReference<>(level);
		String d = Util.dimKey(level);
		if (!d.equals(dim)) {
			persistence.saveAges(); // what was learnt about the dimension we are leaving
			dim = d;
			reset();
			persistence.loadAges();
			TrailFollower.stop("changed dimension");
			TraceScoutClient.stopWalk();
		}
	}

	/** Called when joining a server: forgets everything about the last one; the dimension is worked out again. */
	public void onJoin() {
		persistence.onJoin();
		reset();
		dim = "";
		dimLevel = new WeakReference<>(null);
		logKey = "local";
	}

	/** Updates the server key used for log filenames immediately on join. */
	public void setLogKey(String key) {
		if (key != null && !key.isEmpty()) logKey = key;
	}

	/** Called when leaving a server: saves chunk ages and learning. */
	public void onDisconnect() {
		persistence.onDisconnect();
		dim = "";
		dimLevel = new WeakReference<>(null);
		logKey = "local";
	}

	/**
	 * Writes the chunk ages to their file, if anything changed. Only a copy is taken here; turning it into text and
	 * writing it happen on the background saver (after a long trip the file can be several megabytes).
	 */
	public void saveAges() {
		persistence.saveAges();
	}

	/** Forgets the chunk ages of this server and dimension, in memory and on disk. */
	public void forgetAges() {
		persistence.forgetAges();
	}

	void ensureLearning(Minecraft mc) {
		persistence.ensureLearning(mc);
	}

	public void saveLearning() {
		persistence.saveLearning();
	}

	/**
	 * Marks the area you are looking at as a real base or a false alarm. The points per signal type adjust for this
	 * server; a false alarm is also muted, a real base is starred and tagged in the remembered areas.
	 */
	public String markArea(LocalPlayer player, boolean real) {
		Config cfg = Config.INSTANCE;
		Cluster c = clusterInView(player);
		if (c == null) return "No detected area in front of you to mark";
		persistence.ensureLearning(AreaMemory.serverKey(Minecraft.getInstance())); // load this server's learning before changing it
		if (cfg.learnFromMarks) {
			learning.mark(c.typeW, real);
			persistence.saveLearning();
		}
		if (real) {
			AreaMemory.INSTANCE.markReal(dim, c);
		} else {
			Minecraft mc0 = Minecraft.getInstance();
			if (mc0.level != null) Mutes.INSTANCE.ensureLoaded(mc0);
			Mutes.INSTANCE.add(dim, (int) Math.round(c.x), (int) Math.round(c.y), (int) Math.round(c.z), cfg.muteRadius, c.label + " (false alarm)", false);
		}
		state.forceRebuild = true;
		String learnt = cfg.learnFromMarks ? " Points adjusted (" + learning.marks() + " marks on this server)." : "";
		return (real ? "Marked as a real base: " : "Marked as a false alarm and muted: ") + c.label + "." + learnt;
	}

	public void resetLearning() {
		persistence.resetLearning();
		state.forceRebuild = true;
	}

	// ------------------------------------------------------------------ tick

	public void tick(Minecraft mc) {
		Config cfg = Config.INSTANCE;
		ClientLevel level = mc.level;
		LocalPlayer player = mc.player;
		if (level == null || player == null) return;

		syncDim(level);
		persistence.loadIfPending();
		if (Perf.stealth || !cfg.detectionEnabled) {
			// panic (from any button) or detection off: never leave Baritone walking on its own
			TraceScoutClient.stopWalk();
			if (TrailFollower.active() || cfg.followTrail) TrailFollower.stop(Perf.stealth ? null : "detection is off");
			state.lastPcx = Integer.MIN_VALUE; // chunks that arrive while scanning is off are not noted: add the whole square again afterwards
			return;
		}
		if (cfg.pauseScanWhenPaused && Labels.isPaused(mc)) return;

		state.tickCount++;
		long tickStart = System.nanoTime();
		chunkScanner.ensureWeights(cfg);

		if (state.tickCount == 1 || state.tickCount % 100 == 0) {
			try {
				Mutes.INSTANCE.ensureLoaded(mc);
				logKey = AreaMemory.serverKey(mc);
				persistence.ensureLearning(logKey);
				clusterEngine.refreshLinks(cfg);
				if (state.tickCount % 6000 == 0) persistence.saveAges(); // every 5 minutes
				refreshSpawn(level, cfg);
			} catch (RuntimeException e) {
				Perf.error("housekeeping", e);
			}
		}
		if (state.tickCount % 200 == 5 && cfg.detectSigns && cfg.signPlayerNames) {
			chunkScanner.refreshNames(mc, level, player, cfg);
		}

		// smoothed horizontal speed (blocks per tick), for scanning ahead when travelling fast
		if (!Double.isNaN(state.prevX)) {
			double vx = player.getX() - state.prevX, vz = player.getZ() - state.prevZ;
			if (Math.abs(vx) > 20 || Math.abs(vz) > 20) vx = vz = 0; // a teleport, not movement
			state.velX = state.velX * 0.8 + vx * 0.2;
			state.velZ = state.velZ * 0.8 + vz * 0.2;
		}
		state.prevX = player.getX();
		state.prevZ = player.getZ();

		int pcx = player.getBlockX() >> 4;
		int pcz = player.getBlockZ() >> 4;
		chunkScanner.updateQueueIfNeeded(level, player, pcx, pcz, cfg);
		long budgetNs = chunkScanner.runBudget(level, cfg);

		// structure pieces: anchors the deep scan found are tried against the templates, in half the scan budget again
		try {
			long tt = System.nanoTime();
			if (templates.work(level, state.chunks.keySet(), tt + budgetNs / 2)) dataVersion++;
			if (state.tickCount % 600 == 300 && templates.prune(player.getX(), player.getZ(), Math.max(768, cfg.radiusChunks * 16 + 128))) dataVersion++;
			Perf.recordTemplates(System.nanoTime() - tt);
			Perf.part(Perf.SHAPES, System.nanoTime() - tt);
		} catch (RuntimeException e) {
			Perf.error("structure pieces", e);
		}

		if (state.tickCount % 10 == 0) {
			long te = System.nanoTime();
			try {
				if (entities.scan(level, player, cfg)) dataVersion++;
			} catch (RuntimeException e) {
				Perf.error("entities", e);
			}
			try {
				if (cfg.trackSightings) Sightings.INSTANCE.tick(level, player, dim);
			} catch (RuntimeException e) {
				Perf.error("sightings", e);
			}
			try {
				entities.trackPresence(level, player, cfg);
			} catch (RuntimeException e) {
				Perf.error("presence", e);
			}
			Perf.part(Perf.ENTITIES, System.nanoTime() - te);
		}

		if (state.tickCount % 100 == 50 && cfg.trackJoinLeave && (cfg.showJoinLeave || cfg.logPlayers || cfg.watchAlerts)) {
			try {
				PlayerLog.INSTANCE.tick(mc, level);
			} catch (RuntimeException e) {
				Perf.error("player log", e);
			}
		}

		if (state.tickCount % 20 == 0) {
			long nowMs = System.currentTimeMillis();
			if (activity.expire(nowMs, Math.max(5, cfg.signalTtlSeconds) * 1000L)) dataVersion++;
			state.activities.removeIf(a -> nowMs - a.time() > ACTIVITY_SHOWN_MS);
			state.baseWatches.removeIf(w -> nowMs - w.time() > ACTIVITY_SHOWN_MS);
			if (state.soundExpireAt > 0 && nowMs > state.soundExpireAt) {
				state.soundExpireAt = 0;
				dataVersion++;
			}
			if (cfg.chunkActivity) {
				if (state.tickCount % 1200 == 0) chunkHeat.purge(dim, nowMs);
				if (state.hadWarmCluster && state.tickCount % 200 == 0) dataVersion++;
			}
		}
		if (state.tickCount % 20 == 0) {
			try {
				// changed signals alone rebuild the areas at most every REBUILD_GAP_TICKS; a settings change, a mute,
				// a spawn change, a forced rebuild or a fresh start rebuild at once
				boolean need = state.forceRebuild || cfg.revision != builtRev || Mutes.version != builtMutes || spawnVersion != builtSpawn
					|| state.builtData < 0 || (dataVersion != state.builtData && state.tickCount - state.lastRebuildTick >= REBUILD_GAP_TICKS);
				if (need) {
					state.lastRebuildTick = state.tickCount;
					state.forceRebuild = false;
					state.builtData = dataVersion;
					builtRev = cfg.revision;
					builtMutes = Mutes.version;
					builtSpawn = spawnVersion;
					long tr = System.nanoTime();
					clusterEngine.rebuild(cfg);
					Perf.part(Perf.AREAS, System.nanoTime() - tr);
				}
				long ta = System.nanoTime();
				clusterEngine.sortClusters(player);
				updatePortalMemory(player);
				XaeroBridge.tick(clusters, player, dim);
				AreaMemory.INSTANCE.update(mc, clusters, player, dim);
				tickAreaWatch();
				Mutes.INSTANCE.tickDwell(dim, player.getX(), player.getY(), player.getZ(), clusters, cfg);
				if (state.tickCount % 600 == 0) ages.prune(pcx, pcz, 128);
				// the trail goes in the tick, not in the HUD drawing: it only costs anything when the ages changed,
				// or the player's chunk or the follower's heading changed
				if (cfg.detectNewChunks && (ages.version() != trailAgesVersion || pcx != trailPcx || pcz != trailPcz
					|| Double.compare(TrailFollower.heading(), trailHeading) != 0)) computeOldChunkTrail(player);
				TrailFollower.tick(this, player, cfg);
				LogFiles.flushIfDue();
				Perf.part(Perf.AFTER, System.nanoTime() - ta);
			} catch (RuntimeException e) {
				Perf.error("areas", e);
			}
		}
		Perf.endTick(System.nanoTime() - tickStart);
	}

	private void refreshSpawn(ClientLevel level, Config cfg) {
		BlockPos p = cfg.ignoreNearSpawn ? Labels.spawnPos(level) : null;
		if (!Objects.equals(p, spawnPos)) {
			spawnPos = p;
			spawnVersion++;
		}
	}

	// ------------------------------------------------------------- pure helpers & test delegators

	/** Rock a hidden cave would be carved in: the stone family a mob rendered inside it betrays. */
	static boolean isGhostRock(String path) {
		return path.equals("stone") || path.equals("cobblestone") || path.equals("deepslate") || path.equals("stone_bricks");
	}

	/** A sound's weight by its source: a player or a block says the most, the rest less. */
	static double soundWeight(String source) {
		if ("PLAYERS".equals(source)) return 0.8;
		if ("BLOCKS".equals(source)) return 0.6;
		return 0.2;
	}

	/** A bearing in degrees (0 = north, clockwise) as a 16-point compass direction. */
	static String compass(double angleDegrees) {
		double a = angleDegrees % 360.0;
		if (a < 0) a += 360.0;
		return COMPASS[(int) Math.round(a / 22.5) % 16];
	}

	static boolean borderCrossing(int oldPcx, int oldPcz, int pcx, int pcz) {
		return ChunkScanner.borderCrossing(oldPcx, oldPcz, pcx, pcz);
	}

	static double cropFarmWeight(int count) {
		return DeepHeuristics.cropFarmWeight(count);
	}

	static boolean isMatureAge(String path, int age) {
		return DeepHeuristics.isMatureAge(path, age);
	}

	static int[] stoneRun(boolean[] line) {
		return DeepHeuristics.stoneRun(line);
	}

	static boolean isRunBoundedByDeepslate(boolean[][][] deepslate, int y, int fixed, int start, int len, boolean alongX) {
		return DeepHeuristics.isRunBoundedByDeepslate(deepslate, y, fixed, start, len, alongX);
	}

	static double backfillWeight(int runLength) {
		return DeepHeuristics.backfillWeight(runLength);
	}

	static double oreGapWeight(int ores, int stoneInBands) {
		return DeepHeuristics.oreGapWeight(ores, stoneInBands);
	}

	static double iceStripWidth(boolean[] road, int axis, int fixed, int from, int to) {
		return DeepHeuristics.iceStripWidth(road, axis, fixed, from, to);
	}

	static long markerListFp(List<Marker> list) {
		return ChunkScanner.markerListFp(list);
	}

	static String article(String name) {
		return ClusterEngine.article(name);
	}

	static List<Cluster> mergeClusters(List<Cluster> in, double mergeDist) {
		return ClusterEngine.mergeClusters(in, mergeDist);
	}

	double wOf(Config cfg, String key, boolean enabled) {
		return enabled ? cfg.weights.getOrDefault(key, 0.0) : 0.0;
	}

	static boolean nearAnyPlayer(ClientLevel level, Entity e, double dist) {
		double d2 = dist * dist;
		for (Player p : level.players()) {
			if (p.distanceToSqr(e) < d2) return true;
		}
		return false;
	}

	/** A position rounded to 4 block cells, so a mob shuffling around does not count as a change. */
	static long coarse(BlockPos p) {
		return BlockPos.asLong(p.getX() >> 2, p.getY() >> 2, p.getZ() >> 2);
	}

	/** Wandering traders spawn in villages with two llamas on leads: those are not a player's leashed mobs. */
	static boolean heldByTrader(Entity e) {
		Object holder = Labels.leashHolder(e);
		return holder instanceof Entity h && BuiltInRegistries.ENTITY_TYPE.getKey(h.getType()).getPath().equals("wandering_trader");
	}

	/**
	 * The logout decision for one player: 0 keep tracking (still visible, or vanished within the brief
	 * tab-list update grace window), 1 leaves a logout spot (seen at least 3 s in total and offline), 2 forget.
	 */
	static int logoutDecision(long seenMs, long lastSeen, long now, boolean visible) {
		return logoutDecision(seenMs, lastSeen, now, visible, false);
	}

	static int logoutDecision(long seenMs, long lastSeen, long now, boolean visible, boolean stillOnline) {
		if (visible) return 0;
		if (now - lastSeen > PLAYER_SEEN_TTL_MS) return 2;
		if (stillOnline) return now - lastSeen <= LOGOUT_ONLINE_GRACE_MS ? 0 : 2;
		return seenMs >= LOGOUT_MIN_SEEN_MS ? 1 : 2;
	}

	static double sq(double v) {
		return v * v;
	}

	boolean isFriend(String name) {
		return Config.INSTANCE.friends.contains(name.toLowerCase(Locale.ROOT));
	}

	/** Block signals that belong in the position index: regular blocks, plus the underground-light marker. */
	static boolean isFastBlockSignal(String type) {
		return !type.startsWith("tracescout:") || type.equals("tracescout:underground_light");
	}

	/**
	 * What kind of thing a signal is, for placement diffs. A chest that becomes half of a double chest (or the other
	 * way round) is the same thing, so it is not reported; a chest replaced by a shulker box is.
	 */
	static String family(String type) {
		return switch (type) {
			case "minecraft:chest", "minecraft:trapped_chest", "minecraft:double_chest" -> "chest";
			default -> type;
		};
	}

	// ------------------------------------------------------------- placements & packet hooks

	void detectPlacements(ClientLevel level, List<Signal> previous, List<Signal> current, Config cfg) {
		Map<Long, String> before = new HashMap<>();
		Map<Long, String> after = new HashMap<>();
		for (Signal s : previous) if (isFastBlockSignal(s.type())) before.put(s.pos().asLong(), family(s.type()));
		for (Signal s : current) if (isFastBlockSignal(s.type())) after.put(s.pos().asLong(), family(s.type()));
		List<Signal> added = new ArrayList<>();
		for (Signal s : current) {
			if (!isFastBlockSignal(s.type()) || s.weight() < cfg.placementMinWeight) continue;
			if (!family(s.type()).equals(before.get(s.pos().asLong()))) added.add(s);
		}
		List<Signal> removed = new ArrayList<>();
		if (cfg.trackRemovals) {
			for (Signal s : previous) {
				if (!isFastBlockSignal(s.type()) || s.weight() < cfg.placementMinWeight) continue;
				if (!family(s.type()).equals(after.get(s.pos().asLong()))) removed.add(s);
			}
		}
		// a bulk change (chunk resend, structure paste, explosion) is not a normal placement or removal
		if (added.size() > 40) added.clear();
		if (removed.size() > 40) removed.clear();
		report(level, added, removed, cfg);
	}

	/** Records placements and removals (credited to the nearest other player), from a rescan or a block update. */
	void report(ClientLevel level, List<Signal> added, List<Signal> removed, Config cfg) {
		if (added.isEmpty() && removed.isEmpty()) return;
		LocalPlayer self = Minecraft.getInstance().player;
		if (self == null) return;
		long now = System.currentTimeMillis();
		double reportR2 = (double) cfg.placementReportRadius * cfg.placementReportRadius;
		double maxD = (double) cfg.placementMaxDistance * cfg.placementMaxDistance;
		recordEvents(level, added, false, self, now, reportR2, maxD, cfg);
		recordEvents(level, removed, true, self, now, reportR2, maxD, cfg);
		while (state.placements.size() > 60) state.placements.remove(0);
	}

	private void recordEvents(ClientLevel level, List<Signal> list, boolean removed, LocalPlayer self, long now, double reportR2,
							  double maxD, Config cfg) {
		int recorded = 0;
		for (Signal s : list) {
			if (recorded >= 8) break;
			double cx = s.pos().getX() + 0.5, cy = s.pos().getY() + 0.5, cz = s.pos().getZ() + 0.5;
			if (self.distanceToSqr(cx, cy, cz) > reportR2) continue;
			// a removal of a block someone was just seen cracking names them exactly (your own cracks are never sent to you)
			String who = removed && cfg.detectBreaking ? activity.breakerAt(s.pos().asLong(), now) : null;
			boolean exact = who != null;
			if (exact) {
				if (isFriend(who)) continue;
			} else {
				Player nearest = null;
				double bd = maxD;
				for (Player p : level.players()) {
					double d = p.distanceToSqr(cx, cy, cz);
					if (d < bd) {
						bd = d;
						nearest = p;
					}
				}
				if (nearest != null && nearest == self) continue; // our own action
				who = nearest == null ? "unknown" : nearest.getName().getString();
				if (nearest != null && isFriend(who)) continue;
			}
			if (Mutes.INSTANCE.contains(dim, cx, cy, cz)) continue;
			if (isOtherHalf(s, removed, now)) continue; // second half of a bed or door: one line is enough
			state.placements.add(new Placement(s.pos(), s.type(), who, now, removed, exact));
			Perf.sessionPlacements++;
			if (cfg.logPlacements) {
				LogFiles.append("placements-" + logKey + ".log", java.time.Instant.ofEpochMilli(now) + "," + dim + ","
					+ s.pos().getX() + "," + s.pos().getY() + "," + s.pos().getZ() + "," + s.type() + "," + who + ","
					+ (removed ? "removed" : "placed") + (exact ? ",exact" : ""));
			}
			recorded++;
		}
	}

	/** A chunk arrived from the server (packet hook). Records whether it already has flowing liquid (= old). */
	public void onChunkLoaded(ClientLevel level, int cx, int cz) {
		chunkScanner.onChunkLoaded(level, cx, cz);
	}

	/**
	 * A block changed (packet hook). Feeds the new-chunk detector, and reports placements and removals of signal
	 * blocks straight away, keeping the chunk's signal list up to date so the next rescan does not report them again.
	 */
	public void onBlockUpdate(ClientLevel level, BlockPos pos, BlockState st) {
		chunkScanner.onBlockUpdate(level, pos, st);
	}

	/** Newest first, within the report radius. */
	public List<Activity> recentActivity() {
		List<Activity> out = new ArrayList<>(state.activities);
		Collections.reverse(out);
		return out;
	}

	/** The recent "watched area changed" reports, newest first. */
	public List<BaseWatch> recentBaseWatches() {
		List<BaseWatch> out = new ArrayList<>(state.baseWatches);
		Collections.reverse(out);
		return out;
	}

	/**
	 * "Watch for changes": takes a watched area's signal-block snapshot once its chunks are scanned,
	 * then compares the snapshot with what is there now and reports added/removed chests, shulkers, workstations,
	 * beds and beacons on the HUD, in the summary and in the activity log.
	 */
	private void tickAreaWatch() {
		long now = System.currentTimeMillis();
		Config cfg = Config.INSTANCE;
		for (AreaMemory.Area a : AreaMemory.INSTANCE.all()) {
			if (!a.dim.equals(dim)) continue; // only the loaded dimension can be compared
			String label = a.label == null || a.label.isEmpty() ? "Watched area" : a.label;
			if (a.watchPending) {
				Map<String, Integer> snap = AreaDiff.snapshot(state, a.x, a.y, a.z);
				if (snap != null) { // all covering chunks are scanned: the baseline is taken now
					a.watch = snap;
					a.watchAt = now;
					a.watchCheckedAt = now;
					a.watchPending = false;
					AreaMemory.INSTANCE.markDirty();
					AreaMemory.INSTANCE.save();
					int total = 0;
					for (int count : snap.values()) total += count;
					Message.force("Watch started for " + label + " (" + total + " signal block" + (total == 1 ? "" : "s") + " saved)");
				}
				continue;
			}
			if (a.watch == null) continue;
			if (now - a.watchCheckedAt < WATCH_CHECK_MS) continue;
			a.watchCheckedAt = now;
			Map<String, Integer> snap = AreaDiff.snapshot(state, a.x, a.y, a.z);
			if (snap == null) continue; // the chunks unloaded; compare again once they are back
			List<AreaDiff.Change> changes = AreaDiff.diff(a.watch, snap);
			if (changes.isEmpty()) continue;
			a.watch = snap; // the new state becomes the baseline, so the change is reported once
			a.watchAt = now;
			AreaMemory.INSTANCE.markDirty();
			AreaMemory.INSTANCE.save();
			String what = AreaDiff.describe(changes);
			state.baseWatches.add(new BaseWatch(label, new BlockPos(a.x, a.y, a.z), what, now));
			while (state.baseWatches.size() > 8) state.baseWatches.remove(0);
			if (cfg.pingEnabled) Ping.notifyArea(label + " changed: " + what + " at " + a.x + ", " + a.y + ", " + a.z);
			else Message.force(label + " changed: " + what + " at " + a.x + ", " + a.y + ", " + a.z);
			LogFiles.append("activity-" + logKey + ".log", java.time.Instant.ofEpochMilli(now) + "," + dim + "," + a.x + ","
				+ a.y + "," + a.z + ",base changed: " + what + ",watched area");
		}
	}

	/** A block event (packet hook): a chest, ender chest or shulker box lid opening. */
	public void onBlockEvent(ClientLevel level, BlockPos pos, Block block, int b0, int b1) {
		Config cfg = Config.INSTANCE;
		syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.detectInUse) return;
		String what = PacketActivity.blockEventKind(BuiltInRegistries.BLOCK.getKey(block).toString(), b0, b1);
		if (what != null) recordActivity(level, pos, what, PacketActivity.STORAGE, cfg);
	}

	/** A barrel's open flag was just set (barrels show opening through their block state). */
	void checkBarrel(ClientLevel level, BlockPos pos, BlockState st, Config cfg) {
		if (!st.is(Blocks.BARREL) || !st.hasProperty(BlockStateProperties.OPEN)) return;
		if (PacketActivity.isBarrelOpening("minecraft:barrel", st.getValue(BlockStateProperties.OPEN))) {
			recordActivity(level, pos, "Opened barrel", PacketActivity.STORAGE, cfg);
		}
	}

	/** A local level event (packet hook) that only a player's own action causes. */
	public void onLocalLevelEvent(ClientLevel level, int type, BlockPos pos) {
		Config cfg = Config.INSTANCE;
		syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled) return;
		if (type == PacketActivity.EV_PORTAL_FRAME_FILLED) {
			if (cfg.worldEvents) worldEvents.onPortalFrameFilled(level, pos, cfg);
			return;
		}
		if (!cfg.detectInUse) return;
		String what = PacketActivity.levelEventKind(type);
		if (what != null) recordActivity(level, pos, what, PacketActivity.WORKSTATION, cfg);
	}

	/**
	 * The crack on a block another player is breaking (packet hook). The server sends it to players near the block,
	 * never to the one breaking it, with the breaker's entity id. Only a player your game is already showing is named;
	 * an id that is not loaded (out of sight, or hidden by the server) is ignored, not guessed. Zombies breaking doors
	 * send it too and are skipped.
	 */
	public void onBlockBreaking(ClientLevel level, int entityId, BlockPos pos, int progress) {
		Config cfg = Config.INSTANCE;
		syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.detectBreaking) return;
		if (progress < 0 || progress > 9) return; // stopped, or finished
		Entity e = level.getEntity(entityId);
		LocalPlayer self = Minecraft.getInstance().player;
		if (!(e instanceof Player p) || p == self || self == null) return;
		String name = p.getName().getString();
		if (isFriend(name) || Mutes.INSTANCE.contains(dim, pos.getX(), pos.getY(), pos.getZ())) return;
		long now = System.currentTimeMillis();
		activity.noteBreaking(pos.asLong(), name, now);
		if (activity.add(pos.getX(), pos.getY(), pos.getZ(), PacketActivity.MINING, wOf(cfg, PacketActivity.MINING, true), now)) dataVersion++;
	}

	/** Records that someone used storage or a workstation here, credited to the player standing at it. */
	private void recordActivity(ClientLevel level, BlockPos pos, String what, String type, Config cfg) {
		LocalPlayer self = Minecraft.getInstance().player;
		if (self == null) return;
		double cx = pos.getX() + 0.5, cy = pos.getY() + 0.5, cz = pos.getZ() + 0.5;
		Player nearest = null;
		double bd = USE_REACH * USE_REACH;
		for (Player p : level.players()) {
			double d = p.distanceToSqr(cx, cy, cz);
			if (d < bd) {
				bd = d;
				nearest = p;
			}
		}
		if (nearest == self) return; // our own chest, our own anvil
		String who = nearest == null ? null : nearest.getName().getString();
		if (who != null && isFriend(who)) return;
		if (Mutes.INSTANCE.contains(dim, cx, cy, cz)) return;
		long now = System.currentTimeMillis();
		if (activity.add(pos.getX(), pos.getY(), pos.getZ(), type, wOf(cfg, type, true), now)) dataVersion++;
		// one line per thing per spot: a chest opened five times in a row is one line, refreshed
		state.activities.removeIf(a -> a.pos().equals(pos) && a.what().equals(what));
		double reportR2 = (double) cfg.placementReportRadius * cfg.placementReportRadius;
		if (self.distanceToSqr(cx, cy, cz) <= reportR2) {
			state.activities.add(new Activity(pos.immutable(), what, who, now));
			while (state.activities.size() > 40) state.activities.remove(0);
		}
		if (cfg.logPlacements) {
			// the server repeats the packet while a chest stays open: one line per thing, spot and player in 10 seconds
			String logged = pos.asLong() + "," + what + "," + who;
			Long last = state.activityLogged.get(logged);
			if (last == null || now - last >= 10_000L) {
				if (state.activityLogged.size() > 256) state.activityLogged.clear();
				state.activityLogged.put(logged, now);
				LogFiles.append("activity-" + logKey + ".log", java.time.Instant.ofEpochMilli(now) + "," + dim + "," + pos.getX() + ","
					+ pos.getY() + "," + pos.getZ() + "," + what + "," + (who == null ? "nobody in sight" : who));
			}
		}
	}

	/**
	 * A sound the server sent to everyone near it (a player hurt, a block broken). Kept for the log and to give a
	 * fresh area a small bonus: a player or a block sound inside an area within the last 10 seconds says someone is
	 * right there.
	 */
	public void onSound(ClientLevel level, BlockPos pos, String name, String source) {
		Config cfg = Config.INSTANCE;
		syncDim(level);
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.soundLocator || pos == null) return;
		Sound s = new Sound(name, source, pos.immutable(), System.currentTimeMillis());
		state.sounds.add(s);
		while (state.sounds.size() > SOUND_LIMIT) state.sounds.remove(0);
		// a fresh player or block sound matters to the sound locator even before the 10 s TTL expires: nudge the rebuild
		if ("PLAYERS".equals(source) || "BLOCKS".equals(source)) {
			dataVersion++;
			if (state.tickCount - state.lastRebuildTick >= 40) state.forceRebuild = true;
		}
	}

	/**
	 * A level event packet arrived (packet hook). Vanilla sends a few of these to every player on the server with the
	 * spot where it happened, so the sound can be heard from that direction: a wither spawning (1023), the ender dragon
	 * dying (1028) and an End portal opening (1038). Servers can limit or hide them; when the position given is right
	 * next to you, it was probably moved there by the server and is shown as direction-only.
	 */
	public void onWorldEvent(ClientLevel level, int type, BlockPos pos, boolean global) {
		worldEvents.onWorldEvent(level, type, pos, global);
	}

	// ------------------------------------------------------------- summaries, banners, events & links

	public List<MapBanner> mapBanners() {
		return mapBanners.banners();
	}

	public boolean blockHookWorking() {
		return chunkScanner.blockHookWorking();
	}

	public List<WorldEvent> worldEvents() {
		return worldEvents.events();
	}

	/** The most recent world event still worth showing, or null. */
	public WorldEvent lastWorldEvent() {
		return worldEvents.last();
	}

	/** The current old-chunk trail near the player, or null. Read from the cache the tick fills. */
	public ChunkAges.Trail oldChunkTrail(LocalPlayer player) {
		return Config.INSTANCE.detectNewChunks ? state.cachedTrail : null;
	}

	/** Work out the old-chunk trail near the player and store it as the cache. Called from the tick, at most once a second. */
	private void computeOldChunkTrail(LocalPlayer player) {
		Config cfg = Config.INSTANCE;
		trailAgesVersion = ages.version();
		trailPcx = player.getBlockX() >> 4;
		trailPcz = player.getBlockZ() >> 4;
		trailHeading = TrailFollower.heading();
		int r = Math.max(8, Math.min(48, cfg.radiusChunks * 2));
		state.cachedTrail = ages.findTrail(trailPcx, trailPcz, r, Math.max(3, cfg.trailMinChunks), trailHeading);
	}

	/** One HUD line about chunk ages, or null when there is nothing worth saying. Worked out at most once a second. */
	public String chunkAgeSummary(LocalPlayer player) {
		return hudSummary.chunkAgeSummary(player);
	}

	/** True if an event of the same kind and direction was just recorded right next to this block. */
	private boolean isOtherHalf(Signal s, boolean removed, long now) {
		for (int i = state.placements.size() - 1; i >= 0; i--) {
			Placement p = state.placements.get(i);
			if (now - p.time() > 5000) break;
			if (p.removed() != removed || !family(p.type()).equals(family(s.type()))) continue;
			int dx = Math.abs(p.pos().getX() - s.pos().getX()), dy = Math.abs(p.pos().getY() - s.pos().getY()),
				dz = Math.abs(p.pos().getZ() - s.pos().getZ());
			if (dx + dy + dz == 1) return true;
		}
		return false;
	}

	/** Recent placements, newest first. */
	public List<Placement> recentPlacements() {
		long ttl = Config.INSTANCE.placementTtlSeconds * 1000L;
		long now = System.currentTimeMillis();
		state.placements.removeIf(p -> now - p.time() > ttl);
		List<Placement> out = new ArrayList<>(state.placements);
		Collections.reverse(out);
		return out;
	}

	/** Recent sounds, newest first; anything older than 10 seconds is dropped as it stops scoring. */
	public List<Sound> recentSounds() {
		long ttl = SOUND_TTL_MS;
		long now = System.currentTimeMillis();
		state.sounds.removeIf(s -> now - s.time() > ttl);
		List<Sound> out = new ArrayList<>(state.sounds);
		Collections.reverse(out);
		return out;
	}

	/** Spots in this dimension linked to remembered areas in the other one (for the chunk map). */
	public List<Link> links() {
		return state.links;
	}

	/** The linked spot an (x, z) position is near (96 blocks in the Overworld, 24 in the Nether), or null. */
	public Link nearLink(double x, double z) {
		return clusterEngine.nearLink(x, z);
	}

	/** HUD line for the nearest linked spot within 1000 blocks, or null. */
	public String linkSummary(LocalPlayer p) {
		return hudSummary.linkSummary(p);
	}

	/**
	 * Why an area is scored the way it is, for /tracescout why: its strongest signal types, and every structure that
	 * was considered for it with its evidence (units, of which signature or better), how much of the area it explains,
	 * and what was decided.
	 */
	public List<String> explainArea(Cluster c) {
		return hudSummary.explainArea(c);
	}

	// -------------------------------------------------------------- leads, portals & queries

	/**
	 * The area most worth visiting next: confidence, lowered for areas you already visited, raised for areas in old
	 * chunks inside new land and near Nether links, and divided by distance (300 blocks halves it). Remembered areas
	 * you have not visited count too, a little lower (they may be out of date).
	 */
	public Target bestNext(LocalPlayer p) {
		List<Lead> l = rankedLeads(p, 1);
		return l.isEmpty() ? null : new Target(l.get(0).pos(), "Best next: " + l.get(0).label());
	}

	/** Live and remembered areas of this dimension, best first (see {@link #bestNext}). Worked out at most once a second. */
	public List<Lead> rankedLeads(LocalPlayer p, int limit) {
		long nowMs = System.currentTimeMillis();
		if (nowMs - state.leadsAt >= 1000 || leadsRev != clusterRev) {
			state.leadsCache = computeLeads(p);
			state.leadsAt = nowMs;
			leadsRev = clusterRev;
		}
		return state.leadsCache.size() > limit ? new ArrayList<>(state.leadsCache.subList(0, limit)) : new ArrayList<>(state.leadsCache);
	}

	private List<Lead> computeLeads(LocalPlayer p) {
		List<Lead> out = new ArrayList<>();
		for (Cluster c : clusters) {
			AreaMemory.Area a = AreaMemory.INSTANCE.nearestTo(dim, c.x, c.y, c.z, 32);
			boolean visited = a != null && a.visited;
			double v = c.confidence * (visited ? 0.3 : 1.0) * (c.linked ? 1.2 : 1.0);
			double d = Math.sqrt(sq(c.x - p.getX()) + sq(c.z - p.getZ()));
			out.add(new Lead(c.pos(), c.label, c.confidence, v / (1.0 + d / 300.0), false, visited));
		}
		for (AreaMemory.Area a : AreaMemory.INSTANCE.all()) {
			if (a.visited || !a.dim.equals(dim)) continue;
			boolean live = false;
			for (Cluster c : clusters) {
				if (sq(c.x - a.x) + sq(c.y - a.y) + sq(c.z - a.z) < 32 * 32) {
					live = true;
					break;
				}
			}
			if (live) continue; // already listed as a live area
			double d = Math.sqrt(sq(a.x - p.getX()) + sq(a.z - p.getZ()));
			double v = a.confidence * 0.8 * (a.starred ? 1.2 : 1.0) / (1.0 + d / 300.0);
			out.add(new Lead(new BlockPos(a.x, a.y, a.z), a.label, a.confidence, v, true, false));
		}
		out.sort(Comparator.comparingDouble((Lead l) -> -l.score()));
		return out.size() > 20 ? new ArrayList<>(out.subList(0, 20)) : out;
	}

	/** Locks the arrow onto a position (investigation mode), for "point me there" buttons. */
	public void lockOn(BlockPos pos) {
		lockedCenter = pos;
		Config.INSTANCE.investigationMode = true;
	}

	/** Toggles investigation lock on {@code pos}: unlocks if already locked onto the same spot, else locks onto it. */
	public boolean toggleLockOn(BlockPos pos) {
		if (Config.INSTANCE.investigationMode && pos != null && pos.equals(lockedCenter)) {
			lockedCenter = null;
			Config.INSTANCE.investigationMode = false;
			return false;
		}
		lockOn(pos);
		return true;
	}

	private void updatePortalMemory(LocalPlayer player) {
		for (ChunkData cd : state.chunks.values()) {
			for (BlockPos p : cd.portals) {
				double dx = p.getX() - player.getX(), dy = p.getY() - player.getY(), dz = p.getZ() - player.getZ();
				if (dx * dx + dy * dy + dz * dz < 24 * 24) discoveredPortals.add(portalKey(p));
			}
		}
	}

	private String portalKey(BlockPos p) {
		return dim + ":" + BlockPos.asLong(p.getX() >> 3, p.getY() >> 3, p.getZ() >> 3);
	}

	public Signal nearestSignal(LocalPlayer player) {
		Signal best = null;
		double bd = Double.MAX_VALUE;
		for (Signal s : allSignals) {
			if (s.fleeting()) continue; // dropped items / XP orbs are too transient to point at
			double d = sq(s.pos().getX() - player.getX()) + sq(s.pos().getY() - player.getY()) + sq(s.pos().getZ() - player.getZ());
			if (d < bd) {
				bd = d;
				best = s;
			}
		}
		return best;
	}

	public BlockPos nearestUndiscoveredPortal(LocalPlayer player) {
		if (!Config.INSTANCE.detectPortals) return null;
		BlockPos best = null;
		double bd = Double.MAX_VALUE;
		for (ChunkData cd : state.chunks.values()) {
			for (BlockPos p : cd.portals) {
				if (discoveredPortals.contains(portalKey(p))) continue;
				double d = sq(p.getX() - player.getX()) + sq(p.getY() - player.getY()) + sq(p.getZ() - player.getZ());
				if (d < bd) {
					bd = d;
					best = p;
				}
			}
		}
		return best;
	}

	public Cluster strongestCluster() {
		Cluster best = null;
		for (Cluster c : clusters) {
			if (best == null || c.confidence > best.confidence) best = c;
		}
		return best;
	}

	/** The detected area closest to the given spot within {@code maxDist} blocks (3D distance), or null. */
	public Cluster clusterNear(double x, double y, double z, double maxDist) {
		Cluster near = null;
		double bd = maxDist * maxDist;
		for (Cluster c : clusters) {
			double d = sq(c.x - x) + sq(c.y - y) + sq(c.z - z);
			if (d < bd) {
				bd = d;
				near = c;
			}
		}
		return near;
	}

	/** The detected area closest to the middle of your view (within about 20 degrees), otherwise the nearest one within 64 blocks. */
	public Cluster clusterInView(LocalPlayer player) {
		double[] f = Util.lookVector(player);
		Cluster best = null;
		double bestCos = Math.cos(Math.toRadians(20.0));
		for (Cluster c : clusters) {
			double dx = c.x - player.getX(), dy = c.y - player.getEyeY(), dz = c.z - player.getZ();
			double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (len < 1 || len > 160) continue;
			double cos = (dx * f[0] + dy * f[1] + dz * f[2]) / len;
			if (cos > bestCos) {
				bestCos = cos;
				best = c;
			}
		}
		// nothing in view: only fall back to an area you are standing in, never to one behind you
		return best != null ? best : clusterNear(player.getX(), player.getY(), player.getZ(), Math.max(16.0, Config.INSTANCE.clusterRadius));
	}

	/** What the HUD arrow currently points at, honoring investigation lock and the selected arrow mode. */
	public Target target(LocalPlayer player) {
		Config cfg = Config.INSTANCE;
		if (cfg.investigationMode && lockedCenter != null) {
			// the lock stays where it was set; the area found there may move a little as signals change, but the lock
			// itself never follows it, so it cannot wander off to a neighbouring area
			Cluster near = clusterNear(lockedCenter.getX(), lockedCenter.getY(), lockedCenter.getZ(), 32);
			if (near != null) return new Target(near.pos(), near.label + " " + near.confidence + "%");
			return new Target(lockedCenter, "Locked position (signal lost)");
		}
		return switch (cfg.arrowDefault.mode) {
			case NEAREST_SIGNAL -> {
				Signal s = nearestSignal(player);
				yield s == null ? null : new Target(s.pos(), Util.pretty(s.type()));
			}
			case STRONGEST_AREA -> {
				Cluster c = strongestCluster();
				yield c == null ? null : new Target(c.pos(), c.label + " " + c.confidence + "%");
			}
			case NEAREST_UNDISCOVERED_PORTAL -> {
				BlockPos p = nearestUndiscoveredPortal(player);
				yield p == null ? null : new Target(p, "Undiscovered portal");
			}
			case BEST_NEXT -> bestNext(player);
			case WORLD_EVENT -> {
				WorldEvent ev = lastWorldEvent();
				yield ev == null || ev.maybeHidden() || (ev.dim() != null && !ev.dim().equals(dim)) ? null : new Target(ev.pos(), ev.what());
			}
			case OLD_CHUNK_TRAIL -> {
				ChunkAges.Trail tr = oldChunkTrail(player);
				yield tr == null ? null : new Target(new BlockPos(tr.targetX() * 16 + 8, player.getBlockY(), tr.targetZ() * 16 + 8),
					(tr.line() ? "Old-chunk trail end" : "Old patch") + " (" + tr.size() + " chunks)");
			}
			case NEAREST_REMEMBERED -> {
				AreaMemory.Area a = AreaMemory.INSTANCE.nearestUnvisited(player, dim);
				yield a == null ? null : new Target(new BlockPos(a.x, a.y, a.z), a.label + " (remembered)");
			}
		};
	}

	public boolean toggleInvestigation(LocalPlayer player) {
		Config cfg = Config.INSTANCE;
		if (cfg.investigationMode) {
			cfg.investigationMode = false;
			lockedCenter = null;
			return true;
		}
		Target t = target(player);
		if (t == null) return false;
		lockedCenter = t.pos();
		cfg.investigationMode = true;
		return true;
	}

	/** Drops trail points older than the trail TTL and caps the list (called by the entity scan). */
	void pruneTrail(long now, Config cfg) {
		long trailTtl = cfg.trailTtlSeconds * 1000L;
		state.trail.removeIf(p -> now - p.time() > trailTtl);
		while (state.trail.size() > 300) state.trail.remove(0);
	}

	/** Adds a trail point, collapsing bursts (mob drops, farms, one kill) into a single point. */
	void addTrailPoint(BlockPos pos, long now, Config cfg) {
		if (!state.trail.isEmpty()) {
			int i = state.trail.size() - 1;
			Trail last = state.trail.get(i);
			double d = Math.sqrt(sq(pos.getX() - last.pos().getX()) + sq(pos.getZ() - last.pos().getZ()));
			if (d < Math.max(2.0, cfg.trailMinSpacing)) {
				state.trail.set(i, new Trail(last.pos(), now)); // same spot: just refresh the time
				return;
			}
		}
		state.trail.add(new Trail(pos, now));
	}

	/**
	 * Summary of a probable movement path, or null. A trail must be several well-spaced points, close together in time,
	 * long enough, roughly straight, and recent. Clusters of drops in one place (farms, fights) never qualify.
	 */
	public String trailSummary(LocalPlayer player) {
		return hudSummary.trailSummary(player);
	}
}
