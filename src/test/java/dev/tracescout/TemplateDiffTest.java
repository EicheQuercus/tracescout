package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateDiffTest {
	private static final String HOUSE = "village/plains/houses/plains_small_house_1";

	private static TemplateIndex.Match house(TemplateIndex idx, TemplateIndexTest.World w) {
		TemplateIndex.Match best = null;
		for (TemplateIndex.Match m : w.scan(idx, new int[] {5_000_000})) {
			if (m.template.name.equals(HOUSE) && (best == null || m.agreed > best.agreed)) best = m;
		}
		return best;
	}

	@Test
	void theHousesOwnThingsAreDroppedAndAddedOnesStandOut() {
		TemplateIndex idx = TemplateIndexTest.index();
		TemplateIndexTest.World w = new TemplateIndexTest.World();
		w.place(HOUSE, 500, 70, 500, 2, false, id -> true);
		TemplateIndex.Match m = house(idx, w);
		TemplateDiff d = new TemplateDiff(idx, List.of(m));
		int[] s = m.signals();
		int own = 0;
		for (int i = 0; i < s.length; i += 4) {
			String placed = SignalKeys.groupKey(w.at(s[i], s[i + 1], s[i + 2]));
			if (placed.startsWith("minecraft:")) {
				assertEquals(TemplateDiff.DROP, d.verdict(s[i], s[i + 1], s[i + 2], placed), "the house's own " + placed);
				own++;
			}
		}
		assertTrue(own > 0);
		assertTrue(d.missing(w).isEmpty(), "nothing gone");
		// a player adds a bed and a furnace inside, and an ender chest
		int[] b = m.box();
		int cx = (b[0] + b[3]) / 2, cz = (b[2] + b[5]) / 2;
		assertEquals(TemplateDiff.ADDED, d.verdict(cx, 71, cz, "minecraft:bed"), "a bed a village would make, but not here");
		assertEquals(TemplateDiff.ADDED, d.verdict(cx, 71, cz, "minecraft:furnace"));
		assertEquals(TemplateDiff.KEEP, d.verdict(cx, 71, cz, "minecraft:ender_chest"), "counts in full anyway");
		assertEquals(TemplateDiff.KEEP, d.verdict(cx, 71, cz, "tracescout:villager_hall"), "not a block");
		assertEquals(TemplateDiff.KEEP, d.verdict(b[3] + 20, 71, cz, "minecraft:bed"), "outside the house: as before");
		assertTrue(Structures.playerMadeIn("village", TemplateDiff.ADDITION), "additions are never explained away");
	}

	@Test
	void aBrokenBedOrChestIsAVisit() {
		TemplateIndex idx = TemplateIndexTest.index();
		TemplateIndexTest.World w = new TemplateIndexTest.World();
		w.place(HOUSE, 0, 70, 0, 0, false, id -> true);
		TemplateIndex.Match m = house(idx, w);
		TemplateDiff d = new TemplateDiff(idx, List.of(m));
		int[] s = m.signals();
		List<int[]> broken = new ArrayList<>();
		for (int i = 0; i < s.length; i += 4) {
			String t = idx.signalType(s[i + 3]);
			if (t.equals("minecraft:bed") || t.equals("minecraft:chest") || t.equals("minecraft:crafting_table")) {
				w.set(s[i], s[i + 1], s[i + 2], "minecraft:air");
				broken.add(new int[] {s[i], s[i + 1], s[i + 2]});
			}
		}
		if (broken.isEmpty()) return; // (this house has none of those)
		assertEquals(broken.size(), d.missing(w).size());
	}

	@Test
	void aSymmetricHouseEndsUpAsOnePieceWithNothingMissing() {
		TemplateIndex idx = TemplateIndexTest.index();
		for (int rot = 0; rot < 4; rot++) {
			TemplateIndexTest.World w = new TemplateIndexTest.World();
			w.place(HOUSE, 10, 70, 20, rot, rot == 3, id -> true);
			List<TemplateIndex.Match> all = w.scan(idx, new int[] {5_000_000});
			List<TemplateIndex.Match> one = idx.resolve(all, w);
			assertEquals(1, one.size(), all.size() + " placements before");
			assertTrue(new TemplateDiff(idx, one).missing(w).isEmpty(), "the right turn was kept");
		}
	}

	@Test
	void onlySelfContainedPiecesSayWhatWasAdded() {
		TemplateIndex idx = TemplateIndexTest.index();
		final String addon = "trial_chambers/chamber/addon/c1_breeze";
		TemplateIndex.Template piece = null, house = null;
		for (TemplateIndex.Template t : idx.all()) {
			if (t.name.equals(addon)) piece = t;
			if (t.name.equals(HOUSE)) house = t;
		}
		assertTrue(house.leaf, "a village house holds no other piece");
		assertTrue(piece != null && !piece.leaf, "a chamber addon holds other pieces");
		TemplateIndexTest.World w = new TemplateIndexTest.World();
		TemplateIndexTest.loadFixtures();
		w.place(addon, 0, 70, 0, 0, false, id -> true);
		TemplateIndex.Match m = null;
		for (TemplateIndex.Match x : idx.resolve(w.scan(idx, new int[] {5_000_000}), w)) if (x.template.name.equals(addon)) m = x;
		int[] b = m.box();
		TemplateDiff d = new TemplateDiff(idx, List.of(m));
		assertEquals(TemplateDiff.KEEP, d.verdict((b[0] + b[3]) / 2, b[1] + 1, (b[2] + b[5]) / 2, "minecraft:chest"),
			"a chest in a chamber addon may belong to a piece of its own: judged as before");
	}

	@Test
	void aSmallPieceInsideABigOneIsNotItsRival() {
		assertTrue(TemplateIndex.overlap(new int[] {0, 0, 0, 30, 10, 30}, new int[] {5, 2, 5, 8, 4, 8}) >= 0.99);
		assertTrue(!TemplateIndex.similarSize(new int[] {0, 0, 0, 30, 10, 30}, new int[] {5, 2, 5, 8, 4, 8}));
		assertTrue(TemplateIndex.similarSize(new int[] {0, 0, 0, 9, 9, 9}, new int[] {1, 0, 1, 10, 9, 10}));
	}

	@Test
	void posRoundTrip() {
		int[][] coords = { {0,0,0}, {1,0,1}, {-1,-1,-1}, {1_000_000,7,1_000_000}, {-1_000_000,-1000,-999_999} };
		for (int[] c : coords) {
			long p = TemplateDiff.pos(c[0], c[1], c[2]);
			assertEquals(c[0], TemplateDiff.posX(p), "x round trip");
			assertEquals(c[2], TemplateDiff.posZ(p), "z round trip");
		}
	}
}
