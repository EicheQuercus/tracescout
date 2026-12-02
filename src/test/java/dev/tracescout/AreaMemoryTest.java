package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AreaMemoryTest {
	private static AreaMemory.Area area(String dim, String label, boolean starred, String tag, int conf) {
		AreaMemory.Area a = new AreaMemory.Area();
		a.dim = dim;
		a.x = 100;
		a.y = 70;
		a.z = 100;
		a.label = label;
		a.confidence = conf;
		a.starred = starred;
		a.tag = tag;
		return a;
	}

	@Test
	void forgetExplainedForgetsPlainAreaOverlappingExplainedSpot() {
		AreaMemory.Area a = area("minecraft:overworld", "Possible base (chest)", false, "", 60);
		List<double[]> explained = new ArrayList<>();
		explained.add(new double[] {100, 70, 100, 50}); // same spot, evidence >= 0.8 * confidence
		List<double[]> live = new ArrayList<>();
		assertTrue(AreaMemory.forgetExplained(a, "minecraft:overworld", explained, live, 48.0 * 48.0));
	}

	@Test
	void forgetExplainedKeepsInsideStructureBase() {
		AreaMemory.Area a = area("minecraft:overworld", "Possible base (chest) (inside a mineshaft)", false, "", 60);
		List<double[]> explained = new ArrayList<>();
		explained.add(new double[] {100, 70, 100, 50});
		List<double[]> live = new ArrayList<>();
		assertFalse(AreaMemory.forgetExplained(a, "minecraft:overworld", explained, live, 48.0 * 48.0));
	}

	@Test
	void forgetExplainedKeepsStarredAndTaggedAreas() {
		List<double[]> explained = new ArrayList<>();
		explained.add(new double[] {100, 70, 100, 50});
		List<double[]> live = new ArrayList<>();
		assertFalse(AreaMemory.forgetExplained(area("minecraft:overworld", "base", true, "", 60), "minecraft:overworld", explained, live, 48.0 * 48.0));
		assertFalse(AreaMemory.forgetExplained(area("minecraft:overworld", "base", false, "Base", 60), "minecraft:overworld", explained, live, 48.0 * 48.0));
	}

	@Test
	void csvCellNeutralisesFormulaLeadingCharacters() {
		assertEquals("\"'=1+1\"", AreaMemory.csvCell("=1+1"));
		assertEquals("\"'+2\"", AreaMemory.csvCell("+2"));
		assertEquals("\"'-3\"", AreaMemory.csvCell("-3"));
		assertEquals("\"'@x\"", AreaMemory.csvCell("@x"));
		assertEquals("\"'\tx\"", AreaMemory.csvCell("\tx"));
		assertEquals("\"'\rx\"", AreaMemory.csvCell("\rx"));
		assertEquals("\"plain\"", AreaMemory.csvCell("plain"));
		assertEquals("\"a\"\"b\"", AreaMemory.csvCell("a\"b"));
	}

	@Test
	void nonAsciiLocalWorldNamesDoNotCollide() {
		assertEquals("local-my_world", AreaMemory.sanitizeLocalKey("My_World"));
		String a = AreaMemory.sanitizeLocalKey("世界");
		String b = AreaMemory.sanitizeLocalKey("我的");
		assertNotEquals(a, b);
		assertTrue(a.startsWith("local-"));
		assertTrue(b.startsWith("local-"));
	}

	@Test
	void lowerConfidenceClusterDoesNotOverwriteEventArea() {
		AreaMemory.Area ev = area("minecraft:overworld", "Steve logged out", false, "Other", 90);
		ev.score = 0.0; // even a legacy saved event with score 0 is protected against downgrade
		assertFalse(AreaMemory.shouldReplace(ev, 45.0, 70));
		assertTrue(AreaMemory.shouldReplace(ev, 95.0, 95));
	}
}
