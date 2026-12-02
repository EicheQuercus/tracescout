package dev.tracescout;

import java.util.Arrays;
import java.util.List;

/**
 * Finds player-dug shapes in a small grid of block classes: 1x2 strip mines, diagonal staircases, vertical shafts and
 * 3x3 tunnels. It knows nothing about Minecraft, which keeps it fast (plain arrays) and testable on its own.
 *
 * The grid covers one chunk plus a {@link #PAD} block border on every side, for a range of heights ("layers").
 * The border lets a tunnel that crosses a chunk edge be seen whole: each shape is reported only by the chunk that
 * holds its middle, so it is found once, whatever chunk it starts in.
 * Block classes: AIR, SOLID (blocks movement), LADDER, OTHER (water, plants, unknown,...).
 */
public final class ShapeSolver {
	public static final byte OTHER = 0, AIR = 1, SOLID = 2, LADDER = 3;
	public static final int STRIP = 0, STAIR = 1, SHAFT = 2, WIDE = 3;
	/** Border around the chunk. Half the longest minimum length (16) so any shape's middle-to-end fits. */
	public static final int PAD = 8;
	public static final int G = 16 + 2 * PAD;
	private static final int PLANE = G * G;

	/** A detected shape. x and z are chunk-local (0..15), y is a world height. */
	public record Hit(int kind, int x, int y, int z) {}

	public static final class Options {
		public boolean strip = true, stair = true, shaft = true, wide = true;
		public int stripMin = 12, stairMin = 8, shaftMin = 10, wideMin = 12;
		public int yFrom, yTo; // heights to judge (inclusive); the grid must reach 1 layer below and 3 layers above
	}

	private byte[] grid = new byte[0];
	/**
	 * Per-cell flags (strip along x/z, stair along x/z, wide along x/z) tagged with the number of the solve that set
	 * them. A flag only counts when its tag matches the current solve, so the array never has to be cleared.
	 */
	private int[] marks = new int[0];
	private int gen = 0;
	/** Which flags occur anywhere in each layer, so chain walks can skip layers that have none (most of them). */
	private int[] layerFlags = new int[0];
	private static final int F_STRIP_A = 1, F_STRIP_B = 2, F_STAIR_A = 4, F_STAIR_B = 8, F_WIDE_A = 16, F_WIDE_B = 32;
	private static final int FLAG_BITS = 6, FLAG_MASK = (1 << FLAG_BITS) - 1;
	private int layers;
	private int y0;

	public int layers() {
		return layers;
	}

	public int baseY() {
		return y0;
	}

	/** Clears the grid to OTHER and prepares it for {@code layerCount} layers starting at world height {@code baseY}. */
	public void reset(int baseY, int layerCount) {
		this.y0 = baseY;
		this.layers = layerCount;
		int n = layerCount * PLANE;
		if (grid.length < n) grid = new byte[n];
		Arrays.fill(grid, 0, n, OTHER);
	}

	/** Sets the class of a cell: layer index, x and z in -PAD..15+PAD. */
	public void set(int layer, int x, int z, byte cls) {
		grid[idx(layer, x, z)] = cls;
	}

	/** Sets a run of cells along x in one call (x.. x+count-1). Used when copying a whole row. */
	public void fillRow(int layer, int x, int z, int count, byte cls) {
		int i = idx(layer, x, z);
		Arrays.fill(grid, i, i + count, cls);
	}

	public byte get(int layer, int x, int z) {
		return grid[idx(layer, x, z)];
	}

	private static int idx(int layer, int x, int z) {
		return (layer * G + (z + PAD)) * G + (x + PAD);
	}

	private boolean solid(int ly, int x, int z) {
		return grid[idx(ly, x, z)] == SOLID;
	}

	private boolean air(int ly, int x, int z) {
		return grid[idx(ly, x, z)] == AIR;
	}

	private boolean open(int ly, int x, int z) {
		byte c = grid[idx(ly, x, z)];
		return c == AIR || c == LADDER;
	}

	private static boolean inChunk(int v) {
		return v >= 0 && v < 16;
	}

