package dev.tracescout;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sighting trails the chunk map draws as faint arrows between consecutive sightings. */
class SightingsTest {
	private static Sightings.Sighting s(String name, int x, int z, long t) {
		return new Sightings.Sighting(name, new BlockPos(x, 64, z), "minecraft:overworld", t, "");
	}

	@Test
	void aTrailGetsItsFirstSightingASecondLaterAndOnARealMove() {
		long now = 1_000_000L;
		BlockPos a = new BlockPos(10, 64, 10), b = new BlockPos(12, 64, 10);
		assertTrue(Sightings.historyStep(null, 0, now, a));
		Sightings.Sighting prev = s("Bob", 10, 10, now);
		assertFalse(Sightings.historyStep(prev, now, now + 500, a)); // same spot, under a second
		assertTrue(Sightings.historyStep(prev, now, now + 1000, a)); // a second passed
		assertTrue(Sightings.historyStep(prev, now, now + 500, b)); // moved two blocks
	}

	@Test
	void onlyTrailsInThisDimensionWithinTheTtlAreDrawn() {
		long now = 10_000_000L;
		Map<UUID, List<Sightings.Sighting>> history = new HashMap<>();
		history.put(UUID.randomUUID(), List.of(s("Bob", 0, 0, now - 3000), s("Bob", 5, 0, now - 1000)));
		history.put(UUID.randomUUID(), List.of(s("Eve", 0, 0, now - 30_000), s("Eve", 9, 9, now - 20_000))); // all older than the TTL
		history.put(UUID.randomUUID(), List.of(s("Kim", 1, 1, now - 5000))); // one point only: no arrow
		List<List<Sightings.Sighting>> trails = Sightings.filterTrails(history, "minecraft:overworld", now, 10_000L, List.of());
		assertEquals(1, trails.size());
		assertEquals(2, trails.get(0).size());
		assertEquals("Bob", trails.get(0).get(0).name());
	}

	@Test
	void aFriendsTrailIsNotDrawn() {
		long now = 10_000_000L;
		Map<UUID, List<Sightings.Sighting>> history = new HashMap<>();
		history.put(UUID.randomUUID(), List.of(s("Bob", 0, 0, now - 3000), s("Bob", 5, 0, now - 1000)));
		assertTrue(Sightings.filterTrails(history, "minecraft:overworld", now, 10_000L, List.of("bob")).isEmpty());
	}

	@Test
	void emptyHistoryEntriesAreIgnored() {
		long now = 10_000_000L;
		Map<UUID, List<Sightings.Sighting>> history = new HashMap<>();
		history.put(UUID.randomUUID(), List.of());
		assertTrue(Sightings.filterTrails(history, "minecraft:overworld", now, 10_000L, List.of()).isEmpty());
	}
}
