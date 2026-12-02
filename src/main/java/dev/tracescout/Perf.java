package dev.tracescout;

/**
 * Frame-rate tracking, the adaptive scan budget, the panic switch and a few counters for the debug screen.
 * Everything here is cheap and runs on the client thread.
 */
public final class Perf {
	private Perf() {}

	/** Panic switch: while true the mod is completely silent (no HUD, no scanning, no sounds, no messages). */
	public static volatile boolean stealth = false;

	public static volatile int fps = 0;
	public static double factor = 1.0;
	private static int frames = 0;
	private static long windowStart = System.nanoTime();
	private static long lastFrame = 0;

	// counters shown on the debug screen (per second unless noted)
	public static int chunksPerSecond = 0, deepPerSecond = 0;
	public static double msPerTick = 0;
	private static int chunkCount = 0, deepCount = 0;
	private static long nsAccum = 0;
	private static int tickAccum = 0;
	private static long lastSecond = System.nanoTime();
	public static volatile int errors = 0;
	public static volatile String lastError = "";

	// totals for this session
	public static int sessionAreas = 0, sessionPlacements = 0, sessionPlayers = 0;
	public static long sessionStart = System.currentTimeMillis();

	public static void resetSession() {
		sessionStart = System.currentTimeMillis();
		sessionAreas = 0;
		sessionPlacements = 0;
		sessionPlayers = 0;
		spikes = 0;
		lastSpike = "none yet";
		worstSpike = "none yet";
		worstNs = 0;
		java.util.Arrays.fill(zoneWhy, 0);
		errors = 0;
		lastError = "";
	}

	/** Called once per rendered frame (from the HUD element). */
	public static void frame() {
		long now = System.nanoTime();
		frames++;
		lastFrame = now;
		if (now - windowStart >= 1_000_000_000L) {
			fps = frames;
			frames = 0;
			windowStart = now;
		}
	}

	public static boolean fpsKnown() {
		return fps > 0 && System.nanoTime() - lastFrame < 2_000_000_000L;
	}

	// ---- spike finder: which part of the mod made a tick slow --------------------------------------------

	/**
	 * Parts of a tick that are timed. The first six add up to the tick (with "other" for the rest); the area rebuild's
	 * own steps (signals.. judging) are inside "area rebuild" and listed after it.
	 */
	public static final int SCAN = 0, SHAPES = 1, ENTITIES = 2, AREAS = 3, AFTER = 4, QUEUE = 5, SIGNALS = 6, GROUPING = 7, SEED = 8,
		ZONES = 9, MARKERS = 10, JUDGING = 11, HUD = 12;
	private static final String[] PART_NAMES = {"chunk scan", "structure shapes", "mob scan", "area rebuild", "memory and lists",
		"scan queue", "[signals", "grouping", "seed starts", "structure zones", "markers near areas", "judging]", "HUD drawing"};
	private static final int[] TICK_PARTS = {SCAN, SHAPES, ENTITIES, AREAS, AFTER, QUEUE};
	private static final int[] REBUILD_PARTS = {SIGNALS, GROUPING, SEED, ZONES, MARKERS, JUDGING};
	private static final long[] partNs = new long[PART_NAMES.length];
	/** A tick (or a HUD frame) this long counts as a spike. */
	public static final long SPIKE_NS = 5_000_000L;
	public static int spikes = 0;
	public static String lastSpike = "none yet";
	/** The worst spike so far this session, with what took the time. */
	public static String worstSpike = "none yet";
	private static long worstNs = 0;
	private static long lastSpikeLog = 0;

	public static void part(int i, long ns) {
		partNs[i] += ns;
	}

	/** Called at the end of each client tick with the whole tick's time: records a spike with what took it, then starts over. */
	public static void endTick(long tickNs) {
		if (tickNs >= SPIKE_NS) {
			long named = 0;
			for (int i : TICK_PARTS) named += partNs[i];
			noteSpike(tickNs, tickNs - named, TICK_PARTS, REBUILD_PARTS);
		}
		for (int i = 0; i < partNs.length; i++) if (i != HUD) partNs[i] = 0;
	}

	/** Called after each HUD frame with its drawing time. */
	public static void hudFrame(long ns) {
		if (ns >= SPIKE_NS) {
			partNs[HUD] = ns;
			noteSpike(ns, 0, new int[] {HUD}, new int[0]);
		}
		partNs[HUD] = 0;
	}

	/** The dimension the slow tick happened in, like " [the_nether]", so the log can tell the nether from the overworld. */
	private static String dimTag() {
		String d = Tracker.INSTANCE.dimension();
		return d == null || d.isEmpty() ? "" : " [" + d.replace("minecraft:", "") + "]";
	}

