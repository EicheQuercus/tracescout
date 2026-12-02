package dev.tracescout;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Snapshotting and diffing the signal blocks of a watched area. */
class AreaDiffTest {

	private static Tracker.ChunkData scannedChunk() {
		Tracker.ChunkData cd = new Tracker.ChunkData();
		cd.fastAt = 1;
		return cd;
	}

	/** A state with one scanned chunk per signal's position (other covering chunks are missing). */
	private static TrackerState stateWith(Tracker.Signal... signals) {
		TrackerState st = new TrackerState();
		for (Tracker.Signal s : signals) {
			int cx = Math.floorDiv(s.pos().getX(), 16), cz = Math.floorDiv(s.pos().getZ(), 16);
			Tracker.ChunkData cd = st.chunks.get(Util.key(cx, cz));
			if (cd == null) {
				cd = scannedChunk();
				st.chunks.put(Util.key(cx, cz), cd);
			}
			cd.fast = new ArrayList<>(cd.fast);
			cd.fast.add(s);
		}
		return st;
	}

	@Test
	void snapshotCountsSignalBlocksInRadius() {
		TrackerState st = new TrackerState();
		for (int cx = -3; cx <= 3; cx++) // all covering chunks scanned
			for (int cz = -3; cz <= 3; cz++)
				st.chunks.put(Util.key(cx, cz), scannedChunk());
		for (Tracker.Signal s : new Tracker.Signal[] {
			new Tracker.Signal(new BlockPos(0, 64, 0), "minecraft:chest", 2.0, 0, false),
			new Tracker.Signal(new BlockPos(2, 64, 0), "minecraft:chest", 2.0, 0, false),
			new Tracker.Signal(new BlockPos(10, 64, 10), "minecraft:shulker_box", 1.0, 0, false),
			new Tracker.Signal(new BlockPos(100, 64, 100), "minecraft:chest", 2.0, 0, false), // 100 blocks away
			new Tracker.Signal(new BlockPos(5, 64, 5), "tracescout:built_blocks", 1.0, 0, false) // not a block type
		}) {
			int cx = Math.floorDiv(s.pos().getX(), 16), cz = Math.floorDiv(s.pos().getZ(), 16);
			Tracker.ChunkData cd = st.chunks.get(Util.key(cx, cz));
			if (cd == null) {
				cd = scannedChunk();
				st.chunks.put(Util.key(cx, cz), cd);
			}
			cd.fast = new ArrayList<>(cd.fast);
			cd.fast.add(s);
		}
		Map<String, Integer> snap = AreaDiff.snapshot(st, 0, 64, 0);
		assertNotNull(snap);
		assertEquals(2, snap.get("minecraft:chest"));
		assertEquals(1, snap.get("minecraft:shulker_box"));
		assertEquals(2, snap.size());
	}

	@Test
	void snapshotIsNullWhileCoveringChunksAreMissing() {
		TrackerState st = stateWith(new Tracker.Signal(new BlockPos(0, 64, 0), "minecraft:chest", 2.0, 0, false));
		assertNull(AreaDiff.snapshot(st, 0, 64, 0)); // only 1 of the covering chunks is scanned
	}

	@Test
	void snapshotIsNullWhileACoveringChunkHasNotBeenFastScanned() {
		TrackerState st = new TrackerState();
		for (int cx = -3; cx <= 3; cx++)
			for (int cz = -3; cz <= 3; cz++)
				st.chunks.put(Util.key(cx, cz), scannedChunk());
		// chunk entry exists (e.g. from a block event or deep scan) but its fast scan has not run yet
		st.chunks.get(Util.key(0, 0)).fastAt = Tracker.NEVER;
		assertNull(AreaDiff.snapshot(st, 0, 64, 0));
	}

	@Test
	void snapshotCountsWhenAllCoveringChunksAreScanned() {
		TrackerState st = new TrackerState();
		for (int cx = -3; cx <= 3; cx++)
			for (int cz = -3; cz <= 3; cz++)
				st.chunks.put(Util.key(cx, cz), scannedChunk());
		st.chunks.get(Util.key(0, 0)).fast = List.of(new Tracker.Signal(new BlockPos(0, 64, 0), "minecraft:chest", 2.0, 0, false));
		Map<String, Integer> snap = AreaDiff.snapshot(st, 0, 64, 0);
		assertNotNull(snap);
		assertEquals(1, snap.get("minecraft:chest"));
	}

	@Test
	void diffOfEqualSnapshotsIsEmpty() {
		Map<String, Integer> m = Map.of("minecraft:chest", 2);
		assertTrue(AreaDiff.diff(m, new HashMap<>(m)).isEmpty());
	}

	@Test
	void diffFindsAddedRemovedAndUnchanged() {
		Map<String, Integer> before = new HashMap<>();
		before.put("minecraft:chest", 3);
		before.put("minecraft:shulker_box", 1);
		before.put("minecraft:furnace", 2);
		Map<String, Integer> after = new HashMap<>();
		after.put("minecraft:chest", 5); // +2
		after.put("minecraft:furnace", 2); // unchanged
		after.put("minecraft:bed", 1); // +1
		// shulker box is gone: -1
		List<AreaDiff.Change> d = AreaDiff.diff(before, after);
		assertEquals(3, d.size());
		assertEquals(new AreaDiff.Change("minecraft:chest", 2), d.get(0)); // biggest change first
		assertEquals(new AreaDiff.Change("minecraft:bed", 1), d.get(1)); // tie broken by name
		assertEquals(new AreaDiff.Change("minecraft:shulker_box", -1), d.get(2));
	}

	@Test
	void describeListsAdditionsFirstThenRemovals() {
		List<AreaDiff.Change> d = List.of(
			new AreaDiff.Change("minecraft:shulker_box", -1),
			new AreaDiff.Change("minecraft:chest", 2),
			new AreaDiff.Change("minecraft:bed", 1));
		assertEquals("+2 chests, +1 bed, -1 shulker box", AreaDiff.describe(d));
	}

	@Test
	void describeCapsAtFourTerms() {
		List<AreaDiff.Change> d = List.of(
			new AreaDiff.Change("minecraft:anvil", 1),
			new AreaDiff.Change("minecraft:beacon", 1),
			new AreaDiff.Change("minecraft:chest", 1),
			new AreaDiff.Change("minecraft:bed", 1),
			new AreaDiff.Change("minecraft:barrel", 1));
		assertEquals("+1 anvil, +1 beacon, +1 chest, +1 bed, …", AreaDiff.describe(d));
	}

	@Test
	void namePrettifiesBlockKeys() {
		assertEquals("shulker box", AreaDiff.name("minecraft:shulker_box"));
		assertEquals("double chest", AreaDiff.name("minecraft:double_chest"));
		assertEquals("chest", AreaDiff.name("minecraft:chest"));
	}
}
