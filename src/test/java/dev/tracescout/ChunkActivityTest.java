package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkActivityTest {
	@Test
	void aFreshChunkIsFullyHot() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 0L);
		assertEquals(1.0, a.heat("overworld", 3, -2, 0L), 1e-9);
	}

	@Test
	void heatDecaysOverTime() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 0L);
		double early = a.heat("overworld", 3, -2, 60_000L);  // 1 min
		double late = a.heat("overworld", 3, -2, 300_000L); // 5 min
		assertTrue(early > late);
		assertTrue(late > 0.0);
	}

	@Test
	void aChunkThatWasNeverTouchedIsCold() {
		ChunkActivity a = new ChunkActivity();
		assertEquals(0.0, a.heat("overworld", 9, 9, 1000L), 1e-9);
	}

	@Test
	void heatIsPerDimension() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 0L);
		assertEquals(1.0, a.heat("overworld", 3, -2, 0L), 1e-9);
		assertEquals(0.0, a.heat("nether", 3, -2, 0L), 1e-9);
	}

	@Test
	void countsAreCappedPerMinute() {
		ChunkActivity a = new ChunkActivity();
		for (int i = 0; i < 100; i++) a.record("overworld", 3, -2, 1_000L + i);
		assertEquals(ChunkActivity.CAP_PER_MINUTE, a.count("overworld", 3, -2, 1_000L));
	}

	@Test
	void aCountResetsOnANewMinute() {
		ChunkActivity a = new ChunkActivity();
		for (int i = 0; i < 100; i++) a.record("overworld", 3, -2, 1_000L + i);
		a.record("overworld", 3, -2, 61_000L); // the next minute
		assertEquals(1, a.count("overworld", 3, -2, 61_000L));
	}

	@Test
	void countReadsNothingFromAnEarlierMinute() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 1_000L);
		a.record("overworld", 3, -2, 2_000L);
		assertEquals(2, a.count("overworld", 3, -2, 3_000L));
		assertEquals(0, a.count("overworld", 3, -2, 61_000L), "stale count from an earlier minute");
	}

	@Test
	void purgeDropsColdChunks() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 0L);
		a.record("overworld", 4, -2, 0L);
		a.purge("overworld", ChunkActivity.COLD_MS + 1);
		assertEquals(0.0, a.heat("overworld", 3, -2, ChunkActivity.COLD_MS + 1), 1e-9);
		assertEquals(0.0, a.heat("overworld", 4, -2, ChunkActivity.COLD_MS + 1), 1e-9);
	}

	@Test
	void aRecentChunkSurvivesPurge() {
		ChunkActivity a = new ChunkActivity();
		a.record("overworld", 3, -2, 1000L);
		a.purge("overworld", 1000L + ChunkActivity.COLD_MS / 2);
		assertTrue(a.heat("overworld", 3, -2, 1000L + ChunkActivity.COLD_MS / 2) > 0.0);
	}
}
