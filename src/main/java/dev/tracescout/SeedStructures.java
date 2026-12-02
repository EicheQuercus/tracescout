package dev.tracescout;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

/**
 * Where natural structures start, worked out from a world seed the player already has. Nothing here guesses
 * or recovers a seed: it is only ever given one, typed in by the player or read from their own single-player world.
 *
 * <p>Structure positions follow from the seed by a fixed calculation (Minecraft's "random spread" placement): the
 * world is cut into square regions per structure type, and each region gets one candidate chunk from a random number
 * seeded by the world seed, the region and a salt. Some types also roll a chance per candidate (outposts, mineshafts),
 * and outposts never start within 10 chunks of a village candidate. A candidate only becomes a structure if the biome
 * there allows it; that check is done by the caller with the biome the client received for loaded chunks, using the
 * biome lists here. Strongholds (placed in rings by biome) are not covered; the block-based detection still finds them.
 *
 * <p>The rules (spacing, salts, biome lists) are read from the game's own data files when possible, so they match the
 * running version, with a bundled copy of Minecraft 26.3's files as a fallback.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class SeedStructures {
	/** One structure set: where its candidates go and which structures it can hold. */
	public static final class SetDef {
		public String name;
		public String type = "random_spread";
		public int spacing, separation, salt;
		public float frequency = 1f;
		public String reduction = "default";
		public boolean triangular;
		public String exclusionSet;
		public int exclusionChunks;
		public final List<String> structures = new ArrayList<>();
		public final List<Integer> weights = new ArrayList<>();
	}

	/**
	 * A chunk where a structure of a set may start. {@code order} lists the structures in the order the game would try
	 * them there (it moves on to the next when the biome does not allow one).
	 */
	public record Start(String set, int cx, int cz, List<String> order) {}

	private final Map<String, SetDef> sets = new LinkedHashMap<>();
	/** Structure id (no namespace) -> biome ids it may start in. */
	private final Map<String, Set<String>> biomes = new HashMap<>();
	/** Structure id -> its type ("jigsaw", "mineshaft",...), and for jigsaw its start height settings. */
	private final Map<String, String> types = new HashMap<>();
	private final Map<String, Integer> startY = new HashMap<>();
	/** Jigsaw structures that start at a random height in a range: {low, high}. */
	private final Map<String, int[]> startRange = new HashMap<>();
	private final Set<String> projected = new HashSet<>();
	/** Where the rules came from ("game files" or "bundled 26.3"), for /tracescout seed. */
	public String source = "";

	/** Sets whose structures exist only in one dimension. Everything else is overworld, except ruined portals (both). */
	private static final Map<String, String> SET_DIMENSION = Map.of(
		"nether_complexes", "the_nether", "nether_fossils", "the_nether", "end_cities", "the_end");

	public static final List<String> SET_NAMES = McCompat.HAS_ABANDONED_CAMP
		? List.of("abandoned_camp", "ancient_cities", "buried_treasures",
			"desert_pyramids", "end_cities", "igloos", "jungle_temples", "mineshafts", "nether_complexes", "nether_fossils",
			"ocean_monuments", "ocean_ruins", "pillager_outposts", "ruined_portals", "shipwrecks", "strongholds", "swamp_huts",
			"trail_ruins", "trial_chambers", "villages", "woodland_mansions")
		: List.of("ancient_cities", "buried_treasures",
			"desert_pyramids", "end_cities", "igloos", "jungle_temples", "mineshafts", "nether_complexes", "nether_fossils",
			"ocean_monuments", "ocean_ruins", "pillager_outposts", "ruined_portals", "shipwrecks", "strongholds", "swamp_huts",
			"trail_ruins", "trial_chambers", "villages", "woodland_mansions");

	// ------------------------------------------------------------------------------------------------- loading

	/**
	 * Reads the rules through {@code reader} (a path such as "data/minecraft/worldgen/structure_set/villages.json" to
	 * that file's text, or null). Sets or tags it cannot read are skipped.
	 */
	public static SeedStructures load(Function<String, String> reader, String source) {
		SeedStructures s = new SeedStructures();
		s.source = source;
		for (String name : SET_NAMES) {
			String text = reader.apply("data/minecraft/worldgen/structure_set/" + name + ".json");
			if (text == null) continue;
			try {
				SetDef d = parseSet(name, JsonParser.parseString(text).getAsJsonObject());
				if (d != null) s.sets.put(name, d);
			} catch (RuntimeException e) {
				// a damaged or changed file: leave this set out
			}
		}
		Map<String, Set<String>> tagCache = new HashMap<>();
		for (SetDef d : s.sets.values()) {
			for (String st : d.structures) {
				String text = reader.apply("data/minecraft/worldgen/structure/" + st + ".json");
				if (text == null) continue;
				try {
					JsonObject o = JsonParser.parseString(text).getAsJsonObject();
					if (o.has("type")) s.types.put(st, strip(o.get("type").getAsString()));
					if (o.has("project_start_to_heightmap")) s.projected.add(st);
					if (o.has("start_height") && o.get("start_height").isJsonObject()) {
						JsonObject h = o.getAsJsonObject("start_height");
						if (h.has("absolute")) s.startY.put(st, h.get("absolute").getAsInt());
						else if (h.has("min_inclusive") && h.has("max_inclusive")) { // a range: its middle
							int lo = absolute(h.get("min_inclusive")), hi = absolute(h.get("max_inclusive"));
							s.startY.put(st, (lo + hi) / 2);
							s.startRange.put(st, new int[] {lo, hi});
						}
					}
					Set<String> b = new HashSet<>();
					if (o.has("biomes")) collectBiomes(o.get("biomes"), reader, tagCache, b, 0);
					s.biomes.put(st, b);
				} catch (RuntimeException e) {
					// leave this structure without a biome list: its starts stay "unknown"
				}
			}
		}
		return s;
	}

	private static int absolute(JsonElement e) {
		return e.isJsonObject() && e.getAsJsonObject().has("absolute") ? e.getAsJsonObject().get("absolute").getAsInt() : 0;
	}

	static SetDef parseSet(String name, JsonObject o) {
		JsonObject p = o.getAsJsonObject("placement");
		SetDef d = new SetDef();
		d.name = name;
		d.type = strip(p.get("type").getAsString());
		if (!d.type.equals("random_spread")) return null; // concentric rings (strongholds) depend on biomes everywhere
		d.spacing = p.get("spacing").getAsInt();
		d.separation = p.get("separation").getAsInt();
		d.salt = p.get("salt").getAsInt();
		if (p.has("frequency")) d.frequency = p.get("frequency").getAsFloat();
		if (p.has("frequency_reduction_method")) d.reduction = strip(p.get("frequency_reduction_method").getAsString());
		if (p.has("spread_type")) d.triangular = strip(p.get("spread_type").getAsString()).equals("triangular");
		if (p.has("exclusion_zone")) {
			JsonObject ez = p.getAsJsonObject("exclusion_zone");
			d.exclusionSet = strip(ez.get("other_set").getAsString());
			d.exclusionChunks = ez.get("chunk_count").getAsInt();
		}
		for (JsonElement e : o.getAsJsonArray("structures")) {
			JsonObject so = e.getAsJsonObject();
			d.structures.add(strip(so.get("structure").getAsString()));
			d.weights.add(so.has("weight") ? so.get("weight").getAsInt() : 1);
		}
		return d.spacing > d.separation ? d : null;
	}

	private static void collectBiomes(JsonElement e, Function<String, String> reader, Map<String, Set<String>> cache, Set<String> out, int depth) {
		if (depth > 8 || e == null) return;
		if (e.isJsonArray()) {
			for (JsonElement x : e.getAsJsonArray()) collectBiomes(x, reader, cache, out, depth + 1);
			return;
		}
		if (e.isJsonObject()) { // {"id":..., "required": false}
			JsonObject o = e.getAsJsonObject();
			if (o.has("id")) collectBiomes(o.get("id"), reader, cache, out, depth + 1);
			return;
		}
		String v = e.getAsString();
		if (!v.startsWith("#")) {
			out.add(withNamespace(v));
			return;
		}
		String tag = v.substring(1);
		Set<String> got = cache.get(tag);
		if (got == null) {
			got = new HashSet<>();
			cache.put(tag, got); // stops loops
			String ns = tag.contains(":") ? tag.substring(0, tag.indexOf(':')) : "minecraft";
			String text = reader.apply("data/" + ns + "/tags/worldgen/biome/" + strip(tag) + ".json");
			if (text != null) {
				try {
					JsonArray vals = JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("values");
					collectBiomes(vals, reader, cache, got, depth + 1);
				} catch (RuntimeException ignored) {
					// an unreadable tag counts as empty
				}
			}
		}
		out.addAll(got);
	}

	private static String strip(String id) {
		int i = id.indexOf(':');
		return i < 0 ? id : id.substring(i + 1);
	}

	private static String withNamespace(String id) {
		return id.contains(":") ? id : "minecraft:" + id;
	}

	public boolean isEmpty() {
		return sets.isEmpty();
	}

	public int setCount() {
		return sets.size();
	}

	public boolean hasBiomes(String structure) {
		Set<String> b = biomes.get(structure);
		return b != null && !b.isEmpty();
	}

	/** True if the structure may start in this biome ("minecraft:desert"). */
	public boolean biomeAllows(String structure, String biomeId) {
		Set<String> b = biomes.get(structure);
		return b != null && biomeId != null && b.contains(withNamespace(biomeId));
	}

	/** The dimension a set's structures are in ("overworld", "the_nether", "the_end"), or null for both (ruined portals). */
	public static String dimensionOf(String set) {
		if (set.equals("ruined_portals")) return null;
		return SET_DIMENSION.getOrDefault(set, "overworld");
	}

	// ------------------------------------------------------------------------------------------------- seeds

	/** A seed as Minecraft reads it: a whole number as is, any other text by its hash code. Null for blank text. */
	public static Long parseSeed(String text) {
		if (text == null) return null;
		String t = text.trim();
		if (t.isEmpty()) return null;
		try {
			return Long.parseLong(t);
		} catch (NumberFormatException e) {
			return (long) t.hashCode();
		}
	}

	// ------------------------------------------------------------------------------------------------- placement

	/** Minecraft's "large feature with salt" seeding of its legacy random. */
	static Random largeFeatureWithSalt(long seed, int x, int z, int salt) {
		return new Random(x * 341873128712L + z * 132897987541L + seed + salt);
	}

	/** Minecraft's "large feature" seeding (two longs from the world seed mixed with the chunk). */
	static Random largeFeature(long seed, int x, int z) {
		Random r = new Random(seed);
		long a = r.nextLong(), b = r.nextLong();
		r.setSeed(x * a ^ z * b ^ seed);
		return r;
	}

	/** The candidate chunk of a set in the region holding chunk (x, z), as {cx, cz}. */
	static int[] candidate(SetDef d, long seed, int x, int z) {
		int i = Math.floorDiv(x, d.spacing), j = Math.floorDiv(z, d.spacing);
		Random r = largeFeatureWithSalt(seed, i, j, d.salt);
		int k = d.spacing - d.separation;
		int m = d.triangular ? (r.nextInt(k) + r.nextInt(k)) / 2 : r.nextInt(k);
		int n = d.triangular ? (r.nextInt(k) + r.nextInt(k)) / 2 : r.nextInt(k);
		return new int[] {i * d.spacing + m, j * d.spacing + n};
	}

	/** The extra chance roll some sets have per candidate chunk. */
	static boolean passesFrequency(SetDef d, long seed, int x, int z) {
		if (d.frequency >= 1f) return true;
		switch (d.reduction) {
			case "legacy_type_1": {
				int i = x >> 4, j = z >> 4;
				Random r = new Random((long) (i ^ j << 4) ^ seed);
				r.nextInt();
				return r.nextInt((int) (1.0f / d.frequency)) == 0;
			}
			case "legacy_type_2":
				return largeFeatureWithSalt(seed, x, z, 10387320).nextFloat() < d.frequency;
			case "legacy_type_3":
				return largeFeature(seed, x, z).nextDouble() < d.frequency;
			default:
				return largeFeatureWithSalt(seed, x, z, d.salt).nextFloat() < d.frequency;
		}
	}

	/** True if a set has a placement chunk (candidate plus chance roll, before biomes) at (x, z). */
	boolean isPlacementChunk(SetDef d, long seed, int x, int z) {
		if (d.spacing == 1) return passesFrequency(d, seed, x, z);
		int[] c = candidate(d, seed, x, z);
		return c[0] == x && c[1] == z && passesFrequency(d, seed, x, z);
	}

	/** True if the other set has a placement chunk within {@code range} chunks of (x, z) (the game ignores biomes here too). */
	boolean otherSetNear(String set, long seed, int x, int z, int range) {
		SetDef o = sets.get(set);
		if (o == null) return false;
		if (o.spacing == 1) {
			for (int i = x - range; i <= x + range; i++) for (int j = z - range; j <= z + range; j++) if (passesFrequency(o, seed, i, j)) return true;
			return false;
		}
		// one candidate per region: only the regions touching the square can hold one
		for (int ri = Math.floorDiv(x - range, o.spacing); ri <= Math.floorDiv(x + range, o.spacing); ri++) {
			for (int rj = Math.floorDiv(z - range, o.spacing); rj <= Math.floorDiv(z + range, o.spacing); rj++) {
				int[] c = candidate(o, seed, ri * o.spacing, rj * o.spacing);
				if (Math.abs(c[0] - x) <= range && Math.abs(c[1] - z) <= range && passesFrequency(o, seed, c[0], c[1])) return true;
			}
		}
		return false;
	}

	/** The order the game tries a set's structures in at (x, z): a weighted draw without putting back. */
	static List<String> order(SetDef d, long seed, int x, int z) {
		if (d.structures.size() == 1) return List.of(d.structures.get(0));
		Random r = largeFeature(seed, x, z);
		List<String> left = new ArrayList<>(d.structures);
		List<Integer> w = new ArrayList<>(d.weights);
		int total = 0;
		for (int v : w) total += v;
		List<String> out = new ArrayList<>(left.size());
		while (!left.isEmpty() && total > 0) {
			int j = r.nextInt(total), k = 0;
			for (int v : w) {
				j -= v;
				if (j < 0) break;
				k++;
			}
			out.add(left.remove(k));
			total -= w.remove(k);
		}
		return out;
	}

	/**
	 * Every structure start (before the biome check) with its chunk in the box (cx0..cx1, cz0..cz1), for one dimension
	 * ("overworld", "the_nether", "the_end").
	 */
	public List<Start> starts(long seed, String dimension, int cx0, int cz0, int cx1, int cz1) {
		List<Start> out = new ArrayList<>();
		for (SetDef d : sets.values()) {
			String dim = dimensionOf(d.name);
			if (dim != null && !dim.equals(dimension)) continue;
			if (dim == null && dimension.endsWith("the_end")) continue; // ruined portals are overworld and nether, never the end
			if (d.spacing == 1) {
				for (int x = cx0; x <= cx1; x++) {
					for (int z = cz0; z <= cz1; z++) {
						if (!passesFrequency(d, seed, x, z)) continue;
						if (d.exclusionSet != null && otherSetNear(d.exclusionSet, seed, x, z, d.exclusionChunks)) continue;
						out.add(new Start(d.name, x, z, order(d, seed, x, z)));
					}
				}
				continue;
			}
			for (int ri = Math.floorDiv(cx0, d.spacing); ri <= Math.floorDiv(cx1, d.spacing); ri++) {
				for (int rj = Math.floorDiv(cz0, d.spacing); rj <= Math.floorDiv(cz1, d.spacing); rj++) {
					int[] c = candidate(d, seed, ri * d.spacing, rj * d.spacing);
					if (c[0] < cx0 || c[0] > cx1 || c[1] < cz0 || c[1] > cz1) continue;
					if (!passesFrequency(d, seed, c[0], c[1])) continue;
					if (d.exclusionSet != null && otherSetNear(d.exclusionSet, seed, c[0], c[1], d.exclusionChunks)) continue;
					out.add(new Start(d.name, c[0], c[1], order(d, seed, c[0], c[1])));
				}
			}
		}
		return out;
	}

	/** For tests: one set's rules, its candidate, its chance roll and its structure order. */
	SetDef def(String set) {
		return sets.get(set);
	}

	int[] candidateOf(SetDef d, long seed, int x, int z) {
		return candidate(d, seed, x, z);
	}

	boolean chance(SetDef d, long seed, int x, int z) {
		return passesFrequency(d, seed, x, z);
	}

	List<String> orderOf(SetDef d, long seed, int x, int z) {
		return order(d, seed, x, z);
	}

	// ------------------------------------------------------------------------------------------------- biome check spot

	/** True for jigsaw structures, whose biome check sits at the centre of the rotated start piece rather than the chunk corner. */
	public boolean isJigsaw(String structure) {
		return types.getOrDefault(structure, "").equals("jigsaw");
	}

	/**
	 * Where the game checks the biome for a structure starting in chunk (cx, cz): {x, z, y, yIsSurfaceOffset}. With the
	 * last value 1, y is added to the surface height there (villages, outposts, camps, trail ruins); with 0 it is a fixed
	 * height (ancient cities -27, mineshafts 50...); with 2 the surface itself is used (single-piece structures).
	 */
	public int[] biomeSpot(String structure, int cx, int cz) {
		String type = types.getOrDefault(structure, "");
		int minX = cx << 4, minZ = cz << 4;
		if (type.equals("jigsaw")) {
			int y = startY.getOrDefault(structure, 0);
			return new int[] {minX, minZ, y, projected.contains(structure) ? 1 : 0};
		}
		switch (type) {
			case "mineshaft":
				return new int[] {minX + 7, minZ, 50, 0};
			case "fortress":
				return new int[] {minX, minZ, 64, 0};
			case "ocean_monument":
				return new int[] {minX + 7, minZ + 7, 50, 0};
			default:
				return new int[] {minX + 7, minZ + 7, 0, 2};
		}
	}

	/**
	 * The heights to check the biome at, for a structure checked at a fixed height (the last value of
	 * {@link #biomeSpot} is 0). Below ground biomes change with height (the deep dark lies under mountains, and neither
	 * mineshafts nor trial chambers start in it), and the game checks at the structure's real height: a random one in
	 * a range for trial chambers, and for mineshafts wherever the shaft was moved to. So several heights are checked
	 * and any that allows the structure counts; only a column that allows it nowhere rules it out.
	 */
	public int[] checkHeights(String structure, int fixedY) {
		int[] r = startRange.get(structure);
		if (r != null) return new int[] {r[0], (r[0] + r[1]) / 2, r[1]};
		if (types.getOrDefault(structure, "").equals("mineshaft")) return new int[] {-50, -30, -10, 10, 30, 50};
		return new int[] {fixedY};
	}

	// ------------------------------------------------------------------------------------------------- mapping to groups

	/** The Trace Scout structure group a structure belongs to, or null if the mod has none for it. */
	public static String groupOf(String structure) {
		String s = structure.toLowerCase(Locale.ROOT);
		if (s.startsWith("village_")) return "village";
		if (s.startsWith("abandoned_camp")) return "abandoned camp";
		if (s.startsWith("mineshaft")) return "mineshaft";
		if (s.startsWith("ocean_ruin") || s.equals("trail_ruins") || s.equals("desert_pyramid")) return "ruins";
		if (s.equals("ruined_portal_nether")) return "nether ruined portal";
		if (s.startsWith("ruined_portal")) return "ruined portal";
		if (s.startsWith("shipwreck")) return "shipwreck";
		return switch (s) {
			case "ancient_city" -> "ancient city";
			case "trial_chambers" -> "trial chamber";
			case "pillager_outpost" -> "pillager outpost";
			case "mansion" -> "woodland mansion";
			case "jungle_pyramid" -> "jungle temple";
			case "monument" -> "ocean monument";
			case "fortress" -> "nether fortress";
			case "bastion_remnant" -> "bastion";
			case "end_city" -> "end city";
			case "igloo" -> "igloo";
			case "swamp_hut" -> "witch hut";
			default -> null; // strongholds, buried treasure, nether fossils
		};
	}

	/**
	 * How far (in chunks, either axis) a structure can reach from its start chunk. Generous: a spot further away than
	 * this cannot be part of a structure started there.
	 */
	public static int reachChunks(String group) {
		return switch (group) {
			// Jigsaw structures: every piece stays within max_distance_from_center of the middle of the first piece,
			// and that middle can be a whole first piece away from the start chunk's corner, which can be anywhere in the
			// chunk. So the reach is (max distance + biggest first piece + 15) / 16, rounded up, from 26.3's own files:
			// ancient city 116 + 41, trial chambers 116 + 19, bastion 80 + 48, taiga village 80 + 22. Before, the first piece
			// was left out (8 for ancient cities and trial chambers, 6 for villages and bastions), so the far side of a big
			// structure was "outside" its start, and seed mode ruled the structure out there.
			case "ancient city" -> 11;
			case "trial chamber" -> 10;
			case "bastion" -> 9;
			case "village" -> 8;
			case "abandoned camp", "pillager outpost", "ruins" -> 7;
			// mineshafts grow up to 80 blocks from the start; end cities tower by tower
			case "mineshaft", "end city" -> 8;
			case "nether fortress" -> 10;
			case "woodland mansion" -> 5;
			case "ocean monument" -> 3;
			case "shipwreck" -> 2;
			default -> 1; // temples, igloos, witch huts, ruined portals
		};
	}

	/** Every group a seed can place (structures not listed here, like strongholds, keep the block-based detection). */
	public static final Set<String> PLACEABLE = Set.of("village", "abandoned camp", "mineshaft", "ruins", "ruined portal",
		"nether ruined portal", "shipwreck", "ancient city", "trial chamber", "pillager outpost", "woodland mansion",
		"jungle temple", "ocean monument", "nether fortress", "bastion", "end city", "igloo", "witch hut");
}
