package dev.tracescout;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MutesTest {
	@AfterEach
	void tearDown() {
		Mutes.INSTANCE.clear();
	}

	@Test
	void containsOnlyMatchesWithinRadiusAndHeight() {
		Mutes.INSTANCE.add("minecraft:overworld", 100, 70, 100, 40, "test", false);
		assertTrue(Mutes.INSTANCE.contains("minecraft:overworld", 100, 70, 100));
		assertTrue(Mutes.INSTANCE.contains("minecraft:overworld", 110, 100, 100));
		assertFalse(Mutes.INSTANCE.contains("minecraft:overworld", 100, 70, 200));
		assertFalse(Mutes.INSTANCE.contains("minecraft:overworld", 100, 200, 100));
	}

	@Test
	void containsDistinguishesSurfaceAndDeepMutesAtSameXZ() {
		Mutes.INSTANCE.add("minecraft:overworld", 100, 70, 100, 40, "surface", false);
		assertTrue(Mutes.INSTANCE.contains("minecraft:overworld", 100, 70, 100));
		assertFalse(Mutes.INSTANCE.contains("minecraft:overworld", 100, -40, 100));
	}

	@Test
	void addDoesNotSwallowDeeplySeparatedSpots() {
		assertTrue(Mutes.INSTANCE.add("minecraft:overworld", 100, 70, 100, 40, "surface", false));
		assertTrue(Mutes.INSTANCE.add("minecraft:overworld", 100, -40, 100, 40, "deep", false));
		assertFalse(Mutes.INSTANCE.add("minecraft:overworld", 102, 72, 102, 40, "dup", true));
		assertEquals(2, Mutes.INSTANCE.all().size());
	}
}
