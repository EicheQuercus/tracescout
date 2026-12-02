package dev.tracescout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Runs heavy deep scans on a single background thread so they do not stall the main thread
 *. It receives immutable {@link ChunkSnapshot}s and publishes immutable
 * {@link DeepResult}s to a queue that the main thread drains. The worker owns its own
 * {@link ShapeSolver} and {@link DeepHeuristics} so it never shares mutable scan state with the
 * main thread.
 */
final class DeepScanWorker {
	/** How many snapshots may wait for the worker before a new one is deferred to the next tick. */
	static final int MAX_QUEUE = 8;

	private final ThreadPoolExecutor executor;
	private final ConcurrentLinkedQueue<DeepResult> results = new ConcurrentLinkedQueue<>();
	private final DeepHeuristics heuristics = new DeepHeuristics();
	private final ShapeSolver solver = new ShapeSolver();
	private final ShapeSolver.Options shapeOptions = new ShapeSolver.Options();
	private final List<ShapeSolver.Hit> hitBuffer = new ArrayList<>();

	DeepScanWorker() {
		this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
				new ArrayBlockingQueue<>(MAX_QUEUE),
				r -> {
					Thread t = new Thread(r, "Trace Scout scanner");
					t.setDaemon(true);
					return t;
				},
				new ThreadPoolExecutor.DiscardPolicy());
	}

	/**
	 * Submits a snapshot for an off-thread scan. Returns false when the queue is full, in which
	 * case the chunk should stay in the due set and be retried next tick.
	 */
	boolean submit(ChunkSnapshot s, java.util.List<Tracker.Signal> slowIn) {
		if (executor.getQueue().size() >= MAX_QUEUE) return false;
		executor.execute(() -> {
			try {
				results.add(ChunkScanner.scanCore(s, heuristics, solver, shapeOptions, hitBuffer, slowIn));
			} catch (Throwable e) {
				Perf.error("deepscan-worker", e);
				// publish a failed sentinel so the main thread always clears inFlightDeep for this chunk
				results.add(new DeepResult(s, s.key, s.resetGen, null, null, null, false, 0, null));
			}
		});
		return true;
	}

	/** Drains all completed results (main thread only). */
	void drain(java.util.function.Consumer<DeepResult> out) {
		DeepResult r;
		while ((r = results.poll()) != null) out.accept(r);
	}

	void shutdown() {
		executor.shutdown();
	}
}