	/** Runs all enabled checks and appends what it found to {@code out}. */
	public void solve(Options o, List<Hit> out) {
		int lo = Math.max(1, o.yFrom - y0);
		int hi = Math.min(layers - 4, o.yTo - y0);
		if (hi < lo) return;
		int cells = layers * PLANE;
		if (marks.length < cells) {
			marks = new int[cells];
			gen = 0;
		}
		gen++;
		if (layerFlags.length < layers) layerFlags = new int[layers];
		Arrays.fill(layerFlags, 0, layers, 0);
		if (gen >= (1 << (31 - FLAG_BITS))) { // the tag would overflow: start over with a clean array
			Arrays.fill(marks, 0);
			gen = 1;
		}
		if (o.strip || o.stair) {
			int from = -PAD + 1, to = 15 + PAD - 1; // walls need one cell on each side
			for (int ly = lo; ly <= hi; ly++) {
				for (int z = from; z <= to; z++) {
					for (int x = from; x <= to; x++) {
						if (!air(ly, x, z) || !air(ly + 1, x, z) || !solid(ly - 1, x, z)) continue;
						int i = idx(ly, x, z);
						// corridor along x has its walls on the z sides (A); along z, on the x sides (B)
						boolean wallsA = solid(ly, x, z - 1) && solid(ly, x, z + 1) && solid(ly + 1, x, z - 1) && solid(ly + 1, x, z + 1);
						boolean wallsB = solid(ly, x - 1, z) && solid(ly, x + 1, z) && solid(ly + 1, x - 1, z) && solid(ly + 1, x + 1, z);
						if (!wallsA && !wallsB) continue;
						boolean roof2 = solid(ly + 2, x, z);
						// a walkable staircase needs 3 blocks of headroom; a dug one then has its roof one block higher
						boolean roof3 = !roof2 && air(ly + 2, x, z) && solid(ly + 3, x, z);
						int f = 0;
						if (wallsA && roof2) f |= F_STRIP_A;
						if (wallsB && roof2) f |= F_STRIP_B;
						if (wallsA && (roof2 || (roof3 && solid(ly + 2, x, z - 1) && solid(ly + 2, x, z + 1)))) f |= F_STAIR_A;
						if (wallsB && (roof2 || (roof3 && solid(ly + 2, x - 1, z) && solid(ly + 2, x + 1, z)))) f |= F_STAIR_B;
						if (f != 0) setFlags(i, f);
					}
				}
			}
			if (o.strip) {
				chains(F_STRIP_A, 0, lo, hi, 0, o.stripMin, STRIP, out);
				chains(F_STRIP_B, 1, lo, hi, 0, o.stripMin, STRIP, out);
			}
			if (o.stair) {
				for (int slope = -1; slope <= 1; slope += 2) {
					chains(F_STAIR_A, 0, lo, hi, slope, o.stairMin, STAIR, out);
					chains(F_STAIR_B, 1, lo, hi, slope, o.stairMin, STAIR, out);
				}
			}
		}
		if (o.shaft) shafts(lo, hi, o.shaftMin, out);
		if (o.wide) wideTunnels(lo, hi, o.wideMin, out);
	}

	private void setFlags(int i, int f) {
		layerFlags[i / PLANE] |= f;
		int m = marks[i];
		int have = (m >>> FLAG_BITS) == gen ? m & FLAG_MASK : 0;
		marks[i] = (gen << FLAG_BITS) | have | f;
	}

	private boolean flag(int i, int f) {
		int m = marks[i];
		return (m >>> FLAG_BITS) == gen && (m & f) != 0;
	}

	/** Cell of a line along one axis: axis 0 runs along x (fixed = z), axis 1 runs along z (fixed = x). */
	private static int at(int axis, int ly, int along, int fixed) {
		return axis == 0 ? idx(ly, along, fixed) : idx(ly, fixed, along);
	}

