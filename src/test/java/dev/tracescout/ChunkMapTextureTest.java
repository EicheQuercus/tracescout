package dev.tracescout;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;

/**
 * Checks the chunk map texture's pixel logic (the part that paints into the ABGR-packed buffer a
 * {@code NativeImage} RGBA texture uses): square and round layouts, chunk-age runs, the unknown
 * checker, the chunk-gap lines, and the ring.
 */
class ChunkMapTextureTest {

	private static final int C_OLD = 0xD0E09030, C_GAP = 0x90101010, C_UNKNOWN = 0x18FFFFFF, C_RING = 0xA0FFFFFF;

	private static int[] paint(int side, int cell, int radius, boolean round, boolean gaps,
	                           int[] runs, int runCount, int[] pattern, int patternCount) {
		int[] px = new int[side * side];
		ChunkMapTexture.paint(IntBuffer.wrap(px), side, cell, radius, round, gaps, runs, runCount, pattern, patternCount);
		return px;
	}

	@Test
	void abgrSwapsRedAndBlue() {
		assertEquals(0xD03090E0, ChunkMapTexture.abgr(C_OLD));
		assertEquals(0x18FFFFFF, ChunkMapTexture.abgr(C_UNKNOWN));
		assertEquals(0x90101010, ChunkMapTexture.abgr(C_GAP));
	}

	@Test
	void squareRunIsDrawnAsOneRectangle() {
		// radius 1 (3×3 chunks), 4 px per chunk: a 16×16 map, content from (2, 2) to (14, 14)
		int[] px = paint(16, 4, 1, false, false, new int[] {2, 6, 4, C_OLD}, 1, new int[0], 0);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[6 * 16 + 2]);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[6 * 16 + 5]);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[9 * 16 + 5]);
		assertEquals(0, px[6 * 16 + 6]); // just right of the run
		assertEquals(0, px[5 * 16 + 2]); // just above it
		assertEquals(0, px[10 * 16 + 2]); // just below it
		assertEquals(0, px[0]); // the 2 px margin
	}

	@Test
	void gapLinesMarkEveryChunkBorder() {
		int[] px = paint(16, 4, 1, false, true, new int[0], 0, new int[0], 0);
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[2 * 16 + 6]); // vertical gap, top of the content
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[13 * 16 + 6]); // vertical gap, bottom of the content
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[6 * 16 + 2]); // horizontal gap, left of the content
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[6 * 16 + 13]); // horizontal gap, right of the content
		assertEquals(0, px[2 * 16 + 2]); // a content corner is not a gap
		assertEquals(0, px[0 * 16 + 0]);
	}

	@Test
	void unknownCheckerSquaresAreDrawn() {
		int[] px = paint(16, 4, 1, false, false, new int[0], 0, new int[] {2, 2}, 1);
		assertEquals(ChunkMapTexture.abgr(C_UNKNOWN), px[2 * 16 + 2]);
		assertEquals(ChunkMapTexture.abgr(C_UNKNOWN), px[5 * 16 + 5]);
		assertEquals(0, px[2 * 16 + 6]); // just right of the square
	}

	@Test
	void roundMapClipsToTheCircle() {
		int[] full = {2, 2, 12, C_OLD, 2, 6, 12, C_OLD, 2, 10, 12, C_OLD};
		int[] px = paint(16, 4, 1, true, false, full, 3, new int[0], 0);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[8 * 16 + 8]); // the centre
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[3 * 16 + 8]); // one row down from the top, inside
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[2 * 16 + 8]); // the top row's middle is inside the circle
		assertEquals(0, px[2 * 16 + 2]); // the content corner is outside the circle
		assertEquals(0, px[0]); // the 2 px margin row is outside
	}

	@Test
	void ringPointsSittingOnTheRim() {
		int[] px = paint(16, 4, 1, true, false, new int[0], 0, new int[0], 0);
		assertEquals(ChunkMapTexture.abgr(C_RING), px[8 * 16 + 15]); // east point
		assertEquals(ChunkMapTexture.abgr(C_RING), px[15 * 16 + 8]); // south point
		assertEquals(0, px[8 * 16 + 8]); // the centre is not on the ring
	}

	@Test
	void gapsAreClippedToTheCircleOnARoundMap() {
		int[] px = paint(16, 4, 1, true, true, new int[0], 0, new int[0], 0);
		assertEquals(0, px[0]); // the margin row has no gaps
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[2 * 16 + 6]); // the top row's span includes x = 6
		assertEquals(ChunkMapTexture.abgr(C_GAP), px[8 * 16 + 6]); // the middle row has the vertical gap
	}

	@Test
	void squareRectClampsOutOfBoundsCoordinates() {
		// Coordinates extending past the texture edge (or negative) must clip safely instead of throwing.
		int[] px = paint(16, 4, 1, false, false, new int[] {-2, -2, 6, C_OLD, 14, 14, 10, C_OLD}, 2, new int[] {15, 15}, 1);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[0]);
		assertEquals(ChunkMapTexture.abgr(C_OLD), px[15 * 16 + 15]);
	}
}
