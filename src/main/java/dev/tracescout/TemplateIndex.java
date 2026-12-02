package dev.tracescout;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Natural structures recognised by their exact shape: the pieces Minecraft builds villages, abandoned camps,
 * trial chambers, ancient cities, bastions, outposts, ruins, shipwrecks, ruined portals, end cities and mansions from.
 *
 * <p>The index is made from the game's own structure templates (Minecraft 26.3; bundled, about 140 KB). For each piece
 * it keeps up to 40 sample blocks spread over it, a few "anchor" blocks to look for, and where the piece's own beds,
 * chests, furnaces and lights are. Samples leave out everything that is not reliably there: terrain-like blocks, plants
 * and crops, doors, torches, the beds and chests themselves, and any block the piece's random processors may swap or
 * remove (zombie-village decay, mossy and cracked variants, archaeology sand). Up to 12 samples are open space inside the
 * piece (air with a floor below and a roof above), which must be open in the world too: a solid wall of the right
 * blocks is not a piece. Pieces that bend with the terrain (village streets), pieces with fewer than 12 reliable blocks,
 * and pieces with no open space made mostly of one block are left out.
 *
 * <p>Matching: when the chunk scan sees an anchor block, each piece that has that block is tried in its 4 turns and 2
 * mirror images, placed so its anchor sits on the block found. The samples are checked one by one and the try stops as
 * soon as too many are wrong, so a wrong guess costs a few block reads. A piece matches when at least 12 samples could
 * be read (loaded) and enough of them agree: 80% for most pieces, less for the ones that rot by design (ocean ruins,
 * ruined portals, bastions, ancient cities). Variants count as the same block (mossy, cracked, infested, chiseled,
 * suspicious, aged copper).
 *
 * <p>What a match gives: the structure is certainly there (no guessing from block counts), the piece's own beds and
 * chests are certainly natural, and anything a player could make that is not in the template, inside the piece, was
 * added by someone. Template beds or chests that are gone show a visit.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class TemplateIndex {
	public static final class Template {
		public final int index;
		public final String name, group;
		public final float threshold;
		public final int sx, sy, sz;
		/** True if no piece holding beds or chests is ever placed inside it, so anything else in its box was added. */
		public boolean leaf;
		/** x, y, z, family id: the blocks checked. */
		final int[] samples;
		/** x, y, z, family id: where to anchor a try. */
		final int[] anchors;
		/** x, y, z, signal type id: the piece's own beds, chests, lights... */
		final int[] signals;

		Template(int index, String name, String group, float threshold, int sx, int sy, int sz, int[] samples, int[] anchors, int[] signals) {
			this.index = index;
			this.name = name;
			this.group = group;
			this.threshold = threshold;
			this.sx = sx;
			this.sy = sy;
			this.sz = sz;
			this.samples = samples;
			this.anchors = anchors;
			this.signals = signals;
		}

		public int sampleCount() {
			return samples.length / 4;
		}
	}

	/** Reads a block in the world: its id ("minecraft:oak_planks"), or null if that spot is not loaded. */
	public interface Reader {
		String at(int x, int y, int z);
	}

	/** A piece found in the world: where its local (0, 0, 0) is and how it is turned. */
	public final class Match {
		public final Template template;
		public final int ox, oy, oz, rot;
		public final boolean mirror;
		public final int checked, agreed;

		Match(Template t, int ox, int oy, int oz, int rot, boolean mirror, int checked, int agreed) {
			this.template = t;
			this.ox = ox;
			this.oy = oy;
			this.oz = oz;
			this.rot = rot;
			this.mirror = mirror;
			this.checked = checked;
			this.agreed = agreed;
		}

		public int worldX(int lx, int lz) {
			return ox + tx(lx, lz, rot, mirror);
		}

		public int worldZ(int lx, int lz) {
			return oz + tz(lx, lz, rot, mirror);
		}

		/** {minX, minY, minZ, maxX, maxY, maxZ} in the world, inclusive. */
		public int[] box() {
			int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
			for (int cx : new int[] {0, template.sx - 1}) {
				for (int cz : new int[] {0, template.sz - 1}) {
					int wx = worldX(cx, cz), wz = worldZ(cx, cz);
					x0 = Math.min(x0, wx);
					x1 = Math.max(x1, wx);
					z0 = Math.min(z0, wz);
					z1 = Math.max(z1, wz);
				}
			}
			return new int[] {x0, oy, z0, x1, oy + template.sy - 1, z1};
		}

		/** The piece's own signal blocks in the world: x, y, z, then the type at {@link #signalType}. */
		public int[] signals() {
			int[] s = template.signals, out = new int[s.length];
			for (int i = 0; i < s.length; i += 4) {
				out[i] = worldX(s[i], s[i + 2]);
				out[i + 1] = oy + s[i + 1];
				out[i + 2] = worldZ(s[i], s[i + 2]);
				out[i + 3] = s[i + 3];
			}
			return out;
		}

		/** A key for telling the same placement apart from others. */
		public String key() {
			return template.index + "@" + ox + "," + oy + "," + oz + "/" + rot + (mirror ? "m" : "");
		}
	}

	private final List<Template> templates = new ArrayList<>();
	private final String[] ids, types;
	private final Map<String, Integer> idIndex = new HashMap<>();
	/** Family id -> {template index, local x, y, z} for every anchor of that family. */
	private final Map<Integer, List<int[]>> byAnchor = new HashMap<>();

	private TemplateIndex(String[] ids, String[] types) {
		this.ids = ids;
		this.types = types;
		for (int i = 0; i < ids.length; i++) idIndex.put(ids[i], i);
	}

	public static TemplateIndex load(InputStream gz) throws IOException {
		try (InputStreamReader r = new InputStreamReader(new GZIPInputStream(gz), StandardCharsets.UTF_8)) {
			JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
			TemplateIndex idx = new TemplateIndex(strings(o.getAsJsonArray("ids")), strings(o.getAsJsonArray("types")));
			for (JsonElement e : o.getAsJsonArray("templates")) {
				JsonObject t = e.getAsJsonObject();
				JsonArray s = t.getAsJsonArray("s");
				Template tp = new Template(idx.templates.size(), t.get("n").getAsString(), t.get("g").getAsString(), t.get("t").getAsFloat(),
					s.get(0).getAsInt(), s.get(1).getAsInt(), s.get(2).getAsInt(), ints(t.getAsJsonArray("p")), ints(t.getAsJsonArray("a")),
					ints(t.getAsJsonArray("k")));
				tp.leaf = t.has("l") && t.get("l").getAsInt() == 1;
				idx.templates.add(tp);
				for (int i = 0; i < tp.anchors.length; i += 4) {
					if (NATURAL_ANCHOR.contains(idx.ids[tp.anchors[i + 3]])) continue; // see NATURAL_ANCHOR
					idx.byAnchor.computeIfAbsent(tp.anchors[i + 3], k -> new ArrayList<>())
						.add(new int[] {tp.index, tp.anchors[i], tp.anchors[i + 1], tp.anchors[i + 2]});
				}
			}
			return idx;
		}
	}

	private static String[] strings(JsonArray a) {
		String[] out = new String[a.size()];
		for (int i = 0; i < out.length; i++) out[i] = a.get(i).getAsString();
		return out;
	}

	private static int[] ints(JsonArray a) {
		int[] out = new int[a.size()];
		for (int i = 0; i < out.length; i++) out[i] = a.get(i).getAsInt();
		return out;
	}

	public int size() {
		return templates.size();
	}

	public List<Template> all() {
		return templates;
	}

	public String signalType(int i) {
		return types[i];
	}

	/**
	 * Anchors are looked up by family, so a family that is also everyday terrain would start a try at every natural
	 * block of it (chiseled tuff is "tuff", chiseled sandstone is "sandstone"). The bundled index omits these;
	 * this guard keeps an older or hand-made index from making deserts and caves stutter.
	 */
	static final java.util.Set<String> NATURAL_ANCHOR = java.util.Set.of("stone", "deepslate", "tuff", "granite", "diorite",
		"andesite", "calcite", "sandstone", "red_sandstone", "sand", "red_sand", "gravel", "dirt", "obsidian", "netherrack",
		"blackstone", "basalt", "end_stone", "sea_pickle", "mangrove_roots", "muddy_mangrove_roots", "cobblestone", "terracotta");

	/** A sample of open space inside the piece (a room): the world must not have a solid block there. */
	static final String OPEN = "#air";
	/** What counts as open space: air, water (flooded or underwater pieces), and thin things that grow or get placed in rooms. */
	static final java.util.Set<String> OPEN_LIKE = java.util.Set.of("air", "cave_air", "void_air", "water", "light", "sculk_vein",
		"glow_lichen", "vine", "cobweb", "snow", "torch", "wall_torch", "redstone_wire", "rail", "lever", "string", "tripwire",
		"bubble_column", "seagrass", "tall_seagrass", "kelp", "kelp_plant");

	/** Variants Minecraft's processors and time swap in count as one block (same as the index builder). */
	public static String family(String id) {
		String p = id.substring(id.indexOf(':') + 1);
		for (String pre : new String[] {"infested_", "cracked_", "mossy_", "suspicious_", "waxed_", "exposed_", "weathered_",
			"oxidized_", "crying_", "chiseled_"}) {
			if (p.startsWith(pre)) p = p.substring(pre.length());
		}
		return p.replace("_mossy", "").replace("cracked_", "");
	}

	/** True if a block (by id) can start a try. */
	public boolean isAnchor(String id) {
		Integer f = idIndex.get(family(id));
		return f != null && byAnchor.containsKey(f);
	}

	// x and z of a local position after mirroring (x -> -x) and turning by rot quarter turns
	static int tx(int lx, int lz, int rot, boolean mirror) {
		int x = mirror ? -lx : lx;
		return switch (rot & 3) {
			case 0 -> x;
			case 1 -> -lz;
			case 2 -> -x;
			default -> lz;
		};
	}

	static int tz(int lx, int lz, int rot, boolean mirror) {
		int x = mirror ? -lx : lx;
		return switch (rot & 3) {
			case 0 -> lz;
			case 1 -> x;
			case 2 -> -lz;
			default -> -x;
		};
	}

	/** Block reads a try may still make (shared across tries so one chunk cannot take too long); {reads left}. */
	public List<Match> tryAt(String id, int x, int y, int z, Reader r, int[] budget) {
		Attempt a = start(id, x, y, z);
		a.step(r, budget);
		return a.found;
	}

	/** A try that can stop and go on later, so one anchor that fits hundreds of pieces never holds up a frame. */
	public Attempt start(String id, int x, int y, int z) {
		Integer f = idIndex.get(family(id));
		return new Attempt(x, y, z, f == null ? null : byAnchor.get(f));
	}

	/** Every placement of every piece with this anchor, tried a few at a time. */
	public final class Attempt {
		final int x, y, z;
		final List<int[]> entries;
		private int e, t;
		private final Map<Long, String> cache = new HashMap<>();
		public final List<Match> found = new ArrayList<>();

		Attempt(int x, int y, int z, List<int[]> entries) {
			this.x = x;
			this.y = y;
			this.z = z;
			this.entries = entries;
		}

		public boolean done() {
			return entries == null || e >= entries.size();
		}

		/** Goes on until every placement is tried or the block reads in {@code budget} run out. */
		public void step(Reader r, int[] budget) {
			while (!done() && budget[0] > 0) {
				int[] en = entries.get(e);
				Template tp = templates.get(en[0]);
				boolean mirror = t >= 4;
				int rot = t & 3;
				int ox = x - tx(en[1], en[3], rot, mirror), oy = y - en[2], oz = z - tz(en[1], en[3], rot, mirror);
				budget[0]--; // a placement costs something even when every block it reads was read before
				Match mt = verify(tp, ox, oy, oz, rot, mirror, r, cache, budget);
				if (mt != null) found.add(mt);
				if (++t == 8) {
					t = 0;
					e++;
				}
			}
		}
	}

	/** True if placement {@code a} is the better of two covering the same spot (see {@link #resolve}). */
	public static boolean better(Match a, int aPresent, Match b, int bPresent) {
		int c = Double.compare((double) a.agreed / Math.max(1, a.checked), (double) b.agreed / Math.max(1, b.checked));
		if (c != 0) return c > 0;
		if (aPresent != bPresent) return aPresent > bPresent;
		return a.template.sampleCount() > b.template.sampleCount();
	}

	private Match verify(Template t, int ox, int oy, int oz, int rot, boolean mirror, Reader r, Map<Long, String> cache, int[] budget) {
		int[] s = t.samples;
		int n = s.length / 4;
		int allowedMiss = (int) Math.floor(n * (1.0 - (double) t.threshold) + 1e-6);
		int checked = 0, agreed = 0, missed = 0, openChecked = 0, openAgreed = 0;
		for (int i = 0; i < s.length; i += 4) {
			int wx = ox + tx(s[i], s[i + 2], rot, mirror), wy = oy + s[i + 1], wz = oz + tz(s[i], s[i + 2], rot, mirror);
			long k = ((long) wx & 0x3FFFFFFL) << 38 | ((long) (wy + 2048) & 0xFFFL) << 26 | ((long) wz & 0x3FFFFFFL);
			String got = cache.get(k);
			if (got == null && !cache.containsKey(k)) {
				budget[0]--;
				got = r.at(wx, wy, wz);
				got = got == null ? null : family(got);
				cache.put(k, got);
			}
			if (got == null) continue; // not loaded: neither for nor against
			checked++;
			String want = ids[s[i + 3]];
			boolean open = want.equals(OPEN);
			boolean ok = open ? OPEN_LIKE.contains(got) : got.equals(want);
			if (open) {
				openChecked++;
				if (ok) openAgreed++;
			}
			if (ok) {
				agreed++;
			} else if (++missed > allowedMiss) {
				return null;
			}
		}
		if (checked < Math.min(12, n) || agreed + 1e-6 < (double) t.threshold * checked) return null;
		// the rooms must be open on their own: a solid wall of the right blocks agrees with every block sample
		if (openChecked >= 2 && openAgreed < 0.6 * openChecked) return null;
		return new Match(t, ox, oy, oz, rot, mirror, checked, agreed);
	}

	// ---------------------------------------------------------------------------------------------- overlapping finds

	/** How much of the smaller of two boxes ({minX, minY, minZ, maxX, maxY, maxZ}) the other covers, 0 to 1. */
	static double overlap(int[] a, int[] b) {
		long ix = Math.min(a[3], b[3]) - Math.max(a[0], b[0]) + 1, iy = Math.min(a[4], b[4]) - Math.max(a[1], b[1]) + 1;
		long iz = Math.min(a[5], b[5]) - Math.max(a[2], b[2]) + 1;
		if (ix <= 0 || iy <= 0 || iz <= 0) return 0;
		long va = (long) (a[3] - a[0] + 1) * (a[4] - a[1] + 1) * (a[5] - a[2] + 1);
		long vb = (long) (b[3] - b[0] + 1) * (b[4] - b[1] + 1) * (b[5] - b[2] + 1);
		return (double) (ix * iy * iz) / Math.max(1, Math.min(va, vb));
	}

	static boolean similarSize(int[] a, int[] b) {
		long va = (long) (a[3] - a[0] + 1) * (a[4] - a[1] + 1) * (a[5] - a[2] + 1);
		long vb = (long) (b[3] - b[0] + 1) * (b[4] - b[1] + 1) * (b[5] - b[2] + 1);
		return Math.max(va, vb) <= 2 * Math.min(va, vb);
	}

	/** How many of a placement's own signal blocks (beds, chests...) are really there; tells turned copies of a symmetric piece apart. */
	public int signalsPresent(Match m, Reader r) {
		int[] s = m.signals();
		int n = 0;
		for (int i = 0; i < s.length; i += 4) {
			String now = r.at(s[i], s[i + 1], s[i + 2]);
			if (now != null && SignalKeys.sameKind(SignalKeys.groupKey(now), types[s[i + 3]])) n++;
		}
		return n;
	}

	/**
	 * Keeps one placement where several cover the same spot (half or more of the smaller box): a symmetric house matches
	 * in more than one turn, and similar pieces match each other. The best agreement wins, then the one whose beds and
	 * chests are really where it puts them, then the one with more samples.
	 */
	public List<Match> resolve(List<Match> all, Reader r) {
		List<Match> sorted = new ArrayList<>(all);
		Map<Match, Integer> present = new HashMap<>();
		for (Match m : sorted) present.put(m, signalsPresent(m, r));
		sorted.sort((a, b) -> {
			int c = Double.compare((double) b.agreed / Math.max(1, b.checked), (double) a.agreed / Math.max(1, a.checked));
			if (c != 0) return c;
			c = Integer.compare(present.get(b), present.get(a));
			if (c != 0) return c;
			return Integer.compare(b.template.sampleCount(), a.template.sampleCount());
		});
		List<Match> kept = new ArrayList<>();
		List<int[]> boxes = new ArrayList<>();
		outer:
		for (Match m : sorted) {
			int[] b = m.box();
			// only pieces of about the same size compete: a small piece inside a big room (trial chambers place
			// decorations inside their chambers) is a piece of its own, not a rival
			for (int[] k : boxes) if (overlap(b, k) >= 0.5 && similarSize(b, k)) continue outer;
			kept.add(m);
			boxes.add(b);
		}
		return kept;
	}
}
