package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkAgesTest {
	private static final int WINDOW = 600;

	@Test
	void flowingLiquidOnArrivalMeansOld() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 100, true);
		assertEquals(ChunkAges.OLD, a.get(0, 0));
		a.flowingUpdate(0, 0, 110, WINDOW);
		assertEquals(ChunkAges.OLD, a.get(0, 0), "an old chunk stays old even if liquid moves later");
	}

	@Test
	void liquidStartingToFlowSoonAfterArrivalMeansNew() {
		ChunkAges a = new ChunkAges();
		a.loaded(3, 4, 100, false);
		assertEquals(ChunkAges.UNKNOWN, a.get(3, 4));
		a.flowingUpdate(3, 4, 140, WINDOW);
		assertEquals(ChunkAges.NEW, a.get(3, 4));
	}

	@Test
	void lateLiquidSaysNothing() {
		ChunkAges a = new ChunkAges();
		a.loaded(1, 1, 0, false);
		a.flowingUpdate(1, 1, WINDOW + 1, WINDOW);
		assertEquals(ChunkAges.UNKNOWN, a.get(1, 1));
		a.flowingUpdate(9, 9, 5, WINDOW); // never seen arriving
		assertEquals(ChunkAges.UNKNOWN, a.get(9, 9));
	}

	@Test
	void blockUpdateBurstIsOnlyAGuess() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 0, false);
		for (int i = 0; i < 3; i++) a.blockUpdate(0, 0, 10, 200, 4);
		assertEquals(ChunkAges.UNKNOWN, a.get(0, 0));
		a.blockUpdate(0, 0, 10, 200, 4);
		assertEquals(ChunkAges.NEW_GUESS, a.get(0, 0));
		assertTrue(ChunkAges.isNew(a.get(0, 0)));
	}

	/** New land around the player with an old line of chunks through it. */
	private static ChunkAges newLandWithOldLine(int fromX, int toX, int z) {
		ChunkAges a = new ChunkAges();
		for (int x = -12; x <= 12; x++) {
			for (int zz = -12; zz <= 12; zz++) {
				boolean old = Math.abs(zz - z) <= 2 && x >= fromX && x <= toX; // a band 5 chunks wide, as a traveller loads
				a.loaded(x, zz, 0, old);
				if (!old) a.flowingUpdate(x, zz, 10, WINDOW);
			}
		}
		return a;
	}

	@Test
	void oldLineInNewLandIsATrail() {
		ChunkAges a = newLandWithOldLine(2, 11, 0);
		ChunkAges.Trail t = a.findTrail(0, 0, 16, 4, Double.NaN);
		assertNotNull(t);
		assertTrue(t.line());
		assertEquals(50, t.size());
		assertEquals(11, t.targetX(), "heads for the end further from the player");
		assertEquals(0, t.targetZ());
	}

	@Test
	void followerKeepsItsDirection() {
		ChunkAges a = newLandWithOldLine(-10, 10, 0);
		// standing in the middle, already heading west: keep going west
		ChunkAges.Trail t = a.findTrail(0, 0, 16, 4, Math.PI);
		assertNotNull(t);
		assertEquals(-10, t.targetX());
		t = a.findTrail(0, 0, 16, 4, 0.0);
		assertEquals(10, t.targetX());
	}

	@Test
	void aWestwardTrailEndDoesNotFlipTheFollowerBack() {
		// standing at or just past the west end of a slanted trail, the follower keeps heading west
		ChunkAges a = new ChunkAges();
		for (int x = -20; x <= 20; x++) {
			for (int z = -20; z <= 20; z++) {
				boolean old = Math.abs(z - x / 4) <= 2 && x >= -10 && x <= 10;
				a.loaded(x, z, 0, old);
				if (!old) a.flowingUpdate(x, z, 10, WINDOW);
			}
		}
		ChunkAges.Trail t = a.findTrail(-10, -2, 32, 4, Math.PI);
		assertNotNull(t);
		assertEquals(-10, t.targetX(), "standing exactly at the west end: keep heading for it");
		t = a.findTrail(-12, -2, 32, 4, Math.PI);
		assertNotNull(t);
		assertEquals(-10, t.targetX(), "just past the west end: still keep heading west");
	}

	@Test
	void oldBlobIsAPatchNotATrail() {
		ChunkAges a = new ChunkAges();
		for (int x = -12; x <= 12; x++) {
			for (int z = -12; z <= 12; z++) {
				boolean old = Math.abs(x - 6) <= 4 && Math.abs(z - 6) <= 4;
				a.loaded(x, z, 0, old);
				if (!old) a.flowingUpdate(x, z, 10, WINDOW);
			}
		}
		ChunkAges.Trail t = a.findTrail(0, 0, 16, 4, Double.NaN);
		assertNotNull(t);
		assertFalse(t.line());
		assertEquals(81, t.size());
	}

	@Test
	void mostlyOldLandHasNoTrail() {
		ChunkAges a = new ChunkAges();
		for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) a.loaded(x, z, 0, true);
		assertNull(a.findTrail(0, 0, 16, 4, Double.NaN));
		int[] c = a.counts(0, 0, 16);
		assertEquals(441, c[0]);
		assertEquals(0, c[1]);
	}

	@Test
	void pruneKeepsAgesButStopsRefiningFarChunks() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 0, false);
		a.loaded(500, 500, 0, false, ChunkAges.OLD);
		a.prune(0, 0, 256);
		assertEquals(ChunkAges.OLD, a.get(500, 500), "ages are kept for the trip");
		a.flowingUpdate(500, 500, 5, WINDOW);
		assertEquals(ChunkAges.OLD, a.get(500, 500), "but far chunks are no longer refined");
	}

	@Test
	void yourOwnNewChunksStayNewWhenTheyLoadAgain() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 0, false);
		a.flowingUpdate(0, 0, 10, WINDOW); // you generated it: new
		assertEquals(ChunkAges.NEW, a.get(0, 0));
		a.loaded(0, 0, 5000, true, ChunkAges.OLD); // you fly away and back: now it has flowing water and a saved palette
		assertEquals(ChunkAges.NEW, a.get(0, 0), "otherwise your own path would become an old-chunk trail");
	}

	@Test
	void savedAgesComeBackAndStay() {
		ChunkAges a = new ChunkAges();
		a.loaded(3, -7, 0, true);
		a.loaded(-40, 90, 0, false);
		a.flowingUpdate(-40, 90, 10, WINDOW);
		assertTrue(a.dirty());
		java.util.Map<String, String> data = a.toData();
		assertFalse(a.dirty());

		ChunkAges b = new ChunkAges();
		b.loadData(data);
		assertEquals(ChunkAges.OLD, b.get(3, -7));
		assertEquals(ChunkAges.NEW, b.get(-40, 90));
		assertEquals(2, b.size());
		b.loaded(-40, 90, 0, true); // arrives again in a later session
		assertEquals(ChunkAges.NEW, b.get(-40, 90));
		b.loadData(java.util.Map.of("bad", "!!!", "1,1", "short")); // damaged entries are skipped
		assertEquals(2, b.size());
	}

	@Test
	void gridMatchesAges() {
		ChunkAges a = new ChunkAges();
		a.loaded(1, 0, 0, true);
		a.loaded(-1, 1, 0, false);
		a.flowingUpdate(-1, 1, 2, WINDOW);
		byte[] g = a.grid(0, 0, 2); // 5x5, centre at index 12
		assertEquals(ChunkAges.OLD, g[2 * 5 + 3]);
		assertEquals(ChunkAges.NEW, g[3 * 5 + 1]);
		assertEquals(ChunkAges.UNKNOWN, g[12]);
	}

	@Test
	void negativeCoordinatesWork() {
		ChunkAges a = new ChunkAges();
		a.loaded(-30000, -1, 0, true);
		assertEquals(ChunkAges.OLD, a.get(-30000, -1));
		assertEquals(ChunkAges.UNKNOWN, a.get(-30000, 0));
	}

	@Test
	void countsStayRightAfterALongTrip() {
		ChunkAges a = new ChunkAges();
		for (int i = 0; i < 3000; i++) a.loaded(1000 + i, 1000, 0, true); // far away, more than the window holds
		for (int x = -2; x <= 2; x++) a.loaded(x, 0, 0, true);
		a.loaded(0, 3, 0, false);
		a.flowingUpdate(0, 3, 5, WINDOW);
		int[] c = a.counts(0, 0, 5);
		assertEquals(5, c[0]);
		assertEquals(1, c[1]);
	}

	@Test
	void sectionVotesFollowThePaletteOrder() {
		assertEquals(1, ChunkAges.sectionVote(true, false, 5), "air first although the corner is solid: built in placing order, new");
		assertEquals(-1, ChunkAges.sectionVote(false, false, 5), "a block first: rebuilt in position order when saved, old");
		assertEquals(0, ChunkAges.sectionVote(true, true, 5), "corner is air: both orders start with air, cannot tell");
		assertEquals(0, ChunkAges.sectionVote(false, false, 1), "a single kind of block says nothing");
		assertEquals(0, ChunkAges.sectionVote(true, false, 40), "big lists are rebuilt in position order even when new");
	}

	@Test
	void verdictNeedsAClearMajority() {
		assertEquals(ChunkAges.NEW, ChunkAges.verdict(5, 1));
		assertEquals(ChunkAges.OLD, ChunkAges.verdict(0, 3));
		assertEquals(ChunkAges.UNKNOWN, ChunkAges.verdict(3, 2));
		assertEquals(ChunkAges.UNKNOWN, ChunkAges.verdict(1, 0));
	}

	@Test
	void paletteAnswersDryChunks() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 0, false, ChunkAges.NEW);
		a.loaded(1, 0, 0, false, ChunkAges.OLD);
		assertEquals(ChunkAges.NEW, a.get(0, 0));
		assertEquals(ChunkAges.OLD, a.get(1, 0));
	}

	@Test
	void liquidWinsOverThePalette() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 0, true, ChunkAges.NEW); // flowing liquid on arrival: old, whatever the palette says
		assertEquals(ChunkAges.OLD, a.get(0, 0));
		a.loaded(1, 0, 0, false, ChunkAges.OLD);
		a.flowingUpdate(1, 0, 10, WINDOW); // liquid starts flowing: new after all
		assertEquals(ChunkAges.NEW, a.get(1, 0));
	}

	@Test
	void paletteSwitchesItselfOffWhenItKeepsDisagreeing() {
		ChunkAges a = new ChunkAges();
		a.loaded(50, 50, 0, false, ChunkAges.OLD); // decided by the palette alone
		for (int i = 0; i < 9; i++) {
			a.loaded(i, 0, 0, false, ChunkAges.OLD); // palette says old...
			a.flowingUpdate(i, 0, 10, WINDOW); //... but the liquid proves new, every time
		}
		assertFalse(a.paletteTrusted());
		assertEquals(ChunkAges.UNKNOWN, a.get(50, 50), "what the palette decided alone is forgotten");
		assertEquals(ChunkAges.NEW, a.get(0, 0), "liquid results stay");
		a.loaded(60, 60, 0, false, ChunkAges.NEW);
		assertEquals(ChunkAges.UNKNOWN, a.get(60, 60), "and it is not used any more");
	}

	@Test
	void agreeingPaletteStaysOn() {
		ChunkAges a = new ChunkAges();
		for (int i = 0; i < 20; i++) {
			a.loaded(i, 0, 0, false, ChunkAges.NEW);
			a.flowingUpdate(i, 0, 10, WINDOW);
			a.flowingUpdate(i, 0, 11, WINDOW); // repeated updates for one chunk count once
		}
		assertTrue(a.paletteTrusted());
		assertEquals(20, a.paletteChecks()[0]);
		assertEquals(0, a.paletteChecks()[1]);
	}

	@Test
	void scatteredMisjudgedChunksAreNoTrail() {
		// in single player about 40% of fresh chunks can look old one by one; chance groups are not trails
		java.util.Random rnd = new java.util.Random(7);
		for (double p : new double[] {0.25, 0.35, 0.45}) {
			for (int trial = 0; trial < 10; trial++) {
				ChunkAges a = new ChunkAges();
				for (int x = -32; x <= 32; x++) {
					for (int z = -32; z <= 32; z++) {
						boolean old = rnd.nextDouble() < p;
						a.loaded(x, z, 0, old);
						if (!old) a.flowingUpdate(x, z, 10, WINDOW);
					}
				}
				assertNull(a.findTrail(0, 0, 32, 4, Double.NaN), "noise " + p + " trial " + trial);
			}
		}
	}

	@Test
	void anArrivalFromBeforeTheChunkIsKnownIsIgnored() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 100, false); // the chunk arrives at tick 100
		a.flowingUpdate(0, 0, 50, WINDOW); // clock skew: earlier than the arrival
		assertEquals(ChunkAges.UNKNOWN, a.get(0, 0), "a liquid event from before the arrival is ignored");
	}

	@Test
	void aBlockUpdateFromBeforeTheArrivalIsIgnored() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 100, false);
		for (int i = 0; i < 4; i++) a.blockUpdate(0, 0, 50, 200, 4);
		assertEquals(ChunkAges.UNKNOWN, a.get(0, 0));
	}

	@Test
	void wipingEveryChunkForgetsTheTile() {
		ChunkAges a = new ChunkAges();
		a.loaded(64, 64, 0, false, ChunkAges.OLD); // alone in its tile, decided by the palette alone
		assertEquals(1, a.size());
		assertEquals(1, a.toData().size());
		for (int i = 0; i < 8; i++) {
			a.loaded(i, 0, 0, false, ChunkAges.OLD); // palette says old
			a.flowingUpdate(i, 0, 10, WINDOW); // liquid proves new: the palette is dropped every time
		}
		assertFalse(a.paletteTrusted());
		assertEquals(ChunkAges.UNKNOWN, a.get(64, 64), "what the palette decided alone is forgotten");
		assertFalse(a.toData().containsKey("2,2"), "a tile with no known chunks left is left out of the save");
		assertEquals(ChunkAges.NEW, a.get(7, 0), "liquid results stay");
	}

	@Test
	void aRealTrailIsFoundThroughScatteredNoise() {
		java.util.Random rnd = new java.util.Random(3);
		ChunkAges a = new ChunkAges();
		for (int x = -32; x <= 32; x++) {
			for (int z = -32; z <= 32; z++) {
				boolean band = Math.abs(z - x / 4) <= 3 && x >= -20 && x <= 28; // 7 wide, slanted
				boolean old = band ? rnd.nextDouble() > 0.1 : rnd.nextDouble() < 0.3;
				a.loaded(x, z, 0, old);
				if (!old) a.flowingUpdate(x, z, 10, WINDOW);
			}
		}
		ChunkAges.Trail t = a.findTrail(0, 0, 32, 4, Double.NaN);
		assertNotNull(t);
		assertTrue(t.line());
		assertTrue(Math.abs(t.targetX() - 28) <= 2 || Math.abs(t.targetX() + 20) <= 2, "ends at an end of the band: " + t);
	}

	@Test
	void distantPaletteOnlyChunkRevertsAfterPaletteDistrust() {
		ChunkAges a = new ChunkAges();
		a.loaded(0, 0, 100, false, ChunkAges.NEW);
		assertEquals(ChunkAges.NEW, a.get(0, 0));
		a.prune(200, 0, 128); // the player is far away; (0,0) must still be remembered
		for (int i = 0; i < 8; i++) a.loaded(300 + i, 300, 1000, true, ChunkAges.NEW);
		assertEquals(ChunkAges.UNKNOWN, a.get(0, 0), "distant palette-only chunk reverts to UNKNOWN once palette is distrusted");
	}

	@Test
	void loadDataSkipsAllUnknownTiles() {
		ChunkAges a = new ChunkAges();
		String emptyTile = java.util.Base64.getEncoder().encodeToString(new byte[1024]);
		a.loadData(java.util.Map.of("0,0", emptyTile));
		assertEquals(0, a.size());
		assertTrue(a.toData().isEmpty());
	}
}
