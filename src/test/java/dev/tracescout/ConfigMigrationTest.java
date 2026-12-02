package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigMigrationTest {
	@Test
	void anOldV6ConfigIsBroughtUpToDate() throws Exception {
		Path f = Files.createTempDirectory("tracescout-config").resolve("old.json");
		Files.writeString(f, """
				{
				  "configVersion": 6,
				  "sightingMinDistance": 32,
				  "stripMineMinLength": 20,
				  "structureFilterV2": false,
				  "suppressionStrength": 0.35,
				  "suppressionMinMarkers": 8,
				  "friends": ["Steve", "steve", "Alex "],
				  "watchList": ["Steve", "Bert"],
				  "weights": { "minecraft:chest": 7.5 },
				  "worldSeeds": { "server-a": "-123456789" }
				}
				""");
		ConfigStore.loadFrom(f);

		Config c = Config.INSTANCE;
		assertEquals(16, c.configVersion, "migrated to the current version");
		assertEquals(0, c.sightingMinDistance, "old default of 32 hid nearby players");
		assertTrue(c.fastSectionReads, "the old off default was replaced by the reflection-free read path");
		assertTrue(c.offThreadDeepScan, "the old configs predate the off-thread deep scan toggle");
		assertEquals(16, c.stripMineMinLength, "pulled back into range");
		assertEquals(0.1, c.suppressionStrength, 0.0001, "the old filter value was moved to the new meaning");
		assertEquals(4, c.suppressionMinMarkers, "the old filter value was moved to the new meaning");
		assertEquals(List.of("steve", "alex"), c.friends, "lower-cased and de-duplicated");
		assertEquals(List.of("bert"), c.watchList, "a friend is never also on the watch list");
		assertEquals(7.5, c.weights.get("minecraft:chest"), "the player's own weight is kept");
		assertEquals(8.0, c.weights.get("minecraft:beacon"), "missing defaults are filled in");
		assertEquals("-123456789", c.worldSeeds.get("server-a"), "typed-in seeds are kept");
		assertTrue(c.structureFilterV2, "the old filter values were moved over");
	}

	@Test
	void aMissingFileLoadsTheDefaults() throws Exception {
		Path f = Files.createTempDirectory("tracescout-config").resolve("nothing.json");
		ConfigStore.loadFrom(f);
		Config c = Config.INSTANCE;
		assertEquals(16, c.configVersion);
		assertTrue(c.fastSectionReads, "the default is the reflection-free read path");
		assertTrue(c.offThreadDeepScan, "the default runs deep scans off the render thread");
		assertEquals(Config.defaultWeights().size(), c.weights.size());
	}
}
