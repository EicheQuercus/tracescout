package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CropFarmTest {
	@Test
	void noCropsIsNoFarm() {
		assertEquals(0.0, Tracker.cropFarmWeight(0));
	}

	@Test
	void belowTheThresholdIsNoFarm() {
		assertEquals(0.0, Tracker.cropFarmWeight(5));
	}

	@Test
	void atTheThresholdTheWeightStarts() {
		assertEquals(0.9, Tracker.cropFarmWeight(6), 0.0001);
	}

	@Test
	void aBigFarmCapsAtOne() {
		assertEquals(1.0, Tracker.cropFarmWeight(40));
	}

	@Test
	void netherWartIsMatureOnlyAtAgeThree() {
		assertFalse(Tracker.isMatureAge("nether_wart", 0));
		assertFalse(Tracker.isMatureAge("nether_wart", 1));
		assertFalse(Tracker.isMatureAge("nether_wart", 2));
		assertTrue(Tracker.isMatureAge("nether_wart", 3));
	}

	@Test
	void cocoaIsMatureOnlyAtAgeTwo() {
		assertFalse(Tracker.isMatureAge("cocoa", 0));
		assertFalse(Tracker.isMatureAge("cocoa", 1));
		assertTrue(Tracker.isMatureAge("cocoa", 2));
	}

	@Test
	void otherCropsAreNeverMatureByAge() {
		assertFalse(Tracker.isMatureAge("kelp", 2));
		assertFalse(Tracker.isMatureAge("kelp", 3));
	}
}