	/**
	 * Walks chains of valid cells along one axis, rising {@code slope} blocks per step (0 = level). A chain is reported
	 * once, by the chunk that contains its middle, so shapes that cross a chunk border are neither missed nor doubled.
	 */
	private void chains(int bit, int axis, int lo, int hi, int slope, int min, int kind, List<Hit> out) {
		if (min <= 0) return;
		int from = -PAD + 1, to = 15 + PAD - 1;
		for (int ly = lo; ly <= hi; ly++) {
			if ((layerFlags[ly] & bit) == 0) continue; // no chain can start in this layer
			for (int fixed = 0; fixed < 16; fixed++) {
				for (int along = from; along <= to; along++) {
					if (!flag(at(axis, ly, along, fixed), bit)) continue;
					// only start at the beginning of a chain
					int pl = ly - slope, pa = along - 1;
					if (pa >= from && pl >= lo && pl <= hi && flag(at(axis, pl, pa, fixed), bit)) continue;
					int n = 0;
					while (along + n <= to) {
						int cl = ly + slope * n;
						if (cl < lo || cl > hi || !flag(at(axis, cl, along + n, fixed), bit)) break;
						n++;
					}
					boolean reachesEnd = along + n > to;
					// a chain that runs to the last judged cell may go on: one more cell can still be read directly
					int known = n;
					if (reachesEnd) {
						int el = ly + slope * n;
						if (el >= lo && el <= hi && edgeCell(bit, axis, el, to + 1, fixed)) known++;
					}
					if (known < min) continue;
					// a chain that comes in from the previous chunk and ends in this view is that chunk's to report:
					// it sees the start, and enough of the chain (the check on min makes sure of that)
					if (along == from && !reachesEnd && min <= to - from - 13 && pl >= lo && pl <= hi
						&& edgeCell(bit, axis, pl, from - 1, fixed)) continue;
					int mid = n / 2;
					int a = along + mid;
					if (!inChunk(a)) continue; // the neighbouring chunk reports this one
					int y = y0 + ly + slope * mid;
					out.add(axis == 0 ? new Hit(kind, a, y, fixed) : new Hit(kind, fixed, y, a));
				}
			}
		}
	}

	/**
	 * Whether the cell at {@code along}, one step outside the range the flags cover, would carry {@code bit}. Read
	 * straight from the grid: only the cells across the corridor are needed, and those are inside the grid.
	 */
	private boolean edgeCell(int bit, int axis, int ly, int along, int fixed) {
		int x = axis == 0 ? along : fixed, z = axis == 0 ? fixed : along;
		int sx = axis == 0 ? 0 : 1, sz = axis == 0 ? 1 : 0; // step across the corridor
		if (!air(ly, x, z) || !air(ly + 1, x, z) || !solid(ly - 1, x, z)) return false;
		if (!solid(ly, x - sx, z - sz) || !solid(ly, x + sx, z + sz)
			|| !solid(ly + 1, x - sx, z - sz) || !solid(ly + 1, x + sx, z + sz)) return false;
		if (solid(ly + 2, x, z)) return true;
		if (bit == F_STRIP_A || bit == F_STRIP_B) return false;
		return air(ly + 2, x, z) && solid(ly + 3, x, z) && solid(ly + 2, x - sx, z - sz) && solid(ly + 2, x + sx, z + sz);
	}

