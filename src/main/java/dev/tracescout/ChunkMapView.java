package dev.tracescout;

/**
 * Where the full-screen chunk map is looking and how far it is zoomed: converts between screen pixels and world
 * positions, pans, and zooms around the cursor (the spot under the cursor stays put, like any map).
 *
 * <p>Zoom is continuous: {@link #zoomBy} scales by any factor, so a trackpad's many tiny scroll steps zoom
 * smoothly and a mouse wheel's notches zoom in clear steps. It goes from 16 screen pixels per chunk down to one
 * 2-pixel square per 32 x 32 chunks. Squares never get smaller than 2 pixels: zoomed out further, each square covers
 * more chunks instead (a power of two, see {@link #step} and ChunkAges#region), so the number of squares to draw stays
 * about the same at every zoom.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class ChunkMapView {
	/** Screen pixels per chunk at the old fixed zoom levels (kept for saved settings and the +/- buttons' feel). */
	private static final double[] LEVEL_PPC = {16, 12, 8, 6, 4, 3, 2, 1, 0.5, 0.25, 0.125, 0.0625};
	public static final int LEVELS = LEVEL_PPC.length;
	public static final double MAX_PPC = LEVEL_PPC[0], MIN_PPC = LEVEL_PPC[LEVELS - 1];
	/** Smallest square drawn, in screen pixels. */
	private static final double MIN_SQUARE = 2.0;

	/** The viewport on screen. */
	public int vx, vy, vw, vh;
	/** The world position at the middle of the viewport, in chunks (fractions allowed). */
	public double centreX, centreZ;
	private double ppc;

	/** A view at one of the old zoom levels (0 = closest). */
	public ChunkMapView(int level) {
		this.ppc = LEVEL_PPC[clampZoom(level)];
	}

	/** A view at this many screen pixels per chunk (clamped to the zoom range). */
	public static ChunkMapView atPpc(double ppc) {
		ChunkMapView v = new ChunkMapView(0);
		v.ppc = clampPpc(ppc);
		return v;
	}

	public static int clampZoom(int z) {
		return Math.max(0, Math.min(LEVELS - 1, z));
	}

	public static double clampPpc(double p) {
		if (Double.isNaN(p) || p <= 0) return LEVEL_PPC[5];
		return Math.max(MIN_PPC, Math.min(MAX_PPC, p));
	}

	/** The old zoom level closest to the current zoom (for settings saved by older versions). */
	public int zoom() {
		int best = 0;
		for (int i = 1; i < LEVELS; i++) {
			if (Math.abs(Math.log(LEVEL_PPC[i] / ppc)) < Math.abs(Math.log(LEVEL_PPC[best] / ppc))) best = i;
		}
		return best;
	}

	/** Screen pixels per chunk (below 1 when zoomed far out). */
	public double ppc() {
		return ppc;
	}

	/** Chunks per square side: 1 when a chunk is at least 2 pixels, else the smallest power of two that makes it so. */
	public int step() {
		int s = 1;
		while (s < 32 && ppc * s < MIN_SQUARE - 1e-9) s <<= 1;
		return s;
	}

	/** Screen pixels per square. */
	public double cellPx() {
		return ppc * step();
	}

	public void setViewport(int x, int y, int w, int h) {
		vx = x;
		vy = y;
		vw = Math.max(1, w);
		vh = Math.max(1, h);
	}

	/** Centre on a block position. */
	public void centreOnBlock(double x, double z) {
		centreX = x / 16.0;
		centreZ = z / 16.0;
	}

	public double screenX(double chunkX) {
		return vx + vw / 2.0 + (chunkX - centreX) * ppc;
	}

	public double screenY(double chunkZ) {
		return vy + vh / 2.0 + (chunkZ - centreZ) * ppc;
	}

	public double chunkX(double sx) {
		return centreX + (sx - vx - vw / 2.0) / ppc;
	}

	public double chunkZ(double sy) {
		return centreZ + (sy - vy - vh / 2.0) / ppc;
	}

	/** Moves the map by a mouse drag of (dx, dy) screen pixels: the ground follows the cursor. */
	public void pan(double dx, double dy) {
		centreX -= dx / ppc;
		centreZ -= dy / ppc;
	}

	/** Zooms by a factor (above 1 closer), keeping the spot under (sx, sy) where it is. Returns false at the limit. */
	public boolean zoomBy(double factor, double sx, double sy) {
		double next = clampPpc(ppc * factor);
		if (Math.abs(next - ppc) < 1e-12) return false;
		double wx = chunkX(sx), wz = chunkZ(sy);
		ppc = next;
		centreX = wx - (sx - vx - vw / 2.0) / ppc;
		centreZ = wz - (sy - vy - vh / 2.0) / ppc;
		return true;
	}

	/** One step in (dir > 0) or out (dir < 0), as the +/- buttons do, keeping the spot under (sx, sy). */
	public boolean zoomAt(double sx, double sy, int dir) {
		return zoomBy(dir > 0 ? 1.5 : 1 / 1.5, sx, sy);
	}

	/**
	 * Zoom for one scroll event. A mouse wheel sends 1 per notch; a trackpad sends many small fractions as the fingers
	 * move. Each unit of scroll zooms by 20%, so both feel natural; a single event is limited to 3 units.
	 */
	public boolean scrollZoom(double scroll, double sx, double sy) {
		if (scroll == 0 || Double.isNaN(scroll)) return false;
		double s = Math.max(-3, Math.min(3, scroll));
		return zoomBy(Math.pow(1.2, s), sx, sy);
	}

	public boolean contains(double sx, double sy) {
		return sx >= vx && sx < vx + vw && sy >= vy && sy < vy + vh;
	}

	/** "4 px per chunk", "1.5 px per chunk", "1 square = 8 x 8 chunks" (for the zoom label). */
	public String zoomLabel() {
		int st = step();
		if (st > 1) return "1 square = " + st + " x " + st + " chunks";
		return (ppc >= 10 ? String.valueOf(Math.round(ppc)) : String.format(java.util.Locale.ROOT, "%.1f", ppc)) + " px per chunk";
	}
}
