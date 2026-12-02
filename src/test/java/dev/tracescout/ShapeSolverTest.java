package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShapeSolverTest {
	/** A small solid test world, 4x4 chunks wide, heights 0..40. Carve air into it, then scan chunks the way the mod does. */
	static final class World {
		final int size = 64, height = 40;
		final byte[] cls = new byte[size * size * height];

		World() {
			java.util.Arrays.fill(cls, ShapeSolver.SOLID);
		}

		void set(int x, int y, int z, byte c) {
			cls[(y * size + z) * size + x] = c;
		}

		void air(int x, int y, int z) {
			set(x, y, z, ShapeSolver.AIR);
		}

		byte get(int x, int y, int z) {
			if (x < 0 || z < 0 || x >= size || z >= size || y < 0 || y >= height) return ShapeSolver.OTHER;
			return cls[(y * size + z) * size + x];
		}

		/** Hits found by scanning one chunk (cx, cz), in world coordinates. */
		List<int[]> scan(int cx, int cz, ShapeSolver.Options o) {
			ShapeSolver s = new ShapeSolver();
			int base = 0, layers = height;
			s.reset(base, layers);
			for (int l = 0; l < layers; l++)
				for (int z = -ShapeSolver.PAD; z < 16 + ShapeSolver.PAD; z++)
					for (int x = -ShapeSolver.PAD; x < 16 + ShapeSolver.PAD; x++)
						s.set(l, x, z, get(cx * 16 + x, base + l, cz * 16 + z));
			List<ShapeSolver.Hit> out = new ArrayList<>();
			s.solve(o, out);
			List<int[]> hits = new ArrayList<>();
			for (ShapeSolver.Hit h : out) hits.add(new int[] {h.kind(), cx * 16 + h.x(), h.y(), cz * 16 + h.z()});
			return hits;
		}

		/** Hits from every chunk, like the mod scanning all loaded chunks. */
		List<int[]> scanAll(ShapeSolver.Options o) {
			List<int[]> all = new ArrayList<>();
			for (int cx = 0; cx < 4; cx++) for (int cz = 0; cz < 4; cz++) all.addAll(scan(cx, cz, o));
			return all;
		}
	}

	static ShapeSolver.Options opts() {
		ShapeSolver.Options o = new ShapeSolver.Options();
		o.yFrom = 2;
		o.yTo = 34;
		return o;
	}

	static long count(List<int[]> hits, int kind) {
		return hits.stream().filter(h -> h[0] == kind).count();
	}

	@Test
	void stripMineInsideOneChunk() {
		World w = new World();
		for (int x = 18; x < 32; x++) {
			w.air(x, 10, 24);
			w.air(x, 11, 24);
		}
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.STRIP));
	}

	@Test
	void stripMineAcrossChunkBorderIsFoundOnce() {
		World w = new World();
		// 12 long, from x=26 to x=37: 6 blocks in chunk 1 and 6 in chunk 2. The old solver could not see it at all.
		for (int x = 26; x < 38; x++) {
			w.air(x, 10, 24);
			w.air(x, 11, 24);
		}
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.STRIP));
	}

	@Test
	void shortTunnelIsIgnored() {
		World w = new World();
		for (int x = 20; x < 28; x++) {
			w.air(x, 10, 24);
			w.air(x, 11, 24);
		}
		assertEquals(0, count(w.scanAll(opts()), ShapeSolver.STRIP));
	}

	@Test
	void twoHighStaircaseIsFound() {
		World w = new World();
		for (int i = 0; i < 12; i++) {
			w.air(18 + i, 25 - i, 24);
			w.air(18 + i, 26 - i, 24);
		}
		assertTrue(count(w.scanAll(opts()), ShapeSolver.STAIR) >= 1);
	}

	@Test
	void walkableThreeHighStaircaseIsFound() {
		World w = new World();
		for (int i = 0; i < 12; i++) {
			for (int h = 0; h < 3; h++) w.air(18 + i, 25 - i + h, 24);
		}
		assertTrue(count(w.scanAll(opts()), ShapeSolver.STAIR) >= 1, "3-high staircases are what players actually dig");
	}

	@Test
	void staircaseAcrossChunkBorderIsFoundOnce() {
		World w = new World();
		for (int i = 0; i < 10; i++) {
			for (int h = 0; h < 3; h++) w.air(27 + i, 25 - i + h, 24);
		}
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.STAIR));
	}

	@Test
	void verticalShaftIsFound() {
		World w = new World();
		for (int y = 5; y < 20; y++) w.air(20, y, 20);
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.SHAFT));
	}

	@Test
	void twoByTwoShaftOnChunkEdgeIsFoundOnce() {
		World w = new World();
		for (int y = 5; y < 20; y++) {
			w.air(31, y, 20);
			w.air(32, y, 20);
			w.air(31, y, 21);
			w.air(32, y, 21);
		}
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.SHAFT));
	}

	@Test
	void wideTunnelAcrossChunkBorderIsFoundOnce() {
		World w = new World();
		for (int x = 26; x < 40; x++)
			for (int z = 23; z <= 25; z++)
				for (int y = 10; y <= 12; y++) w.air(x, y, z);
		assertEquals(1, count(w.scanAll(opts()), ShapeSolver.WIDE));
	}

	@Test
	void wideTunnelAtMaxMinLength15And16AcrossChunkBorderIsFoundOnce() {
		for (int len : new int[] {15, 16}) {
			for (int start = 20; start <= 34; start++) {
				World w = new World();
				for (int x = start; x < start + len; x++)
					for (int z = 23; z <= 25; z++)
						for (int y = 10; y <= 12; y++) w.air(x, y, z);
				ShapeSolver.Options o = opts();
				o.wideMin = len;
				assertEquals(1, count(w.scanAll(o), ShapeSolver.WIDE), "len=" + len + " start=" + start);
			}
		}
	}

	@Test
	void randomCavesDoNotLookLikeMines() {
		World w = new World();
		java.util.Random r = new java.util.Random(42);
		// blobby caves: random spheres of air
		for (int n = 0; n < 40; n++) {
			int cx = r.nextInt(64), cy = 5 + r.nextInt(28), cz = r.nextInt(64), rad = 2 + r.nextInt(3);
			for (int x = cx - rad; x <= cx + rad; x++)
				for (int y = cy - rad; y <= cy + rad; y++)
					for (int z = cz - rad; z <= cz + rad; z++)
						if ((x - cx) * (x - cx) + (y - cy) * (y - cy) + (z - cz) * (z - cz) <= rad * rad && x >= 0 && z >= 0 && x < 64 && z < 64)
							w.air(x, y, z);
		}
		List<int[]> hits = w.scanAll(opts());
		assertEquals(0, count(hits, ShapeSolver.STRIP));
		assertEquals(0, count(hits, ShapeSolver.STAIR));
	}
}
