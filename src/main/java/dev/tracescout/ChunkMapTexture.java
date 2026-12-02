package dev.tracescout;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * The static part of the chunk map (the faint checker over unknown chunks, the chunk-age colours, the
 * chunk-gap lines, and the ring around a round map) drawn into one small GPU texture and drawn with a
 * single blit. The texture is only re-painted and re-uploaded when the chunk ages, the player's chunk,
 * or the map's settings change; in between, drawing the map base costs one texture blit instead of
 * hundreds of fills.
 */
public final class ChunkMapTexture {
	public static final Identifier ID = Identifier.fromNamespaceAndPath(TraceScoutClient.MOD_ID, "chunk_map");

	private static final ChunkMapTexture INSTANCE = new ChunkMapTexture();

	public static ChunkMapTexture instance() {
		return INSTANCE;
	}

	private static final int C_UNKNOWN_LIGHT = 0x18FFFFFF, C_GAP = 0x90101010, C_RING = 0xA0FFFFFF;

	private DynamicTexture tex;
	private int size;
	private int version, pcx, pcz, cell, radius;
	private boolean round, gaps, unknownPattern, newChunks, painted;

	private ChunkMapTexture() {}

	/**
	 * Draws the chunk map's static part at (ox, oy) on a side×side map: the faint checker over unknown
	 * chunks (the {@code pattern} squares), the chunk-age rectangles ({@code runs}: x, y, width, colour,
	 * relative to the map's corner), the chunk-gap lines, and the ring on a round map. The texture is
	 * re-painted and re-uploaded only when {@code version}, (pcx, pcz), or the settings changed.
	 */
	public void drawBase(GuiGraphicsExtractor g, int ox, int oy, int side,
	                     int[] runs, int runCount, int[] pattern, int patternCount,
	                     int cell, int radius, boolean round, boolean gaps,
	                     boolean unknownPattern, boolean newChunks,
	                     int version, int pcx, int pcz) {
		if (tex == null || tex.getPixels().isClosed() || size != side) {
			ensureTexture(side);
		}
		if (!painted || this.version != version || this.pcx != pcx || this.pcz != pcz
			|| this.cell != cell || this.radius != radius || this.round != round
			|| this.gaps != gaps || this.unknownPattern != unknownPattern || this.newChunks != newChunks) {
			this.version = version;
			this.pcx = pcx;
			this.pcz = pcz;
			this.cell = cell;
			this.radius = radius;
			this.round = round;
			this.gaps = gaps;
			this.unknownPattern = unknownPattern;
			this.newChunks = newChunks;
			painted = true;
			paint(tex.getPixels().getPixelBytes().order(ByteOrder.nativeOrder()).asIntBuffer(),
				side, cell, radius, round, gaps, runs, runCount, pattern, patternCount);
			tex.upload();
		}
		g.blit(ID, ox, oy, ox + side, oy + side, 0f, 1f, 0f, 1f);
	}

	/** Closes the texture (on client stop); the next draw re-creates and re-registers it. */
	public void close() {
		if (tex != null && !tex.getPixels().isClosed()) {
			tex.close();
		}
		tex = null;
		painted = false;
	}

	private void ensureTexture(int side) {
		if (tex != null && !tex.getPixels().isClosed()) {
			tex.close();
		}
		size = side;
		tex = new DynamicTexture("Trace Scout chunk map", side, side, false);
		painted = false;
		Minecraft.getInstance().getTextureManager().register(ID, tex);
	}

	/**
	 * Paints the static part of a side×side chunk map into {@code px} (ABGR-packed pixels, the layout of a
	 * {@link NativeImage} RGBA buffer): the faint checker over unknown chunks, the chunk-age rectangles,
	 * the chunk-gap lines, and the ring on a round map. Everything starts transparent.
	 */
	static void paint(IntBuffer px, int side, int cell, int radius, boolean round, boolean gaps,
	                 int[] runs, int runCount, int[] pattern, int patternCount) {
		IntBuffer p = px;
		p.clear();
		for (int i = 0; i < p.limit(); i++) p.put(i, 0);
		int n = 2 * radius + 1;
		int[] lo = null, hi = null;
		if (round) {
			lo = new int[side];
			hi = new int[side];
			double c = 2 + n * cell / 2.0, rad = n * cell / 2.0;
			for (int y = 0; y < side; y++) {
				double dy = y + 0.5 - c;
				if (dy * dy >= rad * rad) {
					lo[y] = 1;
					hi[y] = 0;
					continue;
				}
				double half = Math.sqrt(rad * rad - dy * dy);
				lo[y] = (int) Math.ceil(c - half);
				hi[y] = (int) Math.floor(c + half);
			}
		}
		for (int i = 0; i < patternCount; i++) {
			rect(p, side, pattern[i * 2], pattern[i * 2 + 1], cell, cell, C_UNKNOWN_LIGHT, lo, hi);
		}
		for (int i = 0; i < runCount; i++) {
			rect(p, side, runs[i * 4], runs[i * 4 + 1], runs[i * 4 + 2], cell, runs[i * 4 + 3], lo, hi);
		}
		if (gaps && cell >= 3) {
			int w = n * cell;
			for (int i = 1; i < n; i++) {
				int pos = 2 + i * cell;
				rect(p, side, pos, 2, 1, w, C_GAP, lo, hi);
				rect(p, side, 2, pos, w, 1, C_GAP, lo, hi);
			}
		}
		if (round) {
			double c = side / 2.0, rad = c - 1;
			for (int a = 0; a < 96; a++) {
				double ang = a * Math.PI * 2 / 96;
				int x = (int) Math.round(c + Math.cos(ang) * rad), y = (int) Math.round(c + Math.sin(ang) * rad);
				if (x >= 0 && y >= 0 && x < side && y < side) p.put(y * side + x, abgr(C_RING));
			}
		}
	}

	private static void rect(IntBuffer p, int side, int x0, int y0, int w, int h, int argb, int[] lo, int[] hi) {
		int col = abgr(argb);
		int x1 = x0 + w, y1 = y0 + h;
		if (lo == null) {
			int ya = Math.max(0, y0), yb = Math.min(side, y1);
			int xa = Math.max(0, x0), xb = Math.min(side, x1);
			for (int y = ya; y < yb; y++) {
				int row = y * side;
				for (int x = xa; x < xb; x++) p.put(row + x, col);
			}
			return;
		}
		for (int y = Math.max(0, y0); y < Math.min(side, y1); y++) {
			int a = Math.max(0, Math.max(x0, lo[y])), b = Math.min(side, Math.min(x1, hi[y]));
			int row = y * side;
			for (int x = a; x < b; x++) p.put(row + x, col);
		}
	}

	/** ARGB to the ABGR packing of a {@link NativeImage} RGBA buffer (red and blue swapped). */
	static int abgr(int argb) {
		return (argb & 0xFF000000) | ((argb & 0x00FF0000) >>> 16) | (argb & 0x0000FF00) | ((argb & 0x000000FF) << 16);
	}
}