	private static void noteSpike(long total, long other, int[] parts, int[] subParts) {
		spikes++;
		StringBuilder sb = new StringBuilder(String.format(java.util.Locale.ROOT, "%.1f ms%s:", total / 1e6, dimTag()));
		for (int i : parts) {
			if (partNs[i] < 300_000L) continue; // under 0.3 ms: not worth naming
			sb.append(String.format(java.util.Locale.ROOT, " %s %.1f,", PART_NAMES[i], partNs[i] / 1e6));
			if (i == AREAS) {
				for (int j : subParts) sb.append(String.format(java.util.Locale.ROOT, " %s %.1f", PART_NAMES[j], partNs[j] / 1e6));
				sb.append(',');
			}
		}
		if (other >= 300_000L) sb.append(String.format(java.util.Locale.ROOT, " other %.1f,", other / 1e6));
		lastSpike = sb.charAt(sb.length() - 1) == ',' ? sb.substring(0, sb.length() - 1) : sb.toString();
		if (total > worstNs) {
			worstNs = total;
			worstSpike = lastSpike;
		}
		long now = System.currentTimeMillis();
		if (now - lastSpikeLog > 10_000) { // at most one line every 10 seconds
			lastSpikeLog = now;
			if (!stealth) TraceScoutClient.LOGGER.info("Trace Scout: slow tick {} ({} so far, worst {})", lastSpike, spikes, worstSpike);
		}
	}

	// ---- why the structure zones were built again --------------------------------------------------------

	private static final String[] ZONE_PARTS = {"structure blocks", "structure mobs", "seed starts", "shape matches",
		"signals in structures", "villagers", "mobs and frames"};
	private static final int[] zoneWhy = new int[ZONE_PARTS.length + 1];

	/** A zone rebuild because part {@code i} changed (-1: the settings or the dimension). */
	public static void zoneRebuilt(int i) {
		if (i < 0) i = ZONE_PARTS.length;
		if (i >= 0 && i < zoneWhy.length) zoneWhy[i]++;
	}

	/** "12: structure blocks 5, mobs and frames 7" for the Performance page. */
	public static String zoneRebuilds() {
		int total = 0;
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i <= ZONE_PARTS.length; i++) {
			if (zoneWhy[i] == 0) continue;
			total += zoneWhy[i];
			sb.append(sb.length() == 0 ? "" : ", ").append(i < ZONE_PARTS.length ? ZONE_PARTS[i] : "settings").append(' ').append(zoneWhy[i]);
		}
		return total == 0 ? "none" : sb.toString();
	}

	/** Milliseconds per second spent comparing structure pieces, for the Performance page. */
	public static double templateMsPerSecond = 0;
	private static long templateNs = 0, templateWindow = System.nanoTime();

	public static void recordTemplates(long ns) {
		templateNs += ns;
		long now = System.nanoTime();
		if (now - templateWindow >= 1_000_000_000L) {
			templateMsPerSecond = templateNs / 1_000_000.0;
			templateNs = 0;
			templateWindow = now;
		}
	}

	/** Called every client tick with the time the scan took. */
	public static void recordTick(long scanNanos, int chunks, int deep, Config cfg) {
		nsAccum += scanNanos;
		tickAccum++;
		chunkCount += chunks;
		deepCount += deep;
		long now = System.nanoTime();
		if (now - lastSecond >= 1_000_000_000L) {
			chunksPerSecond = chunkCount;
			deepPerSecond = deepCount;
			msPerTick = tickAccum == 0 ? 0 : nsAccum / 1_000_000.0 / tickAccum;
			chunkCount = 0;
			deepCount = 0;
			nsAccum = 0;
			tickAccum = 0;
			lastSecond = now;
			adapt(cfg);
		}
	}

	private static void adapt(Config cfg) {
		if (!cfg.adaptiveBudget || !fpsKnown()) {
			factor = 1.0;
			return;
		}
		if (fps < cfg.fpsFloor) factor = Math.max(0.2, factor * 0.7);
		else if (fps > cfg.fpsFloor + 10) factor = Math.min(1.0, factor * 1.15 + 0.02);
	}

	public static double budgetMs(Config cfg) {
		return Math.max(0.25, cfg.scanBudgetMs * factor);
	}

	public static synchronized void error(String where, Throwable t) {
		errors++;
		lastError = where + ": " + t;
		if (errors <= 10 || errors % 200 == 0) TraceScoutClient.LOGGER.warn("Trace Scout error in " + where + " (#" + errors + ")", t);
	}
}
