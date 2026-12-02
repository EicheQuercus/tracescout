package dev.tracescout;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-dimension, per-chunk recency of *any* block change, independent of block type. TraceScout signals specific
 * block types; "this chunk is being worked right now" catches construction with unweighted blocks, which the
 * block-type signals miss.
 *
 * <p>Each chunk keeps the last time a block changed and how many times it changed in the current minute (capped, so
 * one busy chunk cannot drown out the rest). {@link #heat} turns the last-change time into a 0..1 value that decays
 * exponentially over ~300 s: a chunk being worked is hot, and cools to ~0 within a few minutes of going quiet.
 *
 * <p>Only time math and plain maps are used here, so it can be tested on its own.
 */
public final class ChunkActivity {
	/** How fast heat decays: ~300 s to drop to 1/e. */
	static final double DECAY_SECONDS = 300.0;
	/** The most block changes one chunk counts in a minute (intensity cap). */
	static final int CAP_PER_MINUTE = 30;
	/** A chunk whose last change is this old is dropped on purge (its heat is then < ~0.14). */
	static final long COLD_MS = 10 * 60 * 1000L;
	/** Purge runs at most this often, so a busy stream of updates does not scan the map every time. */
	static final long PURGE_EVERY_MS = 60 * 1000L;

	/** One chunk: when a block last changed, the minute it was counted in, and how many times that minute. */
	static final class Entry {
		long lastTime;
		long minute;
		int count;
	}

	private final Map<String, Map<Long, Entry>> byDim = new HashMap<>();
	private long lastPurge;

	/** A block changed in this chunk of this dimension at {@code now} (ms). */
	public void record(String dim, int cx, int cz, long now) {
		maybePurge(now);
		Map<Long, Entry> chunks = byDim.computeIfAbsent(dim, k -> new HashMap<>());
		long key = Util.key(cx, cz);
		Entry e = chunks.get(key);
		if (e == null) {
			e = new Entry();
			chunks.put(key, e);
		}
		long minute = now / 60_000L;
		if (e.minute != minute) {
			e.minute = minute;
			e.count = 0;
		}
		if (e.count < CAP_PER_MINUTE) e.count++;
		e.lastTime = now;
	}

	/**
	 * How hot this chunk is right now: 1 if a block changed just now, decaying exponentially to ~0 over ~300 s of
	 * silence. 0 for a chunk that has never been recorded.
	 */
	public double heat(String dim, int cx, int cz, long now) {
		Map<Long, Entry> chunks = byDim.get(dim);
		if (chunks == null) return 0.0;
		Entry e = chunks.get(Util.key(cx, cz));
		if (e == null) return 0.0;
		double dt = (now - e.lastTime) / 1000.0;
		if (dt < 0) dt = 0;
		return Math.exp(-dt / DECAY_SECONDS);
	}

	/** How many times a block changed in this chunk in its current minute (capped at {@link #CAP_PER_MINUTE}). */
	public int count(String dim, int cx, int cz, long now) {
		Map<Long, Entry> chunks = byDim.get(dim);
		if (chunks == null) return 0;
		Entry e = chunks.get(Util.key(cx, cz));
		if (e == null || e.minute != now / 60_000L) return 0;
		return e.count;
	}

	/** Drop chunks of this dimension whose last change is more than {@link #COLD_MS} ago. */
	public void purge(String dim, long now) {
		Map<Long, Entry> chunks = byDim.get(dim);
		if (chunks == null) return;
		chunks.values().removeIf(e -> now - e.lastTime > COLD_MS);
	}

	/** Forget a dimension entirely (when leaving it). */
	public void clear(String dim) {
		byDim.remove(dim);
	}

	/** Forget every dimension (on joining a server or changing dimension). */
	public void clearAll() {
		byDim.clear();
		lastPurge = 0;
	}

	/** Throttled drop of cold chunks across every dimension, so the map does not grow without bound. */
	private void maybePurge(long now) {
		if (now - lastPurge < PURGE_EVERY_MS) return;
		lastPurge = now;
		for (Map<Long, Entry> chunks : byDim.values()) {
			chunks.values().removeIf(e -> now - e.lastTime > COLD_MS);
		}
	}
}
