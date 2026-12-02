package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructureZonesTest {
	private static final float PLANKS = Structures.COMMON, COBWEB = Structures.SIGNATURE, SPAWNER = Structures.STRONG;

	/** A mineshaft corridor along x at y -30: planks in every chunk, a cobweb in every fourth, one spawner at the start. */
	private static StructureZones.Builder mineshaft(int chunksLong) {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int c = 0; c < chunksLong; c++) {
			for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), -30, 8, PLANKS);
			if (c % 4 == 0) b.add("mineshaft", c * 16 + 3, -29, 8, COBWEB);
		}
		b.add("mineshaft", 4, -30, 8, SPAWNER);
		return b;
	}

	@Test
	void aWholeMineshaftIsOneZoneEvenFarFromItsCobwebs() {
		StructureZones z = mineshaft(12).build(4);
		assertEquals(1, z.provenCount());
		StructureZones.Zone far = z.at(11 * 16 + 8, -30, 8);
		assertNotNull(far, "the end of the corridor, chunks away from any cobweb, is still the mineshaft");
		assertEquals("mineshaft", far.group);
		assertNotNull(z.at(5 * 16, -25, 20), "one chunk to the side still counts");
	}

	@Test
	void aBaseAboveTheMineshaftIsNotPartOfIt() {
		StructureZones z = mineshaft(12).build(4);
		assertNull(z.at(5 * 16, 70, 8), "a surface base high above the corridor is outside its height range");
		assertNull(z.at(5 * 16, -30, 8 + 16 * 3), "three chunks to the side is outside it");
	}

	@Test
	void aGapOfOneEmptyChunkKeepsTheZoneTogether() {
		StructureZones.Builder b = mineshaft(4);
		// the corridor goes on after an empty chunk (4), with no markers there
		for (int c = 5; c < 9; c++) for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), -30, 8, PLANKS);
		StructureZones z = b.build(4);
		assertEquals(1, z.provenCount());
		assertNotNull(z.at(8 * 16 + 8, -30, 8));
	}

	@Test
	void anOakHouseWithOneCobwebIsNotAMineshaft() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int c = 0; c < 5; c++) for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), 70, 8, PLANKS);
		b.add("mineshaft", 20, 71, 8, COBWEB);
		StructureZones z = b.build(4);
		assertEquals(0, z.provenCount(), "planks are weak evidence and one cobweb is decoration");
		assertNull(z.at(20, 70, 8));
	}

	@Test
	void oneTrialSpawnerProvesATrialChamber() {
		StructureZones.Builder b = new StructureZones.Builder();
		b.add("trial chamber", 100, -20, 100, Structures.STRONG);
		for (int i = 0; i < 10; i++) b.add("trial chamber", 100 + i * 6, -20, 100, Structures.COMMON);
		StructureZones z = b.build(4);
		assertNotNull(z.at(110, -18, 104));
	}

	@Test
	void separateStructuresStaySeparate() {
		StructureZones.Builder b = mineshaft(3);
		for (int i = 0; i < 24; i++) b.add("mineshaft", 1000 + i, -40, 1000, PLANKS);
		b.add("mineshaft", 1004, -40, 1000, SPAWNER);
		StructureZones z = b.build(4);
		assertEquals(2, z.provenCount());
		assertFalse(z.at(8, -30, 8).id == z.at(1004, -40, 1000).id);
	}

	@Test
	void copperHintsAreNotStructures() {
		StructureZones.Builder b = new StructureZones.Builder();
		b.add("age:oxidized", 0, 64, 0, 8f);
		assertTrue(b.build(4).isEmpty());
	}

	@Test
	void insideAStructureOnlyPlayerMadeThingsCountInFull() {
		assertFalse(Structures.playerMadeIn("mineshaft", "minecraft:chest"));
		assertFalse(Structures.playerMadeIn("mineshaft", "minecraft:rail"));
		assertFalse(Structures.playerMadeIn("trial chamber", "minecraft:comparator"), "trial chambers have redstone");
		assertFalse(Structures.playerMadeIn("trial chamber", "minecraft:waxed_copper"));
		assertFalse(Structures.playerMadeIn("mineshaft", "some_mod:thing"), "unknown types are treated as possibly natural");
		assertTrue(Structures.playerMadeIn("mineshaft", "minecraft:furnace"));
		assertTrue(Structures.playerMadeIn("trial chamber", "minecraft:ender_chest"));
		assertFalse(Structures.playerMadeIn("village", "minecraft:bed"), "villages have beds");
		assertTrue(Structures.playerMadeIn("village", "minecraft:beacon"));
	}

	/** An 8x8-chunk ancient city at y -50 to -30: deepslate bricks everywhere, sculk here and there, no centre loaded. */
	private static StructureZones.Builder ancientCity() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int cx = 0; cx < 8; cx++) {
			for (int cz = 0; cz < 8; cz++) {
				for (int i = 0; i < 24; i++) b.add("ancient city", cx * 16 + (i % 16), -50 + i, cz * 16 + 4, Structures.COMMON);
				if ((cx + cz) % 3 == 0) b.add("ancient city", cx * 16 + 2, -48, cz * 16 + 2, Structures.SIGNATURE);
			}
		}
		return b;
	}

	@Test
	void anAncientCityIsFoundWithoutItsCentre() {
		StructureZones z = ancientCity().build(4);
		assertEquals(1, z.provenCount(), "bricks and sculk across the whole city prove it, no reinforced deepslate needed");
		StructureZones.Zone at = z.at(7 * 16 + 8, -40, 7 * 16 + 8);
		assertNotNull(at, "the far corner of the city is still the city");
		assertEquals("ancient city", at.group);
	}

	@Test
	void aWoolHouseAboveAnAncientCityStaysOutOfIt() {
		StructureZones.Builder b = ancientCity();
		// gray wool and packed ice on the surface, right above the city (both are ancient city building blocks)
		for (int i = 0; i < 24; i++) b.add("ancient city", 3 * 16 + (i % 16), 90, 3 * 16 + 4, Structures.COMMON);
		StructureZones z = b.build(4);
		assertNull(z.at(3 * 16 + 8, 90, 3 * 16 + 4), "the surface is far above the city's height range");
		StructureZones.Zone city = z.at(3 * 16 + 8, -40, 3 * 16 + 4);
		assertNotNull(city);
		assertTrue(city.maxY < 0, "the house did not stretch the city up to the surface");
	}

	@Test
	void anAncientCitysIceRoomAndRedstoneAreNotPlayerMade() {
		assertFalse(Structures.playerMadeIn("ancient city", "tracescout:ice_highway"));
		assertFalse(Structures.playerMadeIn("ancient city", "minecraft:comparator"));
		assertFalse(Structures.playerMadeIn("ancient city", "minecraft:candle"));
		assertTrue(Structures.playerMadeIn("ancient city", "minecraft:ender_chest"));
		assertTrue(Structures.unitsOf("ancient city", "minecraft:skeleton_skull") >= 2f, "skulls are good evidence");
		assertEquals("ancient city", Structures.mobGroup("warden"));
	}
	// ---- height per chunk, and chains that stop where players have built

	/** A corridor along x at height y: planks in every chunk, a cobweb every {@code webEvery} chunks, a spawner at the start. */
	private static StructureZones.Builder corridor(StructureZones.Builder b, int fromChunk, int toChunk, int y, int webEvery) {
		for (int c = fromChunk; c <= toChunk; c++) {
			for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), y, 8, PLANKS);
			if ((c - fromChunk) % webEvery == 0) b.add("mineshaft", c * 16 + 3, y + 1, 8, COBWEB);
		}
		b.add("mineshaft", fromChunk * 16 + 4, y, 8, SPAWNER);
		return b;
	}

	@Test
	void aSurfaceBaseAboveTheDeepEndOfASlopedMineshaftIsNotPartOfIt() {
		StructureZones.Builder b = new StructureZones.Builder();
		// the corridor climbs 10 blocks per chunk: chunk 0 at y -30... chunk 8 at y 50
		for (int c = 0; c <= 8; c++) {
			int y = -30 + c * 10;
			for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), y, 8, PLANKS);
			if (c % 4 == 0) b.add("mineshaft", c * 16 + 3, y + 1, 8, COBWEB);
		}
		b.add("mineshaft", 4, -30, 8, SPAWNER);
		StructureZones z = b.build(4);
		assertEquals(1, z.provenCount());
		assertNull(z.at(8, 64, 8), "94 blocks above the corridor in this chunk; the corridor only reaches y 50 far away");
		assertNotNull(z.at(8, -28, 8), "the corridor itself, at its own height");
		assertNotNull(z.at(8 * 16 + 8, 55, 8), "the high end of the corridor, at its own height");
	}

	@Test
	void aPlankTownNextToAMineshaftStaysATown() {
		StructureZones.Builder b = new StructureZones.Builder();
		corridor(b, 0, 5, 66, 2); // a badlands mineshaft near the surface
		// an oak town right after it, at the same height: planks and fences in every chunk, beds and furnaces in its houses
		for (int c = 6; c <= 13; c++) {
			for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), 70, 8, PLANKS);
			b.addSignal("minecraft:bed", c * 16 + 5, 70, 8, 2.0);
			b.addSignal("minecraft:furnace", c * 16 + 9, 70, 8, 1.5);
		}
		StructureZones z = b.build(4);
		assertNotNull(z.at(3 * 16 + 8, 66, 8), "the mineshaft is still found");
		assertNull(z.at(9 * 16 + 8, 70, 8), "the town is not part of the mineshaft");
		assertNull(z.at(13 * 16 + 8, 70, 8), "nor its far end");
		assertTrue(z.stoppedBuckets() > 0);
	}

	@Test
	void aFurnaceLeftInTheCorridorDoesNotBreakTheMineshaft() {
		StructureZones.Builder b = mineshaft(12);
		// someone mined through chunk 6 and left a furnace, a crafting table and a bed there
		b.addSignal("minecraft:furnace", 6 * 16 + 4, -30, 8, 1.5);
		b.addSignal("minecraft:crafting_table", 6 * 16 + 5, -30, 8, 1.0);
		b.addSignal("minecraft:bed", 6 * 16 + 7, -30, 8, 2.0);
		StructureZones z = b.build(4);
		assertEquals(1, z.provenCount(), "links reach two chunks, so the corridor goes on past chunk 6");
		assertNotNull(z.at(11 * 16 + 8, -30, 8), "the far end is still the mineshaft");
		assertNotNull(z.at(6 * 16 + 8, -30, 8), "chunk 6 itself is still covered by the corridor around it");
	}

	@Test
	void aBaseFarAboveTheCorridorDoesNotStopIt() {
		StructureZones.Builder b = mineshaft(12);
		for (int c = 0; c < 12; c++) b.addSignal("minecraft:bed", c * 16 + 2, 70, 8, 2.0); // a surface town in another height band
		StructureZones z = b.build(4);
		assertNotNull(z.at(11 * 16 + 8, -30, 8));
		assertEquals(0, z.stoppedBuckets());
	}

	@Test
	void dropsAndXpNeverStopAChain() {
		StructureZones.Builder b = mineshaft(12);
		for (int c = 0; c < 12; c++) {
			b.addSignal("tracescout:dropped_item", c * 16 + 2, -30, 8, 50.0);
			b.addSignal("tracescout:xp_orb", c * 16 + 2, -30, 8, 50.0);
		}
		StructureZones z = b.build(4);
		assertNotNull(z.at(11 * 16 + 8, -30, 8), "mining or fighting in a corridor leaves drops; they say nothing about building");
		assertEquals(0, z.stoppedBuckets());
	}

	@Test
	void aVillagesOwnBedsDoNotSplitTheVillage() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int c = 0; c < 6; c++) {
			for (int i = 0; i < 24; i++) b.add("village", c * 16 + (i % 16), 64, 8, PLANKS); // dirt paths, hay
			b.addSignal("minecraft:bed", c * 16 + 4, 65, 8, 2.0);
			b.addSignal("minecraft:furnace", c * 16 + 6, 65, 8, 1.5);
		}
		b.add("village", 8, 65, 8, 3f); // the bell
		StructureZones z = b.build(4);
		assertNotNull(z.at(5 * 16 + 8, 64, 8), "beds and furnaces are what a village makes, so they do not stop it");
		assertEquals(0, z.stoppedBuckets());
	}

	@Test
	void aBuildWithItsOwnStructureEvidenceStillLinks() {
		StructureZones.Builder b = mineshaft(6);
		// the corridor goes on into a chunk where players built, but it has its own cobwebs there
		for (int i = 0; i < 24; i++) b.add("mineshaft", 6 * 16 + (i % 16), -30, 8, PLANKS);
		b.add("mineshaft", 6 * 16 + 3, -29, 8, COBWEB);
		b.addSignal("minecraft:bed", 6 * 16 + 5, -30, 8, 2.0);
		b.addSignal("minecraft:furnace", 6 * 16 + 9, -30, 8, 1.5);
		StructureZones z = b.build(4);
		assertEquals(1, z.provenCount());
		assertNotNull(z.at(6 * 16 + 8, -30, 8), "structure evidence of its own links as before");
		assertEquals(0, z.stoppedBuckets());
	}
	// ---- an area inside two structures belongs to the one that explains it

	/** A savanna village at y 64-72 with a big mineshaft right under it, close enough to cover the same height. */
	private static StructureZones villageOverMineshaft() {
		StructureZones.Builder b = new StructureZones.Builder();
		corridor(b, 0, 10, 56, 2); // lots of planks and rails, cobwebs, a spawner: far more evidence than the village
		for (int c = 2; c <= 6; c++) {
			for (int i = 0; i < 6; i++) b.add("village", c * 16 + i * 2, 64, 8, PLANKS); // hay and dirt paths
		}
		b.add("village", 4 * 16 + 8, 65, 8, 3f); // the bell
		return b.build(4);
	}

	@Test
	void bothStructuresCoverTheVillageAndTheMineshaftIsBigger() {
		StructureZones z = villageOverMineshaft();
		java.util.List<StructureZones.Zone> at = z.allAt(4 * 16 + 8, 68, 8);
		assertEquals(2, at.size());
		assertEquals("mineshaft", at.get(0).group, "most evidence first");
		assertEquals("mineshaft", z.at(4 * 16 + 8, 68, 8).group, "which is why the old choice said 'inside a mineshaft'");
	}

	@Test
	void aVillageAreaIsExplainedByTheVillage() {
		java.util.Map<String, Double> village = java.util.Map.of("minecraft:farmland", 18.0, "minecraft:bed", 8.0,
			"tracescout:villager_hall", 3.0, "minecraft:chest", 2.0);
		assertTrue(Structures.explained("village", village, 25) > Structures.explained("mineshaft", village, 25),
			"farmland, beds and villagers are what a village makes; a mineshaft only explains the chest");
		java.util.Map<String, Double> corridor = java.util.Map.of("minecraft:rail", 12.0, "minecraft:chest", 4.0, "tracescout:lit_cave", 3.0);
		assertTrue(Structures.explained("mineshaft", corridor, 25) > Structures.explained("village", corridor, 25),
			"rails in a tunnel are the mineshaft's");
	}

	@Test
	void evidenceNearAnAreaIsChosenByWhatItExplains() {
		java.util.Map<String, double[]> near = new java.util.HashMap<>();
		near.put("mineshaft", new double[] {60, 9});
		near.put("village", new double[] {6, 3});
		java.util.Map<String, Double> village = java.util.Map.of("minecraft:farmland", 18.0, "minecraft:bed", 8.0);
		assertEquals("mineshaft", Structures.best(near, 4), "the old choice: most evidence");
		assertEquals("village", Structures.bestFor(near, 4, village, 25));
		java.util.Map<String, Double> enderOnly = java.util.Map.of("minecraft:ender_chest", 12.0);
		assertEquals("mineshaft", Structures.bestFor(near, 4, enderOnly, 25), "nothing explained either way: most evidence, as before");
	}
	@Test
	void aVillageFarFromItsBellIsKnownByItsMakeup() {
		java.util.Map<String, double[]> near = java.util.Map.of("village", new double[] {9, 0}); // 36 dirt paths, no bell in reach
		java.util.Map<String, Double> farmEdge = java.util.Map.of("minecraft:farmland", 25.0, "minecraft:bed", 6.0,
			"minecraft:composter", 1.0, "tracescout:villager_hall", 3.0, "minecraft:chest", 2.0);
		assertNull(Structures.best(near, 4), "paths alone never prove a village");
		assertTrue(Structures.villageByMakeup(near, 4, farmEdge, 25), "but this area is plainly a village's");
	}

	@Test
	void aBaseNextToAVillageIsNotSwallowedByIt() {
		java.util.Map<String, double[]> near = java.util.Map.of("village", new double[] {9, 0});
		java.util.Map<String, Double> base = java.util.Map.of("minecraft:farmland", 12.0, "minecraft:bed", 4.0,
			"tracescout:villager_hall", 3.0, "minecraft:ender_chest", 12.0, "minecraft:shulker_box", 10.0, "minecraft:enchanting_table", 4.0);
		assertFalse(Structures.villageByMakeup(near, 4, base, 25), "ender chests, shulkers and an enchanting table: a player's");
		java.util.Map<String, Double> noVillagers = java.util.Map.of("minecraft:farmland", 25.0, "minecraft:bed", 6.0);
		assertFalse(Structures.villageByMakeup(near, 4, noVillagers, 25), "a farm with beds and paths but no villagers is a player's");
		assertFalse(Structures.villageByMakeup(java.util.Map.of("village", new double[] {2, 0}), 4,
			java.util.Map.of("minecraft:farmland", 25.0, "tracescout:villager_hall", 3.0), 25), "a couple of paths is not a village");
	}
	// ---- what the chunk map's Structures layer draws

	@Test
	void aStructureKnowsItsChunks() {
		StructureZones z = mineshaft(5).build(4);
		StructureZones.Zone shaft = z.at(2 * 16 + 8, -30, 8);
		assertNotNull(shaft);
		for (int c = 0; c < 5; c++) assertTrue(shaft.columns().contains(StructureZones.key(c, 0)), "chunk " + c);
		assertFalse(shaft.columns().contains(StructureZones.key(5, 0)), "only chunks with its blocks, not the ring around");
		assertFalse(shaft.blocked);
	}

	@Test
	void keptOutChunksAreListedWithTheirStructure() {
		StructureZones.Builder b = new StructureZones.Builder();
		corridor(b, 0, 5, 66, 2);
		for (int c = 6; c <= 8; c++) {
			for (int i = 0; i < 24; i++) b.add("mineshaft", c * 16 + (i % 16), 70, 8, PLANKS);
			b.addSignal("minecraft:bed", c * 16 + 5, 70, 8, 2.0);
		}
		StructureZones z = b.build(4);
		assertEquals("mineshaft", z.keptOut().get(StructureZones.key(6, 0)), "the first town chunk the chain reached");
		long blockedZones = z.all().stream().filter(zn -> zn.blocked).count();
		assertEquals(3, blockedZones, "each town chunk stays on its own, marked as kept out, never proven");
		assertTrue(z.all().stream().filter(zn -> zn.blocked).noneMatch(zn -> zn.proven));
	}

	// ---- desert villages

	/** A desert village: houses of cut sandstone (also a "ruins" block) with beds and furnaces, next to a real ruin. */
	private static StructureZones.Builder desertVillage(boolean villagers) {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int c = 0; c < 6; c++) {
			for (int i = 0; i < 6; i++) b.add("ruins", c * 16 + 2 + i, 66, 8, Structures.unitsOf("ruins", "minecraft:cut_sandstone"));
		}
		// a real trail ruin next to it: suspicious sand, no beds
		for (int i = 0; i < 4; i++) b.add("ruins", -16 + 2 + i, 66, 8, Structures.unitsOf("ruins", "minecraft:suspicious_sand"));
		if (villagers) for (int c = 0; c < 6; c += 2) b.addPresence("village", c * 16 + 8, 8);
		for (int c = 0; c < 6; c++) {
			b.addSignal("minecraft:bed", c * 16 + 5, 66, 8, 2.0);
			b.addSignal("minecraft:furnace", c * 16 + 9, 66, 8, 1.5);
		}
		return b;
	}

	@Test
	void aDesertVillagesBedsDoNotKeepRuinsOutAsPlayerBuilds() {
		assertTrue(desertVillage(false).build(4).stoppedBuckets() > 0, "without a sign of the village the beds look player-made");
		StructureZones z = desertVillage(true).build(4);
		assertEquals(0, z.stoppedBuckets(), "its villagers show the beds are the village's own");
		assertTrue(z.keptOut().isEmpty());
	}

	@Test
	void villagersNearbyStillDoNotExplainAnEnderChest() {
		StructureZones.Builder b = desertVillage(true);
		for (int c = 0; c < 6; c++) b.addSignal("minecraft:ender_chest", c * 16 + 11, 66, 8, 3.0);
		assertTrue(b.build(4).stoppedBuckets() > 0);
	}

	@Test
	void aDesertVillageWithoutBellOrPathsIsKnownByItsVillagers() {
		java.util.Map<String, Double> houses = java.util.Map.of("minecraft:bed", 8.0, "minecraft:furnace", 3.0,
			"minecraft:smoker", 1.0, "minecraft:chest", 2.0);
		java.util.Map<String, double[]> none = java.util.Map.of();
		assertFalse(Structures.villageByMakeup(none, 4, houses, 25, 0), "no villagers: could be anyone's");
		assertFalse(Structures.villageByMakeup(none, 4, houses, 25, 2), "two villagers and no village blocks: not enough");
		assertTrue(Structures.villageByMakeup(none, 4, houses, 25, 3), "sleeping villagers around: a village");
		java.util.Map<String, Double> base = java.util.Map.of("minecraft:bed", 4.0, "minecraft:ender_chest", 12.0,
			"minecraft:shulker_box", 10.0, "minecraft:enchanting_table", 4.0);
		assertFalse(Structures.villageByMakeup(none, 4, base, 25, 12), "a trading hall base stays a base");
	}

	// ---- with a world seed

	@Test
	void withASeedTheDesertVillageIsAVillageAndNotRuins() {
		StructureZones.Builder b = desertVillage(false); // no villagers seen, no bell in reach
		b.seed(java.util.List.of(new StructureZones.SeedStart("village", 2, 0, true, 66)));
		StructureZones z = b.build(4);
		StructureZones.Zone at = z.at(3 * 16 + 8, 66, 8);
		assertNotNull(at, "the village start proves it");
		assertEquals("village", at.group);
		assertEquals(0, z.stoppedBuckets(), "no ruins near (the seed has no ruins start there), so nothing was kept out");
		assertTrue(z.keptOut().isEmpty());
		for (StructureZones.Zone zn : z.all()) if (zn.group.equals("ruins")) assertFalse(zn.proven, "cut sandstone is not ruins");
	}

	@Test
	void aRealTrailRuinStaysWhenTheSeedPlacesOneThere() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 6; i++) b.add("ruins", 2 + i, 50, 8, Structures.unitsOf("ruins", "minecraft:suspicious_gravel"));
		for (int i = 0; i < 6; i++) b.add("ruins", 16 + 2 + i, 50, 8, Structures.unitsOf("ruins", "minecraft:mud_bricks"));
		b.seed(java.util.List.of(new StructureZones.SeedStart("ruins", 0, 0, true, Integer.MIN_VALUE)));
		StructureZones z = b.build(4);
		assertNotNull(z.at(8, 50, 8));
		assertEquals(1, z.at(8, 50, 8).seed);
	}

	@Test
	void aMineshaftTheSeedCannotHaveIsNotOne() {
		StructureZones.Builder b = new StructureZones.Builder();
		corridor(b, 0, 5, -30, 3); // cobwebs and planks, as a mineshaft would have
		b.seed(java.util.List.of(new StructureZones.SeedStart("mineshaft", 40, 40, true, Integer.MIN_VALUE)));
		assertNull(b.build(4).at(3 * 16 + 8, -30, 8), "no mineshaft start within reach: something else (a mansion, a camp)");
		StructureZones.Builder c = new StructureZones.Builder();
		corridor(c, 0, 5, -30, 3);
		c.seed(java.util.List.of(new StructureZones.SeedStart("mineshaft", 6, 2, false, Integer.MIN_VALUE)));
		assertNotNull(c.build(4).at(3 * 16 + 8, -30, 8), "an unchecked start nearby keeps the blocks' verdict");
	}

	@Test
	void aLoneDesertWellIsNotRuledOut() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 2; i++) b.add("ruins", 4 + i, 70, 4, Structures.unitsOf("ruins", "minecraft:suspicious_sand"));
		b.seed(java.util.List.of());
		assertNotNull(b.build(4).at(5, 70, 4), "wells are features, not structures the seed places");
	}

	@Test
	void anAbandonedCampIsKnownByItsTentsNotByBlocksPlayersAlsoUse() {
		if (McCompat.HAS_ABANDONED_CAMP) {
			StructureZones.Builder b = new StructureZones.Builder();
			for (int i = 0; i < 20; i++) b.add("abandoned camp", 2 + i % 12, 70, 6, Structures.unitsOf("abandoned camp", "minecraft:white_wool_stairs"));
			assertNull(b.build(4).at(6, 70, 6), "white wool stairs alone: could be anyone's");
			StructureZones.Builder t = new StructureZones.Builder();
			t.addTemplate("abandoned camp", 6, 70, 6); // a tent recognised by its shape
			assertNotNull(t.build(4).at(6, 70, 6));
			assertTrue(Structures.isNatural("abandoned camp", "minecraft:bed"));
			assertTrue(Structures.playerMadeIn("abandoned camp", "minecraft:ender_chest"));
			assertFalse(Structures.defaultMarkers().get("abandoned camp").contains("minecraft:cobweb"), "mineshafts are full of cobwebs");
		}
		assertFalse(Structures.defaultMarkers().get("mineshaft").contains("minecraft:spawner"), "every dungeon was a mineshaft too");
	}

	@Test
	void aPieceRecognisedByItsShapeOutranksTheSeed() {
		StructureZones.Builder b = new StructureZones.Builder();
		b.addTemplate("village", 40, 70, 40);
		b.seed(java.util.List.of()); // a seed with no village near (wrong seed, or a separate structure seed)
		StructureZones.Zone z = b.build(4).at(40, 70, 40);
		assertNotNull(z);
		assertTrue(z.template);
		assertEquals("village", z.group);
	}

	// ---- blocked bases, per-group templates, one column per chunk

	@Test
	void aBlockedPlayerBaseIsNotProvenByASeedStart() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 24; i++) b.add("village", 16 + (i % 16), 66, 8, PLANKS); // a lone chunk of everyday blocks
		b.addSignal("minecraft:ender_chest", 20, 66, 8, 2.0); // players built there
		b.seed(java.util.List.of(new StructureZones.SeedStart("village", 1, 0, true, Integer.MIN_VALUE)));
		StructureZones z = b.build(4);
		StructureZones.Zone base = z.all().get(0);
		assertTrue(base.blocked, "the bucket is player-built, kept out of the structure");
		assertFalse(base.proven, "a checked seed start in reach must not prove a blocked base");
		assertEquals(0, z.provenCount());
		assertNull(z.at(20, 66, 8), "no span is registered for it");
	}

	@Test
	void aTemplateOfAnotherGroupDoesNotTemplateThisZone() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 6; i++) b.add("ruins", 34 + i, 66, 36, Structures.unitsOf("ruins", "minecraft:suspicious_sand"));
		b.addTemplate("village", 36, 66, 36); // a piece recognised as a village in the same chunk and band
		StructureZones z = b.build(4);
		StructureZones.Zone r = null;
		for (StructureZones.Zone zn : z.all()) if (zn.group.equals("ruins")) r = zn;
		assertNotNull(r, "the suspicious sand is still found");
		assertFalse(r.template, "a village template is not evidence for the ruins");
	}

	@Test
	void twoBandsInTheSameChunkAreOneColumn() {
		StructureZones.Builder b = new StructureZones.Builder();
		b.add("trial chamber", 8, 0, 8, Structures.STRONG);
		for (int i = 0; i < 10; i++) b.add("trial chamber", 8 + i % 6, 32, 8, Structures.COMMON);
		StructureZones z = b.build(4);
		StructureZones.Zone t = z.at(8, 0, 8);
		assertNotNull(t);
		assertEquals(1, t.columns().size(), "the two height bands of one chunk are one column");
		assertTrue(t.columns().contains(StructureZones.key(0, 0)));
	}

	@Test
	void bigEndCityOfCommonBlocksIsProven() {
		StructureZones.Builder b = new StructureZones.Builder();
		// large end city: 8x8 chunks, only purpur blocks (COMMON = 0.25)
		for (int cx = 0; cx < 8; cx++) for (int cz = 0; cz < 8; cz++) {
			for (int i = 0; i < 24; i++) b.add("end city", cx * 16 + (i % 16), -50 + i, cz * 16 + 4, Structures.COMMON);
		}
		// 8*8*24 = 1536 blocks * 0.25 = 384 units >= need(4)*3.0
		StructureZones z = b.build(4);
		assertTrue(z.provenCount() > 0, "a large end city of common blocks is proven by the bulk factor");
	}

	@Test
	void smallEndCityOfCommonBlocksStaysUnproven() {
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 20; i++) b.add("end city", i, -50, 4, Structures.COMMON);
		// 20 * 0.25 = 5.0 units < 12.0 (need * BULK_FACTOR)
		StructureZones z = b.build(4);
		assertEquals(0, z.provenCount(), "a small purpur build is not a city");
	}

	@Test
	void anUnprovenLonePlankBucketDoesNotPaintKeptOut() {
		// an unproven chain must not paint red X marks for buckets it stopped at; it is not a structure
		StructureZones.Builder b = new StructureZones.Builder();
		for (int i = 0; i < 24; i++) b.add("mineshaft", i, -30, 8, PLANKS); // a lone plank patch, never proven
		for (int i = 0; i < 24; i++) b.add("mineshaft", 16 + (i % 16), -30, 8, PLANKS); // right next to it, players built there
		b.addSignal("minecraft:bed", 16, -30, 8, 2.0);
		b.addSignal("minecraft:furnace", 17, -30, 8, 1.5);
		StructureZones z = b.build(4);
		assertEquals(0, z.stoppedBuckets());
		assertTrue(z.keptOut().isEmpty());
	}
}
