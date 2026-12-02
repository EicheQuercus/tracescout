package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LearningTest {
	@Test
	void falseAlarmsLowerTheTypesInThem() {
		Learning l = new Learning();
		l.mark(Map.of("tracescout:lit_cave", 9.0, "minecraft:chest", 1.0), false);
		assertTrue(l.factor("tracescout:lit_cave") < 0.8, "the type that made up most of the area drops most");
		assertTrue(l.factor("minecraft:chest") > 0.95 && l.factor("minecraft:chest") < 1.0);
		assertEquals(1.0, l.factor("minecraft:ender_chest"), "untouched types stay at 1");
	}

	@Test
	void realBasesRaiseThemAndLimitsHold() {
		Learning l = new Learning();
		for (int i = 0; i < 100; i++) l.mark(Map.of("minecraft:ender_chest", 5.0), true);
		assertEquals(Learning.MAX, l.factor("minecraft:ender_chest"));
		for (int i = 0; i < 100; i++) l.mark(Map.of("minecraft:ender_chest", 5.0), false);
		assertEquals(Learning.MIN, l.factor("minecraft:ender_chest"));
		assertEquals(200, l.marks());
	}

	@Test
	void savesAndLoads() {
		Learning l = new Learning();
		l.mark(Map.of("minecraft:barrel", 2.0), false);
		Learning m = new Learning();
		m.load(l.toData());
		assertEquals(l.factor("minecraft:barrel"), m.factor("minecraft:barrel"));
		assertEquals(1, m.changedTypes());
		Learning.Data bad = new Learning.Data();
		bad.factors.put("x", 50.0);
		m.load(bad);
		assertEquals(Learning.MAX, m.factor("x"), "out-of-range saved values are pulled back");
	}
}
