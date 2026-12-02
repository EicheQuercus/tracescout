package dev.tracescout;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class EntityScannerTest {
	@Test
	void computeHashChangesWhenVillagerSpotsChange() {
		EntityScanner s = new EntityScanner(Tracker.INSTANCE);
		int h1 = s.computeHash(List.of());
		s.setVillagerSpots(List.of(new BlockPos(10, 64, 20)));
		int h2 = s.computeHash(List.of());
		assertNotEquals(h1, h2);
	}

	@Test
	void computeHashIsStableWhenNothingChanges() {
		EntityScanner s = new EntityScanner(Tracker.INSTANCE);
		s.setVillagerSpots(List.of(new BlockPos(4, 70, -8)));
		assertEquals(s.computeHash(List.of()), s.computeHash(List.of()));
	}
}
