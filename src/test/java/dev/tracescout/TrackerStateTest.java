package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackerStateTest {
	@Test
	void aFreshStateStartsEmpty() {
		TrackerState s = new TrackerState();
		assertTrue(s.chunks.isEmpty());
		assertTrue(s.queue.isEmpty());
		assertTrue(s.deepQueue.isEmpty());
		assertTrue(s.dueFast.isEmpty());
		assertTrue(s.dueDeep.isEmpty());
		assertTrue(s.pointTypeIds.isEmpty());
		assertTrue(s.pointTypeNames.isEmpty());
		assertTrue(s.activities.isEmpty());
		assertTrue(s.activityLogged.isEmpty());
		assertTrue(s.sounds.isEmpty());
		assertTrue(s.trail.isEmpty());
		assertTrue(s.placements.isEmpty());
		assertTrue(s.pool.isEmpty());
		assertTrue(s.naturalPool.isEmpty());
		assertTrue(s.explainedSpots.isEmpty());
		assertTrue(s.seedNow.isEmpty());
		assertTrue(s.seedAll.isEmpty());
		assertTrue(s.links.isEmpty());
		assertTrue(s.leadsCache.isEmpty());
	}

	@Test
	void aFreshStateStartsWithTheExpectedSentinels() {
		TrackerState s = new TrackerState();
		assertEquals(0, s.tickCount);
		assertEquals(300, s.graceUntil);
		assertEquals(-10000, s.lastPingTick);
		assertEquals(-10000, s.lastRebuildTick);
		assertEquals(-1, s.builtData);
		assertFalse(s.forceRebuild);
		assertFalse(s.hadWarmCluster);
		assertEquals(0, s.soundExpireAt);
		assertEquals(0, s.leadsAt);
		assertEquals(0, s.ageLineAt);
		assertEquals(0, s.nearCacheKey);
		assertEquals(0, s.chunkPtCount);
		assertEquals(0, s.chunkPtFp);
		assertEquals(Integer.MIN_VALUE, s.lastPcx);
		assertEquals(Integer.MIN_VALUE, s.lastPcz);
		assertTrue(Double.isNaN(s.prevX));
		assertTrue(Double.isNaN(s.prevZ));
		assertEquals(0.0, s.velX);
		assertEquals(0.0, s.velZ);
		assertEquals(7, s.lastZoneParts.length);
		assertNotNull(s.lastZoneParts);
	}

	@Test
	void replacingTheStateForgetsEverything() {
		TrackerState s = new TrackerState();
		s.tickCount = 42;
		s.forceRebuild = true;
		s.graceUntil = 7;
		TrackerState fresh = new TrackerState();
		assertEquals(0, fresh.tickCount);
		assertFalse(fresh.forceRebuild);
		assertEquals(300, fresh.graceUntil);
	}
}
