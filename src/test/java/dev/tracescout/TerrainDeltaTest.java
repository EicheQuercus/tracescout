package dev.tracescout;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainDeltaTest {
	@Test
	void samplePointsDeterministic() {
		assertArrayEquals(TerrainDelta.samplePoints(123, 4), TerrainDelta.samplePoints(123, 4));
	}

	@Test
	void samplePointsRespectCountAndBounds() {
		int[] pts = TerrainDelta.samplePoints(42, 3);
		assertEquals(9, pts.length); // 3 points x 3 coordinates
		for (int i = 0; i < pts.length; i += 3) {
			assertEquals(true, pts[i] >= -14 && pts[i] <= 14, "x in [-14,14]: " + pts[i]);
			assertEquals(true, pts[i + 1] >= -4 && pts[i + 1] <= 4, "y in [-4,4]: " + pts[i + 1]);
			assertEquals(true, pts[i + 2] >= -14 && pts[i + 2] <= 14, "z in [-14,14]: " + pts[i + 2]);
		}
	}

	@Test
	void samplePointsDifferPerSeed() {
		int[] a = TerrainDelta.samplePoints(1, 4);
		int[] b = TerrainDelta.samplePoints(2, 4);
		assertEquals(false, java.util.Arrays.equals(a, b));
	}

	@Test
	void closeHitsCluster() {
		List<int[]> hits = List.of(new int[] {10, 64, 10}, new int[] {11, 64, 12});
		assertEquals(1, TerrainDelta.clusterHits(hits));
	}

	@Test
	void farHitsDoNotCluster() {
		List<int[]> hits = List.of(new int[] {10, 64, 10}, new int[] {100, 64, 100});
		assertEquals(0, TerrainDelta.clusterHits(hits));
	}

	@Test
	void loneHitIsNoCluster() {
		List<int[]> hits = List.of(new int[] {10, 64, 10});
		assertEquals(0, TerrainDelta.clusterHits(hits));
	}

	@Test
	void twoSeparateClusters() {
		List<int[]> hits = List.of(
			new int[] {10, 64, 10}, new int[] {11, 64, 11},
			new int[] {50, 64, 50}, new int[] {51, 64, 52});
		assertEquals(2, TerrainDelta.clusterHits(hits));
	}

	@Test
	void clusterCentersAverage() {
		List<int[]> hits = List.of(new int[] {10, 64, 10}, new int[] {12, 64, 10});
		List<int[]> centers = TerrainDelta.clusterCenters(hits);
		assertEquals(1, centers.size());
		assertArrayEquals(new int[] {11, 64, 10}, centers.get(0));
	}

	@Test
	void clusterCentersFloorDivideNegativeCoordinates() {
		// truncating division would give {-10, -1, -10}; floor division gives {-11, -2, -11}
		List<int[]> hits = List.of(new int[] {-11, -1, -11}, new int[] {-10, -2, -10});
		List<int[]> centers = TerrainDelta.clusterCenters(hits);
		assertEquals(1, centers.size());
		assertArrayEquals(new int[] {-11, -2, -11}, centers.get(0));
	}

	@Test
	void clusterCentersDoesNotOverflowAtHighCoordinates() {
		List<int[]> hits = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			hits.add(new int[] {25_000_000 + (i % 2), 64, -25_000_000});
		}
		List<int[]> centers = TerrainDelta.clusterCenters(hits);
		assertEquals(1, centers.size());
		assertArrayEquals(new int[] {25_000_000, 64, -25_000_000}, centers.get(0));
	}

	@Test
	void clearForgetsCachedResults() {
		TerrainDelta.INSTANCE.clear();
		assertEquals(0, TerrainDelta.INSTANCE.clusterCount());
		assertTrue(TerrainDelta.INSTANCE.freshClusters(0, 0, System.currentTimeMillis()).isEmpty());
	}
}
