package dev.tracescout;

/**
 * Two chunk (or tile) coordinates packed into one long, for hash maps and sets.
 *
 * <p>Plain packing ({@code cx << 32 | cz}) hashes as {@code cx ^ cz} in Java, so every chunk on a diagonal shares a
 * hash: 4,225 chunks around a player had only 128 different hashes, and lookups crawled through long collision chains
 * (3 to 7 times slower). The packed value is therefore multiplied by a large odd constant, which scrambles the bits
 * (so hashes spread) and can be undone exactly by multiplying with its inverse. Nothing outside this class depends on
 * the layout: saved files store "x,z" text.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class ChunkKey {
	private ChunkKey() {}

	private static final long MIX = 0x9E3779B97F4A7C15L, UNMIX = 0xF1DE83E19937733DL; // MIX * UNMIX == 1 (mod 2^64)

	public static long of(int x, int z) {
		return (((long) x << 32) | (z & 0xFFFFFFFFL)) * MIX;
	}

	public static int x(long key) {
		return (int) ((key * UNMIX) >> 32);
	}

	public static int z(long key) {
		return (int) (key * UNMIX);
	}

	/** Scrambles a key that is never unpacked (only looked up), so it hashes well. */
	public static long spread(long packed) {
		return packed * MIX;
	}
}
