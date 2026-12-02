package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StructuresTest {
	private static final String OW = "minecraft:overworld", NETHER = "minecraft:the_nether", END = "minecraft:the_end";

	/** Evidence as the tracker adds it up: {all, from non-common blocks}. */
	private static Map<String, double[]> evidence(String group, String block, int count) {
		Map<String, double[]> near = new HashMap<>();
		add(near, group, block, count);
		return near;
	}

	private static void add(Map<String, double[]> near, String group, String block, int count) {
		float u = Structures.unitsOf(group, block);
		double[] a = near.computeIfAbsent(group, k -> new double[2]);
		a[0] += u * count;
		if (u >= Structures.SIGNATURE) a[1] += u * count;
	}

	@Test
	void structuresOnlyCountInTheirOwnDimension() {
		assertFalse(Structures.allowedIn("nether fortress", OW), "a nether wart farm in the Overworld is not a fortress");
		assertFalse(Structures.allowedIn("end city", OW));
		assertFalse(Structures.allowedIn("ocean monument", NETHER));
		assertTrue(Structures.allowedIn("nether fortress", NETHER));
		assertTrue(Structures.allowedIn("end city", END));
		assertTrue(Structures.allowedIn("village", OW));
		assertTrue(Structures.allowedIn("my custom group", END), "custom groups work everywhere");
		assertTrue(Structures.allowedIn("age:fresh", NETHER));
	}

	@Test
	void buildingBlocksAloneDoNotProveAStructure() {
		assertNull(Structures.best(evidence("ocean monument", "minecraft:sea_lantern", 30), 4), "sea lanterns are a light source");
		assertNull(Structures.best(evidence("village", "minecraft:dirt_path", 60), 4), "players make paths");
		assertNull(Structures.best(evidence("village", "minecraft:hay_block", 40), 4));
		assertNull(Structures.best(evidence("mineshaft", "minecraft:oak_planks", 200), 4));
		assertNull(Structures.best(evidence("nether fortress", "minecraft:nether_wart", 12), 4));
	}

	@Test
	void realStructuresAreStillRecognised() {
		Map<String, double[]> village = evidence("village", "minecraft:bell", 1);
		add(village, "village", "minecraft:dirt_path", 8);
		assertEquals("village", Structures.best(village, 4));
		assertEquals("trial chamber", Structures.best(evidence("trial chamber", "minecraft:trial_spawner", 1), 4));
		assertEquals("ancient city", Structures.best(evidence("ancient city", "minecraft:sculk", 10), 4));
		// end cities are all craftable blocks, so a lot of them is enough
		assertEquals("end city", Structures.best(evidence("end city", "minecraft:purpur_block", 60), 4));
		assertNull(Structures.best(evidence("end city", "minecraft:purpur_block", 20), 4), "a small purpur build is not a city");
	}

	@Test
	void blackstoneIsNotABastionMarkerAnyMore() {
		assertFalse(Structures.defaultMarkers().get("bastion").contains("minecraft:blackstone"));
		assertTrue(Structures.retiredMarkers().get("bastion").contains("minecraft:blackstone"));
	}

	@Test
	void structureMobsAreEvidence() {
		assertEquals("end city", Structures.mobGroup("shulker"));
		assertEquals("ocean monument", Structures.mobGroup("elder_guardian"));
		assertEquals("mineshaft", Structures.mobGroup("chest_minecart"));
		assertNull(Structures.mobGroup("zombie"));
	}

	@Test
	void playerAddedThingsKeepFullValue() {
		assertTrue(Structures.isNatural("village", "minecraft:bed"));
		assertFalse(Structures.isNatural("village", "minecraft:ender_chest"));
		assertFalse(Structures.isNatural("mineshaft", "minecraft:furnace"));
	}

	@Test
	void playerSignalTypesKeepFullValueInsideStructures() {
		String[] types = {"tracescout:crop_farm", "tracescout:backfill", "tracescout:ore_gap", "tracescout:logout_spot",
			"tracescout:hidden_cave", "tracescout:storage_in_use", "tracescout:mining_now"};
		for (String t : types) assertTrue(Structures.playerMadeIn("village", t), t);
	}

	@Test
	void ruinedPortalsAreRecognisedButNetherBuildsAreNot() {
		assertNull(Structures.best(evidence("ruined portal", "minecraft:netherrack", 40), 4), "netherrack alone could be a build");
		Map<String, double[]> portal = evidence("ruined portal", "minecraft:crying_obsidian", 2);
		add(portal, "ruined portal", "minecraft:netherrack", 12);
		assertEquals("ruined portal", Structures.best(portal, 4));
		assertTrue(Structures.isNatural("ruined portal", "minecraft:obsidian"));
		assertFalse(Structures.allowedIn("ruined portal", NETHER));
		assertTrue(Structures.allowedIn("nether ruined portal", NETHER));
	}

	@Test
	void craftableBlocksDoNotProveStructures() {
		assertNull(Structures.best(evidence("ruined portal", "minecraft:gold_block", 4), 4), "four gold blocks are a beacon base, not a ruined portal");
		assertNull(Structures.best(evidence("nether ruined portal", "minecraft:gold_block", 4), 4), "four gold blocks are a vault");
		assertEquals(Structures.COMMON, Structures.unitsOf("ruined portal", "minecraft:gold_block"));
		assertEquals(Structures.COMMON, Structures.unitsOf("nether ruined portal", "minecraft:gold_block"));
		assertEquals(Structures.COMMON, Structures.unitsOf("trial chamber", "minecraft:crafter"));
		assertEquals(Structures.COMMON, Structures.unitsOf("ocean monument", "minecraft:wet_sponge"));
		assertEquals(Structures.COMMON, Structures.unitsOf("jungle temple", "minecraft:tripwire_hook"));
	}

	@Test
	void redstoneContainersKeepFullValueOutsideStructuresWhereTheyGenerate() {
		assertTrue(Structures.playerMadeIn("village", "minecraft:hopper"));
		assertTrue(Structures.playerMadeIn("village", "minecraft:dispenser"));
		assertTrue(Structures.playerMadeIn("village", "minecraft:dropper"));
		assertTrue(Structures.playerMadeIn("end city", "minecraft:hopper"));
		assertFalse(Structures.playerMadeIn("trial chamber", "minecraft:hopper"));
		assertFalse(Structures.playerMadeIn("trial chamber", "minecraft:dispenser"));
		assertFalse(Structures.playerMadeIn("trial chamber", "minecraft:dropper"));
		assertFalse(Structures.playerMadeIn("mineshaft", "minecraft:hopper"));
		assertFalse(Structures.playerMadeIn("jungle temple", "minecraft:dispenser"));
	}

	@Test
	void jungleTemplesAreRecognisedFromTripwireAndMossyCobbleWithoutSeed() {
		assertNull(Structures.best(evidence("jungle temple", "minecraft:mossy_cobblestone", 40), 4),
			"mossy cobblestone alone must not prove a jungle temple");
		assertNull(Structures.best(evidence("jungle temple", "minecraft:tripwire", 2), 4),
			"a couple of placed strings must not prove a jungle temple");
		Map<String, double[]> temple = evidence("jungle temple", "minecraft:tripwire", 4);
		add(temple, "jungle temple", "minecraft:tripwire_hook", 4);
		add(temple, "jungle temple", "minecraft:mossy_cobblestone", 24);
		assertEquals("jungle temple", Structures.best(temple, 4));
		assertTrue(Structures.isNatural("jungle temple", "tracescout:strip_mine"));
		assertFalse(Structures.playerMadeIn("jungle temple", "minecraft:sticky_piston"));
	}
}
