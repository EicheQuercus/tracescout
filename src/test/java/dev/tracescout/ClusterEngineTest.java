package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClusterEngineTest {
	@Test
	void allowStructureEnforcesDimensions() {
		assertTrue(ClusterEngine.allowStructure("village", "minecraft:overworld"));
		assertFalse(ClusterEngine.allowStructure("village", "minecraft:the_nether"));
		assertFalse(ClusterEngine.allowStructure("village", "minecraft:the_end"));

		assertTrue(ClusterEngine.allowStructure("bastion", "minecraft:the_nether"));
		assertFalse(ClusterEngine.allowStructure("bastion", "minecraft:overworld"));
		assertFalse(ClusterEngine.allowStructure("bastion", "minecraft:the_end"));

		assertTrue(ClusterEngine.allowStructure("end city", "minecraft:the_end"));
		assertFalse(ClusterEngine.allowStructure("end city", "minecraft:overworld"));
		assertFalse(ClusterEngine.allowStructure("end city", "minecraft:the_nether"));

		assertFalse(ClusterEngine.allowStructure(null, "minecraft:overworld"));
	}

	@Test
	void pieceGroupMapsRuinedPortalInNether() {
		assertEquals("nether ruined portal", ClusterEngine.pieceGroup("ruined portal", "minecraft:the_nether"));
		assertEquals("ruined portal", ClusterEngine.pieceGroup("ruined portal", "minecraft:overworld"));
		assertEquals("bastion", ClusterEngine.pieceGroup("bastion", "minecraft:the_nether"));
	}

	@Test
	void netherAndEndVillagerHallsAreNeverClassifiedAsVillages() {
		Tracker.Cluster c = new Tracker.Cluster();
		c.villagersNear = 5;
		c.typeW.put("tracescout:villager_hall", 4.0);
		c.typeW.put("minecraft:bed", 3.0);
		c.typeW.put("minecraft:lectern", 2.0);
		c.typeW.put("minecraft:chest", 2.0);

		assertEquals("village", ClusterEngine.resolveStructure("minecraft:overworld", null, c, Map.of(), 4.0, 4.0));
		assertNull(ClusterEngine.resolveStructure("minecraft:the_nether", null, c, Map.of(), 4.0, 4.0));
		assertNull(ClusterEngine.resolveStructure("minecraft:the_end", null, c, Map.of(), 4.0, 4.0));
	}

	@Test
	void nearMarkersRespectDimensionGate() {
		Tracker.Cluster c = new Tracker.Cluster();
		c.typeW.put("minecraft:chest", 3.0);
		c.typeW.put("minecraft:gold_block", 3.0);

		Map<String, double[]> villageNear = Map.of("village", new double[]{10.0, 4.0});
		assertEquals("village", ClusterEngine.resolveStructure("minecraft:overworld", null, c, villageNear, 4.0, 4.0));
		assertNull(ClusterEngine.resolveStructure("minecraft:the_nether", null, c, villageNear, 4.0, 4.0));

		Map<String, double[]> bastionNear = Map.of("bastion", new double[]{10.0, 4.0});
		assertEquals("bastion", ClusterEngine.resolveStructure("minecraft:the_nether", null, c, bastionNear, 4.0, 4.0));
		assertNull(ClusterEngine.resolveStructure("minecraft:overworld", null, c, bastionNear, 4.0, 4.0));
	}

	@Test
	void articleChoosesAOrAn() {
		assertEquals("an ancient city", ClusterEngine.article("ancient city"));
		assertEquals("an end city", ClusterEngine.article("end city"));
		assertEquals("a village", ClusterEngine.article("village"));
		assertEquals("a bastion", ClusterEngine.article("bastion"));
	}
}
