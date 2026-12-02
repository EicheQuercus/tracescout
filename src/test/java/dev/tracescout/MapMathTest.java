package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapMathTest {
	@Test
	void mapCentresSitOnTheVanillaGrid() {
		assertEquals(0, MapMath.gridCentre(0, 0), "a 1:1 map made at 0,0 is centred at 0 and covers -64..63");
		assertEquals(0, MapMath.gridCentre(-64, 0));
		assertEquals(-128, MapMath.gridCentre(-65, 0), "the next map over");
		assertEquals(128, MapMath.gridCentre(64, 0));
		assertEquals(960, MapMath.gridCentre(0, 4), "a 1:16 map made at 0,0 is centred at 960 (covers -64..1983)");
		assertEquals(-1088, MapMath.gridCentre(-65, 4));
	}

	@Test
	void decodingIsWithinItsErrorForEveryScale() {
		Random r = new Random(1);
		for (int scale = 0; scale <= 4; scale++) {
			int s = MapMath.blocksPerPixel(scale);
			for (int i = 0; i < 20000; i++) {
				int centre = MapMath.gridCentre(r.nextInt(60_000_000) - 30_000_000, scale);
				int world = centre + r.nextInt(126 * s + 1) - 63 * s;
				int b = MapMath.encode(world, centre, scale);
				if (b == Integer.MIN_VALUE) continue;
				double err = Math.abs(MapMath.decode(b, centre, scale) - world);
				assertTrue(err <= MapMath.maxError(scale), "scale " + scale + " error " + err);
				if (b != 0) assertTrue(err <= 0.25 * s + 1e-9, "a quarter pixel away from the middle of the map");
			}
		}
	}

	@Test
	void oneFrameMarkerGivesTheExactCentre() {
		Random r = new Random(2);
		for (int scale = 0; scale <= 4; scale++) {
			int s = MapMath.blocksPerPixel(scale);
			for (int i = 0; i < 5000; i++) {
				int centreX = MapMath.gridCentre(r.nextInt(60_000_000) - 30_000_000, scale);
				int centreZ = MapMath.gridCentre(r.nextInt(60_000_000) - 30_000_000, scale);
				int fx = centreX + r.nextInt(120 * s) - 60 * s, fz = centreZ + r.nextInt(120 * s) - 60 * s; // the frame
				MapMath.Mark frame = new MapMath.Mark(MapMath.encode(fx, centreX, scale), MapMath.encode(fz, centreZ, scale));
				MapMath.Centre c = MapMath.solve(List.of(new MapMath.Ref(fx, fz)), List.of(frame), scale);
				assertNotNull(c);
				assertEquals(centreX, c.x(), "scale " + scale);
				assertEquals(centreZ, c.z(), "scale " + scale);
			}
		}
	}

	@Test
	void aBannerFarAcrossAZoomedOutMapComesOutRight() {
		int scale = 4, centreX = MapMath.gridCentre(-12_345, scale), centreZ = MapMath.gridCentre(98_765, scale);
		int frameX = centreX - 20, frameZ = centreZ + 5; // the map room
		int bannerX = centreX + 900, bannerZ = centreZ - 700; // a base almost 1000 blocks away
		MapMath.Centre c = MapMath.solve(List.of(new MapMath.Ref(frameX, frameZ)),
			List.of(new MapMath.Mark(MapMath.encode(frameX, centreX, scale), MapMath.encode(frameZ, centreZ, scale))), scale);
		assertNotNull(c);
		double x = MapMath.decode(MapMath.encode(bannerX, centreX, scale), c.x(), scale);
		double z = MapMath.decode(MapMath.encode(bannerZ, centreZ, scale), c.z(), scale);
		assertTrue(Math.abs(x - bannerX) <= 4 && Math.abs(z - bannerZ) <= 4, "within 4 blocks at 1:16: " + x + ", " + z);
	}

	@Test
	void severalFramesOfTheSameMapAgree() {
		int scale = 2, cx = MapMath.gridCentre(5000, scale), cz = MapMath.gridCentre(-5000, scale);
		int[][] frames = {{cx - 100, cz + 30}, {cx + 40, cz - 90}, {cx + 2, cz + 2}};
		List<MapMath.Ref> refs = new java.util.ArrayList<>();
		List<MapMath.Mark> marks = new java.util.ArrayList<>();
		for (int[] f : frames) {
			refs.add(new MapMath.Ref(f[0], f[1]));
			marks.add(new MapMath.Mark(MapMath.encode(f[0], cx, scale), MapMath.encode(f[1], cz, scale)));
		}
		MapMath.Centre c = MapMath.solve(refs, marks, scale);
		assertNotNull(c);
		assertEquals(cx, c.x());
		assertEquals(cz, c.z());
		assertEquals(3, c.support(), "every frame matched its own marker; the wrong pairings missed the grid");
	}

	@Test
	void aMarkerThatFitsNoGridIsNotUsed() {
		// a frame whose marker does not belong to it (a plugin map, a map of another dimension): no grid centre fits
		MapMath.Centre c = MapMath.solve(List.of(new MapMath.Ref(1000, 1000)), List.of(new MapMath.Mark(40, 40)), 0);
		assertNull(c, "1000 - 20 = 980 is not a 1:1 grid centre (those are multiples of 128)");
		assertNull(MapMath.solve(List.of(new MapMath.Ref(0, 0)), List.of(), 0), "no anchor, no answer");
	}

	@Test
	void markerTypes() {
		assertTrue(MapMath.isBannerType("minecraft:banner_red"));
		assertTrue(MapMath.isBannerType("minecraft:banner_white"));
		assertFalse(MapMath.isBannerType("minecraft:red_x"), "treasure maps' X is not a player's marker");
		assertFalse(MapMath.isBannerType("minecraft:mansion"), "explorer map targets are structures");
		assertTrue(MapMath.isFrameType("minecraft:frame"));
		assertTrue(MapMath.isPlayerType("minecraft:player"));
		assertFalse(MapMath.isPlayerType("minecraft:player_off_map"), "clamped to the edge, not a real position");
	}
}
