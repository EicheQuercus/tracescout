package dev.tracescout;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The tracker's per-dimension mutable state. {@link Tracker#reset()} replaces it wholesale, so no
 * dimension-specific state can leak across a dimension change or a new server.
 */
final class TrackerState {
	/** Generation this state was created in; bumped on every reset so in-flight scans can be told stale. */
	int resetGen = 0;
	int tickCount = 0;
	int graceUntil = 300;
	int lastPingTick = -10000;
	int lastRebuildTick = -10000;
	int builtData = -1;
	boolean forceRebuild = false;

	final Long2ObjectOpenHashMap<Tracker.ChunkData> chunks = new Long2ObjectOpenHashMap<>();
	final ArrayDeque<ChunkPos> queue = new ArrayDeque<>();
	final ArrayDeque<ChunkPos> deepQueue = new ArrayDeque<>();
	// chunks that need a (re)scan, by key; keeps the scan queue small without sweeping the whole square
	final LongOpenHashSet dueFast = new LongOpenHashSet();
	final LongOpenHashSet dueDeep = new LongOpenHashSet();
	// chunks whose off-thread deep scan is in flight; refillQueue must not re-queue them
	final LongOpenHashSet inFlightDeep = new LongOpenHashSet();
	/** The last structure zones and the fingerprint of what they were built from (see rebuildClusters). */
	StructureZones lastZones;
	long lastZonesKey;
	long[] lastZoneParts = new long[7];
	/** Marker sums per area middle from the last rebuild, and the marker fingerprint they belong to. */
	Map<List<Double>, double[]> nearCache = new HashMap<>();
	long nearCacheKey;
	/** Signal type ids and names for the combined points, kept between rebuilds so the chunk part of them stays
	 * comparable. */
	final Map<String, Integer> pointTypeIds = new HashMap<>();
	final List<String> pointTypeNames = new ArrayList<>();
	/** The chunk part of the combined points (see buildChunkPart), kept between rebuilds while its fingerprint is
	 * the same, so only the extra signals are re-added. */
	double[] chunkPtX, chunkPtY, chunkPtZ, chunkPtW, chunkPtCw;
	int[] chunkPtMult, chunkPtType;
	int chunkPtCount;
	long chunkPtFp;

	/** Structure starts from the world seed on the last rebuild (empty without a seed). */
	List<StructureZones.SeedStart> seedNow = List.of();
	/** All starts worked out on the last rebuild, trusted or not (for the seed's self-check). */
	List<StructureZones.SeedStart> seedAll = List.of();

	ChunkAges.Trail cachedTrail = null;
	double prevX = Double.NaN, prevZ = Double.NaN, velX = 0, velZ = 0;
	final List<Tracker.Trail> trail = new ArrayList<>();
	final List<Tracker.Placement> placements = new ArrayList<>();
	final List<Tracker.Sound> sounds = new ArrayList<>();
	long soundExpireAt = 0;
	boolean hadWarmCluster = false;
	List<Tracker.Cluster> pool = List.of();
	List<Tracker.Cluster> naturalPool = List.of();
	/**
	 * Spots that the last rebuild found inside a recognised structure and below the threshold, as {x, y, z, confidence
	 * before the structure reduction}. Remembered areas there were remembered by mistake (see AreaMemory#update).
	 */
	volatile List<double[]> explainedSpots = List.of();
	int lastPcx = Integer.MIN_VALUE, lastPcz = Integer.MIN_VALUE;

	final List<Tracker.Activity> activities = new ArrayList<>();
	/** When each activity line was last written to the log file, so a repeat within 10 seconds is not written again. */
	final Map<String, Long> activityLogged = new HashMap<>();
	/** Recent "watched area changed" reports, oldest first. */
	final List<Tracker.BaseWatch> baseWatches = new ArrayList<>();
	String cachedAgeLine = null;
	long ageLineAt = 0;
	List<Tracker.Link> links = List.of();
	List<Tracker.Lead> leadsCache = List.of();
	long leadsAt = 0;
}