	/** Vertical 1x1 and 2x2 shafts with solid walls, at least {@code min} blocks tall. */
	private void shafts(int lo, int hi, int min, List<Hit> out) {
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int run = 0;
				for (int ly = lo; ly <= hi + 1; ly++) {
					boolean ok = ly <= hi && open(ly, x, z) && solid(ly, x - 1, z) && solid(ly, x + 1, z)
						&& solid(ly, x, z - 1) && solid(ly, x, z + 1);
					if (ok) {
						run++;
					} else {
						if (run >= min) out.add(new Hit(SHAFT, x, y0 + ly - 1 - run / 2, z));
						run = 0;
					}
				}
			}
		}
		// 2x2 shafts belong to the chunk that holds their lowest x/z corner, so one on a chunk edge is still found once
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int run = 0;
				for (int ly = lo; ly <= hi + 1; ly++) {
					boolean ok = ly <= hi && open(ly, x, z) && open(ly, x + 1, z) && open(ly, x, z + 1) && open(ly, x + 1, z + 1)
						&& solid(ly, x - 1, z) && solid(ly, x - 1, z + 1) && solid(ly, x + 2, z) && solid(ly, x + 2, z + 1)
						&& solid(ly, x, z - 1) && solid(ly, x + 1, z - 1) && solid(ly, x, z + 2) && solid(ly, x + 1, z + 2);
					if (ok) {
						run++;
					} else {
						if (run >= min) out.add(new Hit(SHAFT, x, y0 + ly - 1 - run / 2, z));
						run = 0;
					}
				}
			}
		}
	}

	/** Straight 3 wide, 3 high tunnels with solid floor, ceiling and walls. */
	private void wideTunnels(int lo, int hi, int min, List<Hit> out) {
		int from = -PAD + 1, to = 15 + PAD - 1; // along the tunnel; fixed is in 0..15 so fixed +- 2 stays inside -PAD..15+PAD
		for (int ly = Math.max(lo, 1); ly <= hi; ly++) {
			for (int z = from; z <= to; z++) {
				for (int x = from; x <= to; x++) {
					if (!air(ly, x, z) || !air(ly + 1, x, z) || !air(ly + 2, x, z)) continue;
					int f = (inChunk(z) && wideCross(ly, x, z, 0) ? F_WIDE_A : 0)
						| (inChunk(x) && wideCross(ly, x, z, 1) ? F_WIDE_B : 0);
					if (f != 0) setFlags(idx(ly, x, z), f);
				}
			}
		}
		for (int axis = 0; axis < 2; axis++) {
			int bit = axis == 0 ? F_WIDE_A : F_WIDE_B;
			for (int ly = lo; ly <= hi; ly++) {
				if ((layerFlags[ly] & bit) == 0) continue;
				for (int fixed = 0; fixed < 16; fixed++) {
					int run = 0;
					for (int along = from; along <= to + 1; along++) {
						boolean ok = along <= to && flag(at(axis, ly, along, fixed), bit);
						if (ok) {
							run++;
						} else {
							if (run > 0) {
								int start = along - run;
								boolean reachesEnd = along > to;
								// same two edge rules as in chains(): count one more cell past the end, and leave a
								// tunnel that comes in from the previous chunk and ends here to that chunk
								int known = run;
								if (reachesEnd && wideEdge(axis, ly, to + 1, fixed)) known++;
								boolean cameIn = start == from && !reachesEnd && min <= to - from - 13 && wideEdge(axis, ly, from - 1, fixed);
								if (known >= min && !cameIn) {
									int a = start + run / 2;
									if (inChunk(a)) out.add(axis == 0 ? new Hit(WIDE, a, y0 + ly, fixed) : new Hit(WIDE, fixed, y0 + ly, a));
								}
							}
							run = 0;
						}
					}
				}
			}
		}
	}

	/** Whether the cell at {@code along}, one step outside the range the wide flags cover, is part of a wide tunnel. */
	private boolean wideEdge(int axis, int ly, int along, int fixed) {
		return axis == 0 ? wideCross(ly, along, fixed, 0) : wideCross(ly, fixed, along, 1);
	}

	/** Cross section of a 3x3 tunnel centred on (x, z) for a tunnel running along {@code axis}. */
	private boolean wideCross(int ly, int x, int z, int axis) {
		int sx = axis == 0 ? 0 : 1, sz = axis == 0 ? 1 : 0; // step across the tunnel
		for (int s = -1; s <= 1; s++) {
			int cx = x + sx * s, cz = z + sz * s;
			if (!air(ly, cx, cz) || !air(ly + 1, cx, cz) || !air(ly + 2, cx, cz)) return false;
			if (!solid(ly - 1, cx, cz) || !solid(ly + 3, cx, cz)) return false;
		}
		for (int h = 0; h < 3; h++) {
			if (!solid(ly + h, x + sx * 2, z + sz * 2) || !solid(ly + h, x - sx * 2, z - sz * 2)) return false;
		}
		return true;
	}
}
