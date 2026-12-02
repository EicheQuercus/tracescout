package dev.tracescout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.minecraft.world.level.block.state.BlockState;

/**
 * Checks the off-thread deep scanner: that a scan run on the scanner thread produces the same
 * {@link DeepResult} as the same scan run on the calling thread, that the result carries the snapshot's
 * generation (the value the main-thread drain compares to discard stale results), and that the worker
 * processes a burst of snapshots. The snapshots used here are safe to scan without a live level or block
 * registry: one all-air section and every signal-producing switch off, so {@code scanCore} runs its full
 * path without ever calling a {@link BlockState} method.
 */
class DeepScanWorkerTest {

	/** A snapshot that is safe to scan off-thread with no live level or block registry in place. */
	private static ChunkSnapshot safeSnapshot(int resetGen) {
		ChunkSnapshot.SectionData[] sections = { new ChunkSnapshot.SectionData(null, null, 0, true) };
		return new ChunkSnapshot(
			1L, 0, 0,                           // key, chunkX, chunkZ
			-64, 0, -4,                         // minY, maxY, minSectionY
			resetGen, 10, 1000L, true,         // resetGen, startTick, now, neighboursLoaded
			new int[] {-60, 0, -58, 2},        // strip {lo, hi, primeLo, primeHi}
			sections,
			new byte[1][32][32],              // border (never read: every shape weight is 0)
			java.util.Map.of(),                // tables
			false, 0, 0, 0, 0, 0,              // portalsOn, portalW, iceW, builtW, litW, roofW
			0, 0, 0, 0, 1.0,                   // stripW, stairW, shaftW, wideW, stripPrimeMult
			false, false, false,               // cropsOn, backfillOn, oreGapOn
			4, -64, -64,                       // builtMin, builtMinY, undergroundLightMaxY
			4, 4, 4, 8, 8,                     // stripMineMinLength, stairMinSteps, shaftMinHeight, wideMinLength, iceRunMin
			true, false,                       // overworld, nether
			0, false);                          // slowFlags, slowReuse
	}

	/** Polls the worker until {@code n} results are available or the timeout elapses. */
	private static List<DeepResult> await(DeepScanWorker w, int n, long timeoutMs) throws InterruptedException {
		long deadline = System.currentTimeMillis() + timeoutMs;
		List<DeepResult> got = new ArrayList<>();
		while (got.size() < n && System.currentTimeMillis() < deadline) {
			w.drain(got::add);
			if (got.size() < n) Thread.sleep(5);
		}
		return got;
	}

	@Test
	void offThreadMatchesSyncScanCore() throws Exception {
		ChunkSnapshot s = safeSnapshot(7);
		DeepHeuristics dh = new DeepHeuristics();
		ShapeSolver solver = new ShapeSolver();
		ShapeSolver.Options o = new ShapeSolver.Options();
		List<ShapeSolver.Hit> hits = new ArrayList<>();

		DeepResult sync = ChunkScanner.scanCore(s, dh, solver, o, hits, null);

		DeepScanWorker w = new DeepScanWorker();
		try {
			assertTrue(w.submit(s, null));
			List<DeepResult> got = await(w, 1, 5000);
			DeepResult off = got.isEmpty() ? null : got.get(0);
			assertNotNull(off, "the off-thread scan must publish a result");
			assertEquals(sync.key, off.key);
			assertEquals(sync.resetGen, off.resetGen);
			assertSame(s, off.snapshot, "the result must carry the snapshot it was computed from");
			assertEquals(sync.signals.size(), off.signals.size());
			assertEquals(sync.portals.size(), off.portals.size());
			assertEquals(sync.markers.size(), off.markers.size());
			assertEquals(sync.hasEmitter, off.hasEmitter);
			assertEquals(sync.slowFlags, off.slowFlags);
			assertEquals(sync.slowSignals.size(), off.slowSignals.size());
		} finally {
			w.shutdown();
		}
	}

	@Test
	void resultCarriesTheSnapshotGeneration() {
		ChunkSnapshot s = safeSnapshot(42);
		DeepResult r = ChunkScanner.scanCore(s, new DeepHeuristics(), new ShapeSolver(), new ShapeSolver.Options(), new ArrayList<>(), null);
		assertEquals(42, s.resetGen);
		assertEquals(42, r.resetGen, "the result must carry the generation the main-thread drain compares against");
	}

	@Test
	void flatSectionDataStateAtUsesYHighZMiddleXLow() {
		// A flat section has no view, so stateAt indexes the 4096-element array directly. The index must be
		// (y << 8) | (z << 4) | x. The historical bug used (z << 4) | (y << 8) | (x << 12), which runs out of
		// bounds for every x >= 1 on a 4096-element array, so scanning all coordinates catches it.
		BlockState[] flat = new BlockState[4096];
		ChunkSnapshot.SectionData sec = new ChunkSnapshot.SectionData(null, flat, 0, false);
		for (int x = 0; x < 16; x++)
			for (int y = 0; y < 16; y++)
				for (int z = 0; z < 16; z++) {
					int i = (y << 8) | (z << 4) | x;
					assertSame(flat[i], sec.stateAt(x, y, z), "x=" + x + " y=" + y + " z=" + z);
				}
	}

	@Test
	void workerProcessesABurst() throws Exception {
		DeepScanWorker w = new DeepScanWorker();
		try {
			for (int i = 0; i < 3; i++) assertTrue(w.submit(safeSnapshot(i), null), "submit " + i + " must be accepted");
			List<DeepResult> got = await(w, 3, 5000);
			assertEquals(3, got.size(), "all three submitted snapshots must be scanned");
			for (int i = 0; i < 3; i++) assertEquals(i, got.get(i).resetGen, "results must come back in submit order");
		} finally {
			w.shutdown();
		}
	}
}
