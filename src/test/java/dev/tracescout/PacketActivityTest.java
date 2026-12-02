package dev.tracescout;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PacketActivityTest {
	@Test
	void containerLidsOpeningAreStorageInUse() {
		assertNotNull(PacketActivity.blockEventKind("minecraft:chest", 1, 1));
		assertNotNull(PacketActivity.blockEventKind("minecraft:trapped_chest", 1, 2), "a second viewer");
		assertNotNull(PacketActivity.blockEventKind("minecraft:ender_chest", 1, 1));
		assertNotNull(PacketActivity.blockEventKind("minecraft:red_shulker_box", 1, 1));
		assertNotNull(PacketActivity.blockEventKind("minecraft:shulker_box", 1, 1));
		assertTrue(PacketActivity.isBarrelOpening("minecraft:barrel", true));
		assertFalse(PacketActivity.isBarrelOpening("minecraft:barrel", false), "closing is not a new visit");
	}

	@Test
	void closingRedstoneAndBellsAreNotActivity() {
		assertNull(PacketActivity.blockEventKind("minecraft:chest", 1, 0), "the lid closing");
		assertNull(PacketActivity.blockEventKind("minecraft:piston", 0, 1), "redstone runs whenever a chunk is loaded");
		assertNull(PacketActivity.blockEventKind("minecraft:sticky_piston", 1, 1));
		assertNull(PacketActivity.blockEventKind("minecraft:bell", 1, 2));
		assertNull(PacketActivity.blockEventKind("minecraft:note_block", 0, 0));
		assertNull(PacketActivity.blockEventKind(null, 1, 1));
	}

	@Test
	void onlyPlayerCausedLevelEventsAreUsed() {
		assertEquals("Anvil used", PacketActivity.levelEventKind(1030));
		assertNotNull(PacketActivity.levelEventKind(1042));
		assertNotNull(PacketActivity.levelEventKind(1044));
		assertNotNull(PacketActivity.levelEventKind(3003));
		assertNull(PacketActivity.levelEventKind(1023), "a wither spawn is a world event, handled elsewhere");
		assertNull(PacketActivity.levelEventKind(2001), "block break particles: already seen as the block update");
		assertNull(PacketActivity.levelEventKind(1031), "an anvil landing can be a falling block, not a person");
		assertTrue(PacketActivity.wantsLevelEvent(PacketActivity.EV_PORTAL_FRAME_FILLED));
		assertFalse(PacketActivity.wantsLevelEvent(1000), "dispensers fire on their own");
	}

	@Test
	void theBreakerIsRememberedForAWhile() {
		PacketActivity a = new PacketActivity();
		a.noteBreaking(42L, "Steve", 1000);
		assertEquals("Steve", a.breakerAt(42L, 1000 + PacketActivity.BREAK_MEMORY_MS));
		assertNull(a.breakerAt(42L, 1001 + PacketActivity.BREAK_MEMORY_MS), "too long ago to be sure");
		assertNull(a.breakerAt(43L, 1000), "another block");
		a.noteBreaking(42L, "Alex", 2000);
		assertEquals("Alex", a.breakerAt(42L, 2000), "the latest breaker wins");
	}

	@Test
	void breakMemoryStaysSmall() {
		PacketActivity a = new PacketActivity();
		for (long i = 0; i < 5000; i++) a.noteBreaking(i, "p", 0);
		assertNull(a.breakerAt(0L, 0), "the oldest were dropped");
		assertEquals("p", a.breakerAt(4999L, 0));
	}

	@Test
	void repeatsInOneSpotAreOneSignal() {
		PacketActivity a = new PacketActivity();
		assertTrue(a.add(100, 64, 100, PacketActivity.STORAGE, 3, 0));
		int v = a.version();
		assertFalse(a.add(101, 65, 101, PacketActivity.STORAGE, 3, 5000), "same chest wall, a moment later: a refresh");
		assertEquals(v, a.version(), "a refresh does not force the areas to be recomputed");
		assertTrue(a.add(101, 65, 101, PacketActivity.WORKSTATION, 2, 5000), "a different kind in the same spot is separate");
		assertEquals(2, a.size());
	}

	@Test
	void activityFadesAfterItsTime() {
		PacketActivity a = new PacketActivity();
		a.add(0, 64, 0, PacketActivity.MINING, 1, 0);
		a.add(50, 64, 0, PacketActivity.MINING, 1, 60_000);
		assertTrue(a.expire(120_001, 120_000));
		assertEquals(1, a.size());
		assertFalse(a.expire(120_002, 120_000), "nothing else to forget");
	}

	@Test
	void theSignalListIsCapped() {
		PacketActivity a = new PacketActivity();
		for (int i = 0; i < 1000; i++) a.add(i * 8, 64, 0, PacketActivity.STORAGE, 3, i);
		assertEquals(300, a.size());
		assertEquals(999 * 8, a.signals().get(299).x(), "the newest are kept");
	}
}
