package dev.tracescout;

import java.util.List;

import net.minecraft.core.BlockPos;

/**
 * Immutable output of one off-thread deep scan. It carries the block-derived signals
 * (roof, backfill, ore gap, crops, built blocks, portals, markers, ice highways, shapes) plus
 * the side outputs. The main thread adds the light-based and structure-anchor signals before
 * applying it, so a result is only ever assembled and consumed on the main thread.
 */
final class DeepResult {
	/** The snapshot this result was computed from, so the main thread can finish it (light + anchors). */
	final ChunkSnapshot snapshot;
	final long key;
	final int resetGen;
	final List<Tracker.Signal> signals;
	final List<BlockPos> portals;
	final List<Tracker.Marker> markers;
	final boolean hasEmitter;
	final int slowFlags;
	final List<Tracker.Signal> slowSignals;

		DeepResult(ChunkSnapshot snapshot, long key, int resetGen, List<Tracker.Signal> signals,
		           List<BlockPos> portals, List<Tracker.Marker> markers, boolean hasEmitter,
	           int slowFlags, List<Tracker.Signal> slowSignals) {
		this.snapshot = snapshot;
		this.key = key;
		this.resetGen = resetGen;
		this.signals = signals;
		this.portals = portals;
		this.markers = markers;
		this.hasEmitter = hasEmitter;
		this.slowFlags = slowFlags;
		this.slowSignals = slowSignals;
	}
}
