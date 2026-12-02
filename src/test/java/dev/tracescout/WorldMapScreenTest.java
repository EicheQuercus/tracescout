package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The chunk map's time-range slider: its window and label. */
class WorldMapScreenTest {
	@Test
	void theLeftEndShowsEverythingAndTheRightEndSixHours() {
		assertEquals(0, WorldMapScreen.timeWindow(0));
		assertEquals(0, WorldMapScreen.timeWindow(0.01));
		assertEquals(21_600_000L, WorldMapScreen.timeWindow(1.0));
	}

	@Test
	void theWindowGrowsLogarithmically() {
		assertTrue(WorldMapScreen.timeWindow(0.2) < WorldMapScreen.timeWindow(0.5));
		assertTrue(WorldMapScreen.timeWindow(0.5) < WorldMapScreen.timeWindow(0.9));
		// the middle of the slider is about the geometric mean of 10 s and 6 h
		assertEquals(10_000L * Math.sqrt(2160.0), WorldMapScreen.timeWindow(0.51), 1_000.0);
	}

	@Test
	void theLabels() {
		assertEquals("All", WorldMapScreen.timeLabel(0));
		assertEquals("6 h", WorldMapScreen.timeLabel(1.0));
		assertTrue(WorldMapScreen.timeLabel(0.5).matches("\\d+ min"));
	}
}
