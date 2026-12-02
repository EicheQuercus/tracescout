package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DropsTest {
	private static final Set<String> DEFAULTS = Drops.normalizeAll(Drops.defaults());

	@Test
	void whatAnimalsVillagersAndDyingMobsDropIsIgnored() {
		for (String id : List.of("minecraft:egg", "minecraft:armadillo_scute", "minecraft:bread", "minecraft:wheat_seeds",
			"minecraft:rotten_flesh", "minecraft:bone", "minecraft:arrow")) {
			assertTrue(Drops.ignored(id, DEFAULTS), id);
		}
	}

	@Test
	void whatPlayersCarryStillCounts() {
		for (String id : List.of("minecraft:cobblestone", "minecraft:diamond_pickaxe", "minecraft:shulker_box",
			"minecraft:torch", "minecraft:oak_log", "minecraft:obsidian", "minecraft:golden_apple")) {
			assertFalse(Drops.ignored(id, DEFAULTS), id);
		}
		assertFalse(Drops.ignored("", DEFAULTS), "an item that cannot be read still counts");
		assertFalse(Drops.ignored(null, DEFAULTS));
	}

	@Test
	void hand_editedListsAreForgiving() {
		Set<String> mine = Drops.normalizeAll(List.of(" Egg ", "minecraft:STRING", "somemod:pebble", ""));
		assertEquals(Set.of("minecraft:egg", "minecraft:string", "somemod:pebble"), mine);
		assertTrue(Drops.ignored("minecraft:egg", mine));
		assertTrue(Drops.ignored("somemod:pebble", mine));
	}

	@Test
	void dropsInsideAVillageAreTheVillagesOwn() {
		assertTrue(Structures.isNatural("village", "tracescout:dropped_item"), "villagers throw food, chickens lay eggs");
		assertFalse(Structures.playerMadeIn("village", "tracescout:dropped_item"));
		assertTrue(Structures.playerMadeIn("mineshaft", "tracescout:dropped_item"), "outside villages a drop still means a person");
	}
}
