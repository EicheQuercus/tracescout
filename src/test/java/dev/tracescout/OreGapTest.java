package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class OreGapTest {
	@Test
	void rockJustBelowTheThresholdIsNotMinedOut() {
		// 199 stone blocks: not enough rock to be sure it is not a cave
		assertEquals(0.0, Tracker.oreGapWeight(0, 199));
	}

	@Test
	void rockAtTheThresholdWithNoOreIsMinedOut() {
		assertEquals(0.6, Tracker.oreGapWeight(0, 200));
	}

	@Test
	void aLotOfRockWithNoOreIsMinedOut() {
		assertEquals(0.6, Tracker.oreGapWeight(0, 500));
	}

	@Test
	void anyOreLeftIsNotMinedOut() {
		// a single ore block means the chunk has not been dug through
		assertEquals(0.0, Tracker.oreGapWeight(1, 500));
	}
}
