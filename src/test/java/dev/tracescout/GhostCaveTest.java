package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GhostCaveTest {
	@Test
	void stoneFamilyCounts() {
		assertTrue(Tracker.isGhostRock("stone"));
		assertTrue(Tracker.isGhostRock("cobblestone"));
		assertTrue(Tracker.isGhostRock("deepslate"));
		assertTrue(Tracker.isGhostRock("stone_bricks"));
	}

	@Test
	void otherBlocksDoNotCount() {
		assertFalse(Tracker.isGhostRock("dirt"));
		assertFalse(Tracker.isGhostRock("sandstone"));
		assertFalse(Tracker.isGhostRock("granite"));
		assertFalse(Tracker.isGhostRock("diorite"));
		assertFalse(Tracker.isGhostRock("smooth_stone"));
		assertFalse(Tracker.isGhostRock("cobbled_deepslate"));
		assertFalse(Tracker.isGhostRock("deepslate_bricks"));
		assertFalse(Tracker.isGhostRock(""));
	}
}
