package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkKeyTest {
	@Test
	void packingRoundTripsEverywhereInTheWorldAndBeyond() {
		Random r = new Random(9);
		int[] edges = {0, 1, -1, 1875000, -1875000, Integer.MAX_VALUE, Integer.MIN_VALUE};
		for (int x : edges) for (int z : edges) {
			long k = ChunkKey.of(x, z);
			assertEquals(x, ChunkKey.x(k));
			assertEquals(z, ChunkKey.z(k));
		}
		for (int i = 0; i < 100_000; i++) {
			int x = r.nextInt(), z = r.nextInt();
			long k = ChunkKey.of(x, z);
			assertEquals(x, ChunkKey.x(k));
			assertEquals(z, ChunkKey.z(k));
		}
	}

	@Test
	void chunksAroundAPlayerGetTheirOwnHashes() {
		Set<Integer> hashes = new HashSet<>();
		int n = 0;
		for (int x = -32; x <= 32; x++) for (int z = -32; z <= 32; z++) {
			hashes.add(Long.hashCode(ChunkKey.of(x + 1000, z - 500)));
			n++;
		}
		assertTrue(hashes.size() > n * 0.99, hashes.size() + " distinct hashes for " + n + " chunks (plain packing gave 128)");
	}

	@Test
	void savedChunkAgesStillReadTheSame() {
		// the saved form is "x,z" text, so the new packing reads files written by older versions
		ChunkAges a = new ChunkAges();
		java.util.Map<String, String> old = new java.util.HashMap<>();
		byte[] tile = new byte[1024];
		tile[(3 << 5) | 7] = ChunkAges.OLD;
		old.put("-2,5", java.util.Base64.getEncoder().encodeToString(tile));
		a.loadData(old);
		assertEquals(ChunkAges.OLD, a.get(-2 * 32 + 7, 5 * 32 + 3));
		assertEquals(old, ChunkAges.encode(a.snapshot()), "and writes the same text back");
	}
}
