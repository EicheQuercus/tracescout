package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackfillTest {
	private static boolean[] line(int... stones) {
		boolean[] line = new boolean[16];
		for (int i : stones) line[i] = true;
		return line;
	}

	@Test
	void aShortRunIsIgnored() {
		// seven stones: below the 8-stone threshold
		assertEquals(0, Tracker.stoneRun(line(4, 5, 6, 7, 8, 9, 10)).length);
	}

	@Test
	void anExactEightRunCounts() {
		int[] runs = Tracker.stoneRun(line(0, 1, 2, 3, 4, 5, 6, 7));
		assertEquals(2, runs.length);
		assertEquals(0, runs[0]);
		assertEquals(8, runs[1]);
	}

	@Test
	void aNineRunCounts() {
		int[] runs = Tracker.stoneRun(line(0, 1, 2, 3, 4, 5, 6, 7, 8));
		assertEquals(2, runs.length);
		assertEquals(0, runs[0]);
		assertEquals(9, runs[1]);
	}

	@Test
	void aBrokenRunIsNotCounted() {
		// two runs of four, split by two gaps: neither reaches 8
		assertEquals(0, Tracker.stoneRun(line(0, 1, 2, 3, 6, 7, 8, 9)).length);
	}

	@Test
	void bothAxesShareTheRowFinder() {
		// a run sitting in the middle of a row is found the same way whether the row runs along X or Z
		int[] runs = Tracker.stoneRun(line(4, 5, 6, 7, 8, 9, 10, 11));
		assertEquals(2, runs.length);
		assertEquals(4, runs[0]);
		assertEquals(8, runs[1]);
	}

	private static boolean[][][] allDeepslate() {
		boolean[][][] d = new boolean[16][16][16];
		for (int y = 0; y < 16; y++)
			for (int z = 0; z < 16; z++)
				java.util.Arrays.fill(d[y][z], true);
		return d;
	}

	@Test
	void aStoneTunnelAlongXInDeepslateCounts() {
		boolean[][][] d = allDeepslate();
		for (int x = 0; x < 16; x++) d[8][8][x] = false; // the stone tunnel itself
		assertTrue(Tracker.isRunBoundedByDeepslate(d, 8, 8, 0, 16, true));
	}

	@Test
	void aStoneTunnelAlongZInDeepslateCounts() {
		boolean[][][] d = allDeepslate();
		for (int z = 0; z < 16; z++) d[8][z][8] = false; // the stone tunnel itself
		assertTrue(Tracker.isRunBoundedByDeepslate(d, 8, 8, 0, 16, false));
	}

	@Test
	void solidStoneWithNoDeepslateIsRejected() {
		boolean[][][] d = new boolean[16][16][16]; // no deepslate anywhere
		assertFalse(Tracker.isRunBoundedByDeepslate(d, 8, 8, 0, 8, true));
	}

	@Test
	void aRunAtTheSectionEdgeCountsWithInBoundsDeepslate() {
		boolean[][][] d = new boolean[16][16][16];
		for (int x = 0; x < 16; x++) {
			d[0][1][x] = true; // wall at z = 1 (z = -1 is out of bounds)
			d[1][0][x] = true; // ceiling at y = 1 (y = -1 is out of bounds)
		}
		assertTrue(Tracker.isRunBoundedByDeepslate(d, 0, 0, 0, 8, true));
	}

	@Test
	void twoRunsAreBothFound() {
		boolean[] line = new boolean[20];
		for (int i = 0; i < 8; i++) line[i] = true;   // 0..7
		for (int i = 9; i < 17; i++) line[i] = true; // 9..16
		int[] runs = Tracker.stoneRun(line);
		assertEquals(4, runs.length);
		assertEquals(0, runs[0]);
		assertEquals(8, runs[1]);
		assertEquals(9, runs[2]);
		assertEquals(8, runs[3]);
	}
}
