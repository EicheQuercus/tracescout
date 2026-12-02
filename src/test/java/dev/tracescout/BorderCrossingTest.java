package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BorderCrossingTest {
	@Test
	void oneChunkStepsAreBorderCrossings() {
		assertTrue(Tracker.borderCrossing(5, 5, 6, 5));
		assertTrue(Tracker.borderCrossing(5, 5, 4, 5));
		assertTrue(Tracker.borderCrossing(5, 5, 5, 6));
		assertTrue(Tracker.borderCrossing(5, 5, 5, 4));
		assertTrue(Tracker.borderCrossing(5, 5, 6, 6)); // a diagonal step is still one chunk each way
	}

	@Test
	void bigMovesAndStalePositionsAreNot() {
		assertFalse(Tracker.borderCrossing(5, 5, 7, 5)); // two chunks in one axis
		assertFalse(Tracker.borderCrossing(5, 5, 6, 7)); // two in the other
		assertFalse(Tracker.borderCrossing(Integer.MIN_VALUE, Integer.MIN_VALUE, 100, -40)); // after a world change
		assertFalse(Tracker.borderCrossing(Integer.MIN_VALUE, Integer.MIN_VALUE, 0, 0));
	}
}
