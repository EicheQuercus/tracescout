package dev.tracescout;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reads the first entry and the size of a chunk section's block list ("palette"), for the palette method of new-chunk
 * detection (see {@link ChunkAges#sectionVote}). The primary path uses only public methods: bitsPerEntry() says how
 * big the palette is, and forEachInPalette() hands over its entries in order. Palettes larger than
 * ChunkAges.MAX_LINEAR_PALETTE cannot vote, and bitsPerEntry() > 4 means more than 16 entries, so those are not
 * enumerated (a global palette can hold ~29,000). If the public path is missing on a future Minecraft version, the
 * reader falls back to reflection: section.getStates() -> PalettedContainer.data -> Data.palette() ->
 * Palette.valueFor(0) / getSize(). If even that is missing, the reader switches itself off for the session (one
 * warning in the log) and the other methods carry on.
 */
public final class PaletteReader {
	private PaletteReader() {}

	private static boolean probed = false, ok = false, publicSeen = false;
	private static Method getStates, dataPalette, valueFor, getSize;
	private static Field dataField;

	/** {size, firstIsAir (1/0)} of a section's palette, or null if it cannot be read. */
	public static int[] read(LevelChunkSection sec) {
		try {
			int[] r = readPublic(sec);
			if (r != null) publicSeen = true;
			return r;
		} catch (RuntimeException | LinkageError e) {
			// the public path is missing or changed on this version; fall through to reflection
		}
		if (!probed) probe(sec);
		if (!ok) return null;
		try {
			Object container = getStates.invoke(sec);
			Object data = dataField.get(container);
			Object palette = dataPalette.invoke(data);
			int size = (Integer) getSize.invoke(palette);
			if (size < 1) return null;
			Object first = valueFor.invoke(palette, 0);
			if (!(first instanceof BlockState st)) return null;
			return new int[] {size, st.isAir() ? 1 : 0};
		} catch (ReflectiveOperationException | RuntimeException e) {
			disable(e);
			return null;
		}
	}

	/**
	 * The primary read, using only public methods. A uniform section has a single entry; a section whose palette is
	 * bigger than the voteable range is reported as such without enumerating it.
	 */
	private static int[] readPublic(LevelChunkSection sec) {
		int bpi = sec.getStates().bitsPerEntry();
		if (bpi == 0) return new int[] {1, 0}; // a single state cannot vote
		if (bpi > 4) return new int[] {ChunkAges.MAX_LINEAR_PALETTE + 1, 0}; // more than 16 entries cannot vote
		int[] count = {0};
		BlockState[] first = {null};
		sec.getStates().forEachInPalette(s -> {
			if (count[0] == 0) first[0] = s;
			count[0]++;
		});
		if (first[0] == null) return null;
		return new int[] {count[0], first[0].isAir() ? 1 : 0};
	}

	public static boolean working() {
		return publicSeen || (probed && ok);
	}

	public static boolean available() {
		return publicSeen || !probed || ok;
	}

	private static void probe(LevelChunkSection sec) {
		probed = true;
		try {
			getStates = sec.getClass().getMethod("getStates");
			Object container = getStates.invoke(sec);
			dataField = findField(container.getClass(), "data");
			dataField.setAccessible(true);
			Object data = dataField.get(container);
			dataPalette = data.getClass().getDeclaredMethod("palette");
			dataPalette.setAccessible(true);
			Object palette = dataPalette.invoke(data);
			Class<?> paletteType = Class.forName("net.minecraft.world.level.chunk.Palette");
			valueFor = paletteType.getMethod("valueFor", int.class);
			getSize = paletteType.getMethod("getSize");
			if (!paletteType.isInstance(palette)) throw new IllegalStateException("not a palette: " + palette.getClass());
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
			TraceScoutClient.LOGGER.warn("Palette reading is not available on this version; the palette method is off", e);
		}
		ok = false;
		probed = true;
	}
}
