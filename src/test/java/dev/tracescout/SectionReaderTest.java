package dev.tracescout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.level.block.state.BlockState;

import org.junit.jupiter.api.Test;

/** Checks the section index packing, the bit unpacking, and the palette accessors (no Minecraft behavior is needed). */
class SectionReaderTest {
	@Test
	void indexIsYHighZMiddleXLow() {
		assertEquals(0, SectionReader.index(0, 0, 0));
		assertEquals(1, SectionReader.index(1, 0, 0));
		assertEquals(16, SectionReader.index(0, 0, 1));
		assertEquals(256, SectionReader.index(0, 1, 0));
		assertEquals(4095, SectionReader.index(15, 15, 15));
		for (int x = 0; x < 16; x++)
			for (int y = 0; y < 16; y++)
				for (int z = 0; z < 16; z++)
					assertEquals((y << 8) | (z << 4) | x, SectionReader.index(x, y, z), "x=" + x + " y=" + y + " z=" + z);
	}

	@Test
	void unpackInvertsPacking() {
		for (int bpi = 1; bpi <= 8; bpi++) {
			int vpl = 64 / bpi;
			long[] bits = new long[512];
			for (int i = 0; i < 4096; i++) {
				int value = (i * 7) & ((1 << bpi) - 1);
				bits[i / vpl] |= (long) value << ((i % vpl) * bpi);
			}
			for (int i = 0; i < 4096; i++) {
				int value = (i * 7) & ((1 << bpi) - 1);
				assertEquals(value, SectionReader.indexValue(bits, bpi, i), "bpi=" + bpi + " i=" + i);
			}
		}
	}

	@Test
	void paletteAccessorsMatchStateAt() {
		// packed view: each position's palette index comes straight from the bits
		for (int bpi = 1; bpi <= 8; bpi++) {
			int vpl = 64 / bpi;
			long[] bits = new long[512];
			for (int i = 0; i < 4096; i++) {
				int value = (i * 7) & ((1 << bpi) - 1);
				bits[i / vpl] |= (long) value << ((i % vpl) * bpi);
			}
			BlockState[] states = new BlockState[1 << bpi];
			SectionReader.View v = new SectionReader.View(states, bits, bpi);
			assertFalse(v.isUniform());
			assertEquals(states.length, v.paletteSize());
			for (int x = 0; x < 16; x++)
				for (int y = 0; y < 16; y++)
					for (int z = 0; z < 16; z++) {
						int i = (y << 8) | (z << 4) | x;
						int value = (i * 7) & ((1 << bpi) - 1);
						assertEquals(value, v.paletteIndexAt(x, y, z), "bpi=" + bpi + " i=" + i);
						assertEquals(states[value], v.paletteState(v.paletteIndexAt(x, y, z)));
						assertEquals(states[value], v.stateAt(x, y, z));
					}
		}
		// uniform view: no bits, one state, every position maps to palette index 0
		BlockState[] single = new BlockState[1];
		SectionReader.View u = new SectionReader.View(single, null, 0);
		assertTrue(u.isUniform());
		assertEquals(1, u.paletteSize());
		for (int x = 0; x < 16; x++)
			for (int y = 0; y < 16; y++)
				for (int z = 0; z < 16; z++) {
					assertEquals(0, u.paletteIndexAt(x, y, z));
					assertEquals(single[0], u.paletteState(0));
					assertEquals(single[0], u.stateAt(x, y, z));
				}
	}

	@Test
	void detachClonesPackedBits() {
		long[] bits = new long[256];
		bits[0] = 0x1234_5678L;
		BlockState[] states = new BlockState[16];
		SectionReader.View orig = new SectionReader.View(states, bits, 4);
		SectionReader.View copy = orig.detach();
		int before = copy.paletteIndexAt(0, 0, 0);
		bits[0] ^= 0xFFFF_FFFFL;
		assertEquals(before, copy.paletteIndexAt(0, 0, 0), "detached view must not see later mutations to live bits");

		SectionReader.View uniform = new SectionReader.View(new BlockState[1], null, 0);
		assertEquals(uniform, uniform.detach(), "uniform view has no bits array to clone");
	}
}
