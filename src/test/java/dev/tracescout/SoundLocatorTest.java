package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SoundLocatorTest {
	@Test
	void playersWeighMost() {
		assertEquals(0.8, Tracker.soundWeight("PLAYERS"), 1e-9);
	}

	@Test
	void blocksWeighNext() {
		assertEquals(0.6, Tracker.soundWeight("BLOCKS"), 1e-9);
	}

	@Test
	void theRestWeighLeast() {
		assertEquals(0.2, Tracker.soundWeight("HOSTILE"), 1e-9);
		assertEquals(0.2, Tracker.soundWeight("NEUTRAL"), 1e-9);
		assertEquals(0.2, Tracker.soundWeight("MASTER"), 1e-9);
		assertEquals(0.2, Tracker.soundWeight("VOICE"), 1e-9);
		assertEquals(0.2, Tracker.soundWeight(""), 1e-9);
	}
}
