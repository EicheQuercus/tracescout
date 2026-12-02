package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkMapViewTest {
	/** Ages from a list of (chunk x, chunk z, age), through the same encode/load path saving uses. */
	private static ChunkAges ages(int[][] chunks) {
		Map<Long, byte[]> tiles = new HashMap<>();
		for (int[] c : chunks) {
			byte[] t = tiles.computeIfAbsent(ChunkAges.key(c[0] >> 5, c[1] >> 5), k -> new byte[1024]);
			t[((c[1] & 31) << 5) | (c[0] & 31)] = (byte) c[2];
		}
		ChunkAges a = new ChunkAges();
		a.loadData(ChunkAges.encode(tiles));
		return a;
	}

	@Test
	void oneChunkPerSquareIsTheAgesThemselves() {
		ChunkAges a = ages(new int[][] {{0, 0, ChunkAges.OLD}, {1, 0, ChunkAges.NEW}, {-1, -1, ChunkAges.NEW_GUESS}});
		byte[] g = a.region(-1, -1, 3, 2, 1);
		assertEquals(ChunkAges.NEW_GUESS, g[0], "(-1,-1)");
		assertEquals(ChunkAges.UNKNOWN, g[1], "(0,-1)");
		assertEquals(ChunkAges.OLD, g[3 + 1], "(0,0)");
		assertEquals(ChunkAges.NEW, g[3 + 2], "(1,0)");
	}

	@Test
	void zoomedOutSquaresShowTheMajorityAndKeepTrailsOnATie() {
		// one 4x4 square: 3 new, 1 old -> new; another: 1 new, 1 old -> old (a trail crossing it stays visible)
		ChunkAges a = ages(new int[][] {
			{0, 0, ChunkAges.NEW}, {1, 0, ChunkAges.NEW}, {2, 0, ChunkAges.NEW}, {3, 3, ChunkAges.OLD},
			{4, 0, ChunkAges.NEW}, {5, 1, ChunkAges.OLD}});
		byte[] g = a.region(0, 0, 2, 1, 4);
		assertEquals(ChunkAges.NEW, g[0]);
		assertEquals(ChunkAges.OLD, g[1]);
	}

	@Test
	void regionsWorkAcrossTileBordersAndNegativeCoordinates() {
		ChunkAges a = ages(new int[][] {{-33, -1, ChunkAges.OLD}, {31, 31, ChunkAges.OLD}, {32, 32, ChunkAges.NEW}, {1000, 1000, ChunkAges.OLD}});
		byte[] g = a.region(-40, -40, 120, 120, 1);
		assertEquals(ChunkAges.OLD, g[(-1 + 40) * 120 + (-33 + 40)]);
		assertEquals(ChunkAges.OLD, g[(31 + 40) * 120 + (31 + 40)]);
		assertEquals(ChunkAges.NEW, g[(32 + 40) * 120 + (32 + 40)]);
		byte[] far = a.region(0, 0, 4, 4, 512); // the whole history in a handful of squares
		assertEquals(ChunkAges.OLD, far[0], "chunks 0..511: two old, one new");
		assertEquals(ChunkAges.OLD, far[4 + 1], "chunk 1000,1000");
	}

	@Test
	void zoomingKeepsTheSpotUnderTheCursor() {
		ChunkMapView v = new ChunkMapView(4);
		v.setViewport(100, 0, 800, 500);
		v.centreOnBlock(12_345, -6_789);
		double sx = 731, sy = 87;
		double wx = v.chunkX(sx), wz = v.chunkZ(sy);
		for (int i = 0; i < 20; i++) {
			v.zoomAt(sx, sy, i < 10 ? -1 : 1);
			assertEquals(wx, v.chunkX(sx), 1e-6);
			assertEquals(wz, v.chunkZ(sy), 1e-6);
		}
	}

	@Test
	void screenAndWorldRoundTrip() {
		ChunkMapView v = new ChunkMapView(9);
		v.setViewport(0, 0, 640, 360);
		v.centreOnBlock(-100_000, 250_000);
		assertEquals(123.25, v.chunkX(v.screenX(123.25)), 1e-9);
		assertEquals(320.0, v.screenX(v.centreX), 1e-9, "the centre is in the middle");
		double before = v.chunkX(300);
		v.pan(40, 0);
		assertEquals(before, v.chunkX(340), 1e-9, "dragging moves the ground with the cursor");
	}

	@Test
	void zoomStopsAtTheEnds() {
		ChunkMapView v = new ChunkMapView(0);
		v.setViewport(0, 0, 100, 100);
		assertFalse(v.zoomAt(50, 50, 1), "already closest");
		assertEquals(16, v.cellPx());
		ChunkMapView far = new ChunkMapView(99);
		assertEquals(ChunkMapView.LEVELS - 1, far.zoom());
		assertEquals(32, far.step());
		assertTrue(far.zoomLabel().contains("32 x 32"));
	}

	@Test
	void trackpadScrollsZoomSmoothlyAndKeepTheCursorSpot() {
		ChunkMapView v = new ChunkMapView(5);
		v.setViewport(0, 0, 400, 300);
		double sx = 310, sy = 70, wx = v.chunkX(sx), wz = v.chunkZ(sy), before = v.ppc();
		for (int i = 0; i < 50; i++) v.scrollZoom(0.02, sx, sy); // 50 tiny trackpad events = one wheel notch
		assertEquals(before * 1.2, v.ppc(), 1e-6);
		assertEquals(wx, v.chunkX(sx), 1e-6);
		assertEquals(wz, v.chunkZ(sy), 1e-6);
		ChunkMapView w = new ChunkMapView(5);
		w.scrollZoom(1, 0, 0);
		assertEquals(before * 1.2, w.ppc(), 1e-9);
	}

	@Test
	void scrollZoomStopsAtTheLimitsAndStepGrowsWhenFar() {
		ChunkMapView v = new ChunkMapView(5);
		for (int i = 0; i < 500; i++) v.scrollZoom(-0.3, 10, 10);
		assertEquals(ChunkMapView.MIN_PPC, v.ppc(), 1e-12);
		assertEquals(32, v.step());
		assertFalse(v.scrollZoom(-1, 10, 10));
		for (int i = 0; i < 500; i++) v.scrollZoom(0.3, 10, 10);
		assertEquals(ChunkMapView.MAX_PPC, v.ppc(), 1e-12);
		assertEquals(1, v.step());
		assertFalse(v.scrollZoom(Double.NaN, 0, 0));
		assertTrue(v.cellPx() >= 2);
	}

	@Test
	void savedExactZoomRoundTrips() {
		ChunkMapView v = ChunkMapView.atPpc(2.7);
		assertEquals(2.7, v.ppc(), 1e-12);
		assertEquals(5, v.zoom()); // nearest old level is 3 px
		assertEquals(ChunkMapView.MIN_PPC, ChunkMapView.atPpc(1e-9).ppc(), 0);
	}
}
