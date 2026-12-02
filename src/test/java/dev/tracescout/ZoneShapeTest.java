package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ZoneShapeTest {
	private static Set<Long> chunks(int[][] cs) {
		Set<Long> s = new HashSet<>();
		for (int[] c : cs) s.add(StructureZones.key(c[0], c[1]));
		return s;
	}

	@Test
	void aSquareOfFourChunksHasEightOutlineSidesAndTwoRows() {
		ZoneShape s = ZoneShape.of(chunks(new int[][] {{0, 0}, {1, 0}, {0, 1}, {1, 1}}));
		assertEquals(8 * 4, s.edges.length, "2 sides on each of the 4 edges of the square, none inside");
		assertEquals(2 * 3, s.tint.length, "one rectangle per row");
		assertEquals(1.0, s.midX, 1e-9);
		assertEquals(1.0, s.midZ, 1e-9);
	}

	@Test
	void anLShapeAndNegativeChunksWork() {
		// (-2,-1) (-1,-1) and (-1,0): an L of 3 chunks, outline 8 sides
		ZoneShape s = ZoneShape.of(chunks(new int[][] {{-2, -1}, {-1, -1}, {-1, 0}}));
		assertEquals(8 * 4, s.edges.length);
		assertEquals(2 * 3, s.tint.length);
		assertEquals(-2, s.tint[0], "first row starts at x -2");
		assertEquals(2, s.tint[2], "and is 2 chunks long");
	}

	@Test
	void separateChunksAreSeparateRuns() {
		ZoneShape s = ZoneShape.of(chunks(new int[][] {{0, 0}, {2, 0}}));
		assertEquals(2 * 3, s.tint.length, "a gap in the row splits it");
		assertEquals(8 * 4, s.edges.length, "4 sides each");
	}
}
