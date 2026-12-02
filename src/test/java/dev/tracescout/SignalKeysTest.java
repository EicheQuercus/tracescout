package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignalKeysTest {
	@Test
	void seaLanternIsNotALightBlock() {
		assertFalse(SignalKeys.isLightBlock("sea_lantern"));
		assertEquals("minecraft:sea_lantern", SignalKeys.groupKey("minecraft:sea_lantern"));
	}

	@Test
	void lanternsAreGroupedAsUndergroundLight() {
		assertEquals("tracescout:underground_light", SignalKeys.groupKey("minecraft:lantern"));
		assertEquals("tracescout:underground_light", SignalKeys.groupKey("minecraft:soul_lantern"));
		assertEquals("tracescout:underground_light", SignalKeys.groupKey("minecraft:copper_lantern"));
		assertEquals("tracescout:underground_light", SignalKeys.groupKey("minecraft:waxed_copper_lantern"));
	}

	@Test
	void waxedCopperIsStillGroupedAsWaxedCopper() {
		assertEquals("minecraft:waxed_copper", SignalKeys.groupKey("minecraft:waxed_copper_block"));
		assertEquals("minecraft:waxed_copper", SignalKeys.groupKey("minecraft:waxed_copper_grate"));
	}

	@Test
	void otherLightSourcesAreUntouched() {
		assertTrue(SignalKeys.isLightBlock("torch"));
		assertTrue(SignalKeys.isLightBlock("redstone_lamp"));
		assertTrue(SignalKeys.isLightBlock("campfire"));
		assertFalse(SignalKeys.isLightBlock("glowstone"));
	}

	@Test
	void damagedAnvilsAndOxidizedLightningRodsGroupWithBaseBlock() {
		assertEquals("minecraft:anvil", SignalKeys.groupKey("minecraft:chipped_anvil"));
		assertEquals("minecraft:anvil", SignalKeys.groupKey("minecraft:damaged_anvil"));
		assertEquals("minecraft:lightning_rod", SignalKeys.groupKey("minecraft:exposed_lightning_rod"));
		assertEquals("minecraft:lightning_rod", SignalKeys.groupKey("minecraft:weathered_lightning_rod"));
		assertEquals("minecraft:lightning_rod", SignalKeys.groupKey("minecraft:oxidized_lightning_rod"));
		assertEquals("minecraft:lightning_rod", SignalKeys.groupKey("minecraft:waxed_lightning_rod"));
		assertEquals("minecraft:lightning_rod", SignalKeys.groupKey("minecraft:waxed_oxidized_lightning_rod"));
	}

	@Test
	void structureSignalKeysAreAlreadyCanonical() {
		// Cross-consistency guard: every minecraft:* signal key referenced in Structures must survive SignalKeys.groupKey unchanged
		for (String k : Structures.playerMadeTypes()) {
			if (k.startsWith("minecraft:")) assertEquals(k, SignalKeys.groupKey(k), "PLAYER_MADE key is rewritten by SignalKeys: " + k);
		}
		for (var entry : Structures.naturalTypes().entrySet()) {
			for (String k : entry.getValue()) {
				if (k.startsWith("minecraft:")) {
					assertEquals(k, SignalKeys.groupKey(k), "NATURAL[" + entry.getKey() + "] key is rewritten by SignalKeys: " + k);
				}
			}
		}
	}
}
