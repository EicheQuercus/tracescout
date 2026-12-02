package dev.tracescout;

import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * Reads a chunk section's block states straight from its packed storage, instead of one lookup per block. A section
 * keeps its 4,096 blocks as bit-packed indices into a small palette; reading the bits directly and resolving the
 * palette once is a few times faster than calling getBlockState for every block (see the "fast section reads"
 * setting).
 *
 * <p>Only the package-private {@code PalettedContainer.data} hop is reached by cached {@link Field} handles (found
 * once by type, 3 field reads per section, zero copies and zero re-encoding — never {@code pack()}, which re-encodes
 * all 4,096 blocks on every call). From there, public {@link Palette} and {@link SimpleBitStorage} methods are called
 * directly. If {@code data} changes on a future Minecraft version, the reader switches itself off for the session
 * (one warning in the log) and scans fall back to normal {@code getBlockState} reads.
 */
public final class SectionReader {
	private SectionReader() {}

	private static boolean probed = false, ok = false;
	private static int checks = 0;
	private static Field dataField, paletteField, storageField;

	/**
	 * A section's blocks resolved for fast reading: the palette's block states, the packed bit storage and the mask
	 * for one index. Null when the section cannot be read this way (the caller then uses getBlockState).
	 */
	public static final class View {
		final BlockState[] states;
		final long[] bits;
		final long mask;
		final int bpi;
		final int vpl;

		View(BlockState[] states, long[] bits, int bitsPerIndex) {
			this.states = states;
			this.bits = bits;
			this.bpi = bitsPerIndex;
			this.vpl = bitsPerIndex == 0 ? 0 : 64 / bitsPerIndex;
			this.mask = bitsPerIndex == 0 ? 0L : (1L << bitsPerIndex) - 1L;
		}

		/** The block state at section-local coordinates, read straight from the packed bits. */
		public BlockState stateAt(int x, int y, int z) {
			if (bpi == 0) return states[0];
			int i = index(x, y, z);
			return states[(int) ((bits[i / vpl] >>> ((i % vpl) * bpi)) & mask)];
		}

		/** The number of block states in the section's palette (1 for a uniform section). */
		public int paletteSize() {
			return states.length;
		}

		/** The palette's block state at an index from {@link #paletteIndexAt}. */
		public BlockState paletteState(int idx) {
			return states[idx];
		}

		/** True when the section holds a single block state (no packed bits). */
		public boolean isUniform() {
			return bpi == 0;
		}

		/** The palette index of the block state at section-local coordinates. */
		public int paletteIndexAt(int x, int y, int z) {
			if (bpi == 0) return 0;
			int i = index(x, y, z);
			return (int) ((bits[i / vpl] >>> ((i % vpl) * bpi)) & mask);
		}

		/**
		 * Returns an immutable copy safe to read on a background thread: {@code states} is already a fresh array per
		 * view, and {@code bits} is cloned so live block updates on the main thread cannot mutate it mid-scan.
		 */
		public View detach() {
			return bpi == 0 || bits == null ? this : new View(states, bits.clone(), bpi);
		}
	}

	/** The section-local index of a position: y is the high byte, z the middle nibble, x the low nibble. */
	static int index(int x, int y, int z) {
		return (y << 8) | (z << 4) | x;
	}

	/** One packed index from the bit storage: Minecraft keeps 64 / bitsPerIndex values per long. */
	static int indexValue(long[] bits, int bpi, int i) {
		int vpl = 64 / bpi;
		return (int) ((bits[i / vpl] >>> ((i % vpl) * bpi)) & ((1L << bpi) - 1L));
	}

	/** The section's blocks for fast reading, or null if they cannot be read this way. */
	public static View read(LevelChunkSection sec) {
		if (!probed) probe(sec);
		if (!ok) return null;
		try {
			PalettedContainer<BlockState> container = sec.getStates();
			Object data = dataField.get(container);
			if (data == null) return null;
			Palette<?> palette = (Palette<?>) paletteField.get(data);
			if (palette == null) return null;
			int size = palette.getSize();
			if (size < 1) return null;
			// A section of one block type (all water in an ocean) keeps no packed bits; resolve the single state and
			// skip the bit storage. It has no packing to check, so it does not use up the self-check budget.
			if (size == 1) {
				Object s = palette.valueFor(0);
				if (!(s instanceof BlockState st)) return null;
				return new View(new BlockState[] {st}, null, 0);
			}
			// More than 256 states means the section uses the global palette; fall back to normal getBlockState reads.
			if (size > 256) return null;
			Object storage = storageField.get(data);
			// Non-SimpleBitStorage sections (e.g. ZeroBitStorage) fall back for this section only.
			if (!(storage instanceof SimpleBitStorage sbs)) return null;
			long[] bits = sbs.getRaw();
			int bpi = sbs.getBits();
			if (bits == null || bpi <= 0) return null;
			BlockState[] states = new BlockState[size];
			for (int i = 0; i < size; i++) {
				Object s = palette.valueFor(i);
				if (!(s instanceof BlockState st)) return null;
				states[i] = st;
			}
			View v = new View(states, bits, bpi);
			if (checks < 8) {
				if (!selfCheck(sec, v)) return null;
				checks++;
			}
			return v;
		} catch (ReflectiveOperationException | RuntimeException e) {
			disable(e);
			return null;
		}
	}

	/**
	 * Compares the fast read against the normal one for every position, to catch a packing change in a future
	 * Minecraft version. The first sections read get checked; after that the storage is assumed stable.
	 */
	private static boolean selfCheck(LevelChunkSection sec, View v) {
		for (int y = 0; y < 16; y++)
			for (int z = 0; z < 16; z++)
				for (int x = 0; x < 16; x++) {
					BlockState a = v.stateAt(x, y, z);
					if (!a.equals(sec.getBlockState(x, y, z))) {
						disable(new IllegalStateException("fast section read disagrees with getBlockState at section-local " + x + "," + y + "," + z));
						return false;
					}
				}
		return true;
	}

	public static boolean working() {
		return probed && ok;
	}

	private static void probe(LevelChunkSection sec) {
		probed = true;
		try {
			PalettedContainer<BlockState> container = sec.getStates();
			dataField = findField(container.getClass(), "data");
			dataField.setAccessible(true);
			Object data = dataField.get(container);
			if (data == null) throw new IllegalStateException("PalettedContainer.data is null");
			for (Field f : data.getClass().getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers())) continue;
				if (paletteField == null && Palette.class.isAssignableFrom(f.getType())) {
					f.setAccessible(true);
					paletteField = f;
				} else if (storageField == null && BitStorage.class.isAssignableFrom(f.getType())) {
					f.setAccessible(true);
					storageField = f;
				}
			}
			if (paletteField == null || storageField == null) {
				throw new NoSuchFieldException("palette/storage fields not found in " + data.getClass().getName());
			}
			ok = true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			disable(e);
		}
	}

	private static Field findField(Class<?> c, String name) throws NoSuchFieldException {
		for (Class<?> k = c; k != null; k = k.getSuperclass()) {
			try {
				return k.getDeclaredField(name);
			} catch (NoSuchFieldException ignored) {
				// look in the parent class
			}
		}
		throw new NoSuchFieldException(name);
	}

	private static boolean warned = false;

	private static void disable(Throwable e) {
		if (!warned) {
			warned = true;
			TraceScoutClient.LOGGER.warn("Fast section reads are not available on this version; section scans fall back to the normal block lookups", e);
		}
		ok = false;
		probed = true;
	}
}
