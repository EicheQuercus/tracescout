package dev.tracescout;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Telltale blocks of natural structures, and what a structure naturally contains.
 *
 * <p>An area counts as "inside" a structure when enough evidence from that structure's marker blocks is nearby.
 * Evidence comes in three strengths: STRONG blocks cannot be obtained in survival (a trial spawner, a vault, a
 * reinforced deepslate block), so one is enough; SIGNATURE blocks mostly appear in that structure (sculk, a copper
 * bulb, a cobweb); COMMON blocks are also popular building blocks (planks, sea lanterns, purpur, nether bricks), so
 * they only add a little and can never prove a structure on their own. A few structures that are made almost entirely
 * of craftable blocks (end cities, nether fortresses, bastions) can also be proven by a large amount of common blocks.
 *
 * <p>Each structure only exists in one dimension, so its markers are ignored everywhere else (a nether wart farm in
 * the Overworld is not a nether fortress). Mobs that only spawn in a structure (shulkers, guardians, blazes, piglin
 * brutes, loot minecarts) are evidence too.
 *
 * <p>Once an area is inside a structure, the signals that structure creates by itself (its chests, rails, torches,
 * corridors and so on) are scaled down. Anything a player added on top, like a furnace, a bed or an ender chest,
 * keeps its full value, so a real base built inside a mineshaft still shows up. Marker lists are editable in
 * config/tracescout.json.
 *
 * <p>No Minecraft classes are used here, so the rules can be tested on their own.
 */
public final class Structures {
	private Structures() {}

	/** Evidence value of each strength. */
	public static final float STRONG = 8f, SIGNATURE = 1f, COMMON = 0.25f;
	/** Markers more than this far above or below an area do not count for it. */
	public static final double VERTICAL = 40.0;
	/** Structures made of craftable blocks can be proven by this many times the normal evidence of common blocks alone. */
	public static final double BULK_FACTOR = 3.0;

	private static final String OVERWORLD = "overworld", NETHER = "the_nether", END = "the_end";

	/** Blocks that only exist in a structure unless a player used creative mode or a command. */
	private static final Set<String> STRONG_IDS = Set.of(
		"minecraft:trial_spawner", "minecraft:vault", "minecraft:heavy_core", "minecraft:reinforced_deepslate",
		"minecraft:spawner", "minecraft:end_portal_frame", "minecraft:end_portal",
		"minecraft:infested_stone_bricks", "minecraft:infested_cracked_stone_bricks",
		"minecraft:infested_mossy_stone_bricks", "minecraft:infested_chiseled_stone_bricks",
		"minecraft:suspicious_sand", "minecraft:suspicious_gravel");

	/**
	 * Signal types no natural structure makes by itself (unless that structure lists it as natural, like a village's
	 * beds). Inside a structure only these keep their full value; everything else, including types added later or by
	 * other mods, is treated as possibly natural. Erring this way keeps mineshafts and trial chambers off the list.
	 */
	private static final Set<String> PLAYER_MADE = Set.of(
		"minecraft:beacon", "minecraft:conduit", "minecraft:enchanting_table", "minecraft:ender_chest", "minecraft:shulker_box",
		"minecraft:lodestone", "minecraft:respawn_anchor", "minecraft:jukebox", "minecraft:note_block", "minecraft:observer",
		"minecraft:daylight_detector", "minecraft:target", "minecraft:honey_block", "minecraft:slime_block", "minecraft:scaffolding",
		"minecraft:cake", "minecraft:chiseled_bookshelf", "minecraft:player_head", "minecraft:armor_stand", "minecraft:item_frame",
		"minecraft:painting", "minecraft:bed", "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
		"minecraft:crafting_table", "minecraft:smithing_table", "minecraft:cartography_table", "minecraft:fletching_table",
		"minecraft:loom", "minecraft:grindstone", "minecraft:stonecutter", "minecraft:composter", "minecraft:lectern",
		"minecraft:anvil", "minecraft:farmland", "minecraft:brewing_stand", "minecraft:cauldron", "minecraft:tnt",
		"minecraft:piston", "minecraft:sticky_piston", "minecraft:repeater", "minecraft:comparator", "minecraft:lightning_rod",
		"minecraft:hopper", "minecraft:dispenser", "minecraft:dropper",
		"minecraft:sign", "minecraft:banner", "minecraft:waxed_copper", "minecraft:candle", "minecraft:decorated_pot",
		"minecraft:obsidian", "tracescout:framed_map", "tracescout:sign_keyword", "tracescout:sign_player",
		"tracescout:named_mob", "tracescout:named_stand", "tracescout:leashed_mob", "tracescout:pet", "tracescout:livestock_pen",
		"tracescout:iron_golem", "tracescout:villager_hall", "tracescout:nether_portal", "tracescout:nether_roof",
		"tracescout:dropped_item", "tracescout:xp_orb", "tracescout:live_activity", "tracescout:ice_highway",
		"tracescout:workstation_used", // anvils, grindstones and smithing tables only make these events for a player
		"tracescout:crop_farm", "tracescout:backfill", "tracescout:ore_gap", "tracescout:logout_spot",
		"tracescout:hidden_cave", "tracescout:storage_in_use", "tracescout:mining_now",
		TemplateDiff.ADDITION, TemplateDiff.CHANGED); // found by comparing a structure with its template

	/** Per structure: blocks that players also build with a lot. They add a little evidence but never prove a structure alone. */
	private static final Map<String, Set<String>> COMMON_IDS = new HashMap<>();

	/** Per structure: blocks with their own evidence value (for example a village bell). */
	private static final Map<String, Map<String, Float>> SPECIAL = new HashMap<>();

	/** Per structure: how far from its markers an area still counts as part of it (blocks, horizontally). */
	private static final Map<String, Double> RADIUS = new HashMap<>();

	/** Per structure: signal types it creates by itself. Keys are the same ids the points editor uses. */
	private static final Map<String, Set<String>> NATURAL = new HashMap<>();

	/** Per structure: the dimension it generates in (the end of the dimension id). */
	private static final Map<String, String> DIMENSION = new HashMap<>();

	/** Structures that may be proven by a large amount of common blocks. */
	private static final Set<String> BULK = Set.of("end city", "nether fortress", "bastion");

	static boolean isBulk(String group) {
		return BULK.contains(group);
	}

	static Set<String> playerMadeTypes() {
		return PLAYER_MADE;
	}

	static Map<String, Set<String>> naturalTypes() {
		return NATURAL;
	}

	/** Mobs (entity id path) that only spawn in one structure, with their evidence value. */
	private static final Map<String, String> MOB_GROUP = new HashMap<>();
	private static final Map<String, Float> MOB_UNITS = new HashMap<>();

	private static final Set<String> SHAPES = Set.of(
		"tracescout:strip_mine", "tracescout:wide_tunnel", "tracescout:shaft", "tracescout:stair_mine");
	private static final Set<String> CHESTS = Set.of(
		"minecraft:chest", "minecraft:trapped_chest", "minecraft:double_chest", "minecraft:barrel");
	private static final Set<String> LIGHT_AND_BUILD = Set.of(
		"tracescout:lit_cave", "tracescout:underground_light", "tracescout:built_blocks");
	private static final Set<String> DEFAULT_NATURAL = union(SHAPES, CHESTS, LIGHT_AND_BUILD);

	@SafeVarargs
	private static Set<String> union(Set<String>... sets) {
		Set<String> out = new HashSet<>();
		for (Set<String> s : sets) out.addAll(s);
		return out;
	}

	private static void natural(String group, String dim, double radius, Set<String> types) {
		DIMENSION.put(group, dim);
		RADIUS.put(group, radius);
		NATURAL.put(group, types);
	}

	private static void common(String group, String... ids) {
		COMMON_IDS.put(group, Set.of(ids));
	}

	private static void special(String group, String id, float units) {
		SPECIAL.computeIfAbsent(group, k -> new HashMap<>()).put(id, units);
	}

	private static void mob(String path, String group, float units) {
		MOB_GROUP.put(path, group);
		MOB_UNITS.put(path, units);
	}

	static {
		common("trial chamber",
			"minecraft:tuff_bricks", "minecraft:chiseled_tuff", "minecraft:chiseled_tuff_bricks", "minecraft:polished_tuff",
			"minecraft:tuff_brick_stairs", "minecraft:tuff_brick_slab", "minecraft:tuff_brick_wall",
			"minecraft:polished_tuff_stairs", "minecraft:polished_tuff_slab", "minecraft:polished_tuff_wall",
			"minecraft:waxed_copper_block", "minecraft:waxed_cut_copper", "minecraft:waxed_oxidized_cut_copper",
			"minecraft:waxed_copper_door", "minecraft:waxed_copper_trapdoor", "minecraft:crafter");
		common("ancient city",
			"minecraft:deepslate_bricks", "minecraft:cracked_deepslate_bricks", "minecraft:deepslate_tiles",
			"minecraft:cracked_deepslate_tiles", "minecraft:deepslate_tile_stairs", "minecraft:deepslate_tile_slab",
			"minecraft:chiseled_deepslate", "minecraft:soul_lantern", "minecraft:deepslate_brick_stairs",
			"minecraft:deepslate_brick_slab", "minecraft:deepslate_brick_wall", "minecraft:deepslate_tile_wall",
			"minecraft:polished_deepslate", "minecraft:polished_deepslate_stairs", "minecraft:polished_deepslate_slab",
			"minecraft:polished_deepslate_wall", "minecraft:cobbled_deepslate_wall", "minecraft:cobbled_deepslate_stairs",
			"minecraft:cobbled_deepslate_slab", "minecraft:polished_basalt", "minecraft:gray_wool", "minecraft:light_blue_wool",
			"minecraft:gray_carpet", "minecraft:light_blue_carpet", "minecraft:soul_fire", "minecraft:soul_sand",
			"minecraft:dark_oak_fence", "minecraft:packed_ice", "minecraft:blue_ice");
		// skeleton skulls only drop from a skeleton killed by a charged creeper; cities have dozens
		special("ancient city", "minecraft:skeleton_skull", 2f);
		special("ancient city", "minecraft:skeleton_wall_skull", 2f);
		common("mineshaft",
			"minecraft:oak_planks", "minecraft:oak_fence", "minecraft:dark_oak_planks", "minecraft:dark_oak_fence", "minecraft:rail");
		common("village", "minecraft:hay_block", "minecraft:dirt_path");
		common("nether fortress",
			"minecraft:nether_bricks", "minecraft:nether_brick_fence", "minecraft:nether_brick_stairs", "minecraft:nether_wart");
		common("bastion",
			"minecraft:polished_blackstone_bricks", "minecraft:cracked_polished_blackstone_bricks",
			"minecraft:chiseled_polished_blackstone");
		common("end city",
			"minecraft:purpur_block", "minecraft:purpur_pillar", "minecraft:purpur_stairs", "minecraft:end_rod", "minecraft:end_stone_bricks");
		common("ocean monument", "minecraft:prismarine_bricks", "minecraft:dark_prismarine", "minecraft:sea_lantern", "minecraft:wet_sponge");
		common("jungle temple", "minecraft:mossy_cobblestone", "minecraft:tripwire_hook");
		common("dungeon", "minecraft:mossy_cobblestone");

		special("village", "minecraft:bell", 3f); // bells cannot be crafted; nearly every village has one

		natural("trial chamber", OVERWORLD, 64, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of(
			"minecraft:dispenser", "minecraft:dropper", "minecraft:decorated_pot", "minecraft:waxed_copper", "minecraft:candle",
			"minecraft:cauldron", "minecraft:brewing_stand", "minecraft:hopper", "minecraft:repeater", "minecraft:comparator",
			"minecraft:lightning_rod", "minecraft:piston", "minecraft:sticky_piston", "minecraft:observer")));
		// ancient cities: huge halls and corridors, soul lanterns, candles, an ice room, sculk redstone
		natural("ancient city", OVERWORLD, 112, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:candle",
			"tracescout:ice_highway", "minecraft:comparator", "minecraft:repeater", "minecraft:note_block", "minecraft:piston",
			"minecraft:sticky_piston", "minecraft:observer", "minecraft:target", "minecraft:lectern")));
		mob("warden", "ancient city", 2f); // only summoned by shriekers, which are found in the deep dark
		natural("mineshaft", OVERWORLD, 56, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of(
			"minecraft:rail", "tracescout:parked_vehicle", "minecraft:hopper")));
		natural("stronghold", OVERWORLD, 64, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:anvil", "minecraft:crafting_table")));
		natural("village", OVERWORLD, 80, union(CHESTS, LIGHT_AND_BUILD, Set.of(
			"minecraft:bed", "minecraft:farmland", "minecraft:furnace", "minecraft:blast_furnace", "minecraft:smoker",
			"minecraft:smithing_table", "minecraft:crafting_table", "minecraft:composter", "minecraft:lectern",
			"minecraft:grindstone", "minecraft:stonecutter", "minecraft:loom", "minecraft:cartography_table",
			"minecraft:fletching_table", "minecraft:brewing_stand", "minecraft:cauldron", "minecraft:anvil", "minecraft:banner",
			"minecraft:painting", "tracescout:villager_hall", "tracescout:iron_golem", "tracescout:livestock_pen", "tracescout:pet",
			"tracescout:dropped_item"))); // villagers harvest and throw food, chickens lay eggs: drops are part of village life
		natural("nether fortress", NETHER, 80, union(SHAPES, CHESTS, LIGHT_AND_BUILD));
		natural("bastion", NETHER, 64, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:banner")));
		natural("end city", END, 48, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:brewing_stand", "minecraft:item_frame",
			"minecraft:banner", "minecraft:player_head")));
		natural("ocean monument", OVERWORLD, 64, union(SHAPES, LIGHT_AND_BUILD));
		natural("jungle temple", OVERWORLD, 24, union(SHAPES, CHESTS, LIGHT_AND_BUILD, Set.of(
			"minecraft:dispenser", "minecraft:piston", "minecraft:sticky_piston", "minecraft:repeater", "minecraft:comparator")));
		natural("dungeon", OVERWORLD, 16, union(CHESTS, LIGHT_AND_BUILD));

		// ruined portals: obsidian, chests and netherrack/magma patches that are not a player's portal
		natural("ruined portal", OVERWORLD, 20, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:obsidian", "tracescout:nether_portal")));
		natural("nether ruined portal", NETHER, 20, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:obsidian", "tracescout:nether_portal")));
		common("ruined portal", "minecraft:netherrack", "minecraft:magma_block", "minecraft:gold_block");
		common("nether ruined portal", "minecraft:gold_block"); // a nether-themed build should not count as one
		special("ruined portal", "minecraft:crying_obsidian", 2f);
		special("nether ruined portal", "minecraft:crying_obsidian", 2f);

		// woodland mansions: evokers only spawn there (and in raids, which leave no blocks), vindicators mostly
		natural("woodland mansion", OVERWORLD, 64, union(CHESTS, LIGHT_AND_BUILD, Set.of(
			"minecraft:bed", "minecraft:crafting_table", "minecraft:cauldron", "minecraft:brewing_stand", "minecraft:painting")));
		common("woodland mansion", "minecraft:dark_oak_planks", "minecraft:birch_planks");
		mob("evoker", "woodland mansion", 8f);
		mob("vindicator", "woodland mansion", 2f);
		// pillager outposts: banners on the tower, a caged iron golem
		natural("pillager outpost", OVERWORLD, 40, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:banner", "tracescout:iron_golem",
			"minecraft:crafting_table")));
		mob("pillager", "pillager outpost", 1f);
		// trail ruins, ocean ruins, desert wells and pyramids: suspicious sand and gravel are never in a player's inventory
		natural("ruins", OVERWORLD, 40, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:decorated_pot", "minecraft:candle",
			"minecraft:tnt")));
		common("ruins", "minecraft:mud_bricks", "minecraft:chiseled_sandstone", "minecraft:cut_sandstone");

		// Abandoned camps (Minecraft 26.3+): tents of white wool stairs with straw beds, chests, barrels, campfires,
		// crafting tables, small crop patches and cobwebs, in forests, taigas, jungles, savannas and meadows.
		if (McCompat.HAS_ABANDONED_CAMP) {
			natural("abandoned camp", OVERWORLD, 40, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:bed", "minecraft:crafting_table",
				"minecraft:farmland", "minecraft:cauldron", "tracescout:dropped_item")));
			common("abandoned camp", "minecraft:white_wool_stairs", "minecraft:straw_bed", "minecraft:oxidized_copper_golem_statue");
		}
		// Igloos, witch huts and shipwrecks have no block of their own that players do not also use, so they are only
		// known with a seed (see SeedStructures). Igloo basements hold infested stone bricks, which otherwise read as a
		// stronghold whose natural list has no beds or brewing stands.
		natural("igloo", OVERWORLD, 16, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:bed", "minecraft:furnace",
			"minecraft:crafting_table", "minecraft:brewing_stand", "minecraft:cauldron", "minecraft:sign")));
		natural("witch hut", OVERWORLD, 16, union(CHESTS, LIGHT_AND_BUILD, Set.of("minecraft:crafting_table", "minecraft:cauldron")));
		natural("shipwreck", OVERWORLD, 24, union(CHESTS, LIGHT_AND_BUILD));

		mob("chest_minecart", "mineshaft", 3f); // loot carts only come from generated mineshafts
		mob("shulker", "end city", 3f);
		mob("guardian", "ocean monument", 2f);
		mob("elder_guardian", "ocean monument", 8f);
		mob("blaze", "nether fortress", 2f);
		mob("wither_skeleton", "nether fortress", 2f);
		mob("piglin_brute", "bastion", 3f);
	}

	/** Evidence value of one marker block for one structure. */
	public static float unitsOf(String group, String blockId) {
		Map<String, Float> sp = SPECIAL.get(group);
		if (sp != null) {
			Float u = sp.get(blockId);
			if (u != null) return u;
		}
		if (STRONG_IDS.contains(blockId)) return STRONG;
		Set<String> common = COMMON_IDS.get(group);
		if (common != null && common.contains(blockId)) return COMMON;
		return SIGNATURE;
	}

	/** Tier number for the per-chunk caps: 0 strong, 1 signature, 2 common. */
	public static int tierOf(float units) {
		return units >= STRONG ? 0 : units >= SIGNATURE ? 1 : 2;
	}

	/** True if the structure can generate in this dimension (e.g. "minecraft:the_nether"). Custom groups are allowed everywhere. */
	public static boolean allowedIn(String group, String dim) {
		if (group.startsWith("age:")) return true;
		String d = DIMENSION.get(group);
		return d == null || dim == null || dim.endsWith(d);
	}

	/** The structure a mob belongs to (by entity id path, e.g. "shulker"), or null. */
	public static String mobGroup(String entityPath) {
		return MOB_GROUP.get(entityPath);
	}

	public static float mobUnits(String entityPath) {
		return MOB_UNITS.getOrDefault(entityPath, SIGNATURE);
	}

	/** Horizontal reach of a structure. Unknown (custom) groups use the fallback. */
	public static double radius(String group, double fallback) {
		Double r = RADIUS.get(group);
		return r != null ? r : Math.max(8.0, fallback);
	}

	/**
	 * True if a signal of this type inside this structure keeps its full value: it is something players make and the
	 * structure does not. Everything else counts as possibly part of the structure.
	 */
	public static boolean playerMadeIn(String group, String signalType) {
		return PLAYER_MADE.contains(signalType) && !isNatural(group, signalType);
	}

	/** True if this signal type is player-made in at least some structure (only those can stop a structure's chain). */
	public static boolean mayBePlayerMade(String signalType) {
		return PLAYER_MADE.contains(signalType);
	}

	/** True for structure names (not copper-age hints). */
	public static boolean isStructure(String group) {
		return group != null && !group.startsWith("age:");
	}

	/** True if this structure creates the signal type by itself, so it says little about players. Unknown groups use a safe default. */
	public static boolean isNatural(String group, String signalType) {
		Set<String> s = NATURAL.get(group);
		if (s == null) s = DEFAULT_NATURAL;
		return s.contains(signalType);
	}

	/**
	 * Picks the structure an area belongs to from the evidence found near it, or null. {@code near} maps a structure name
	 * to {all evidence, evidence from non-common blocks}. Enough total evidence is needed, and at least some of it must
	 * come from blocks that are not everyday building materials, unless the structure is one that can be proven by bulk
	 * and there is a lot of it. Names starting with "age:" are copper hints, not structures.
	 */
	public static String best(Map<String, double[]> near, double need) {
		double anchorNeed = Math.min(2.0, need);
		String best = null;
		double bestUnits = 0;
		for (Map.Entry<String, double[]> e : near.entrySet()) {
			String g = e.getKey();
			if (g.startsWith("age:")) continue;
			double[] v = e.getValue();
			boolean anchored = v[1] >= anchorNeed || (BULK.contains(g) && v[0] >= need * BULK_FACTOR);
			if (v[0] >= need && anchored && v[0] > bestUnits) {
				bestUnits = v[0];
				best = g;
			}
		}
		return best;
	}

	/**
	 * How much of an area this structure would have made by itself: the points of the area's signal types that the
	 * structure creates (each type at most {@code cap}, like the scoring). Used to choose between two structures an
	 * area sits in: a village above a mineshaft explains farmland, beds and villagers; the mineshaft does not.
	 */
	public static double explained(String group, Map<String, Double> typeW, double cap) {
		if (group == null || typeW == null) return 0;
		double sum = 0;
		for (Map.Entry<String, Double> e : typeW.entrySet()) {
			if (isNatural(group, e.getKey())) sum += Math.min(e.getValue(), cap);
		}
		return sum;
	}

	/**
	 * Like {@link #best}, but among the structures with enough evidence it picks the one that explains most of the
	 * area's signals, and only then the one with the most evidence. With one candidate it is the same as best.
	 */
	public static String bestFor(Map<String, double[]> near, double need, Map<String, Double> typeW, double cap) {
		double anchorNeed = Math.min(2.0, need);
		String best = null;
		double bestExplained = -1, bestUnits = 0;
		for (Map.Entry<String, double[]> e : near.entrySet()) {
			String g = e.getKey();
			if (g.startsWith("age:")) continue;
			double[] v = e.getValue();
			boolean anchored = v[1] >= anchorNeed || (BULK.contains(g) && v[0] >= need * BULK_FACTOR);
			if (v[0] < need || !anchored) continue;
			double ex = explained(g, typeW, cap);
			if (best == null || ex > bestExplained + 1e-9 || (Math.abs(ex - bestExplained) <= 1e-9 && v[0] > bestUnits)) {
				best = g;
				bestExplained = ex;
				bestUnits = v[0];
			}
		}
		return best;
	}

	/** Share of an area's points (capped per type) that villages make by themselves, for {@link #villageByMakeup}. */
	public static final double VILLAGE_SHARE = 0.7;

	/** Villagers within this many blocks (horizontally) of an area count for {@link #villageByMakeup}. */
	public static final double VILLAGER_REACH = 64;

	/**
	 * A village recognised from the area itself, when no bell is close enough to prove it. Its points must be mostly
	 * things villages make (farmland, beds, workstations, villagers), and the village must show signs of life: a
	 * villager hall or an iron golem in the area, or at least 2 villagers around it. Village blocks around it (paths, hay)
	 * are also needed, unless 3 or more villagers are around: desert and savanna villages have few of those, and at
	 * night their villagers sleep in separate houses, so they never form a hall. A real base next to a
	 * village still has things villages never make (ender chests, shulkers, signs, item frames...), which keeps it
	 * under the share and so outside the village.
	 */
	public static boolean villageByMakeup(Map<String, double[]> near, double need, Map<String, Double> typeW, double cap, int villagersNear) {
		if (typeW == null) return false;
		double[] v = near.get("village");
		double blocks = v == null ? 0 : v[0];
		boolean alive = typeW.containsKey("tracescout:villager_hall") || typeW.containsKey("tracescout:iron_golem") || villagersNear >= 2;
		if (!alive) return false;
		if (blocks < need && villagersNear < 3) return false;
		double total = 0;
		for (double w : typeW.values()) total += Math.min(w, cap);
		return total > 0 && explained("village", typeW, cap) >= VILLAGE_SHARE * total;
	}

	/** As above, with no villagers counted around the area. */
	public static boolean villageByMakeup(Map<String, double[]> near, double need, Map<String, Double> typeW, double cap) {
		return villageByMakeup(near, need, typeW, cap, 0);
	}

	public static Map<String, List<String>> defaultMarkers() {
		Map<String, List<String>> m = new LinkedHashMap<>();
		m.put("trial chamber", List.of(
			"minecraft:trial_spawner", "minecraft:vault", "minecraft:heavy_core",
			"minecraft:copper_bulb", "minecraft:exposed_copper_bulb", "minecraft:weathered_copper_bulb", "minecraft:oxidized_copper_bulb",
			"minecraft:waxed_copper_bulb", "minecraft:waxed_exposed_copper_bulb", "minecraft:waxed_weathered_copper_bulb",
			"minecraft:waxed_oxidized_copper_bulb", "minecraft:copper_grate", "minecraft:exposed_copper_grate",
			"minecraft:weathered_copper_grate", "minecraft:oxidized_copper_grate", "minecraft:waxed_copper_grate",
			"minecraft:waxed_exposed_copper_grate", "minecraft:waxed_weathered_copper_grate", "minecraft:waxed_oxidized_copper_grate",
			"minecraft:tuff_bricks", "minecraft:chiseled_tuff", "minecraft:chiseled_tuff_bricks", "minecraft:polished_tuff",
			"minecraft:tuff_brick_stairs", "minecraft:tuff_brick_slab", "minecraft:tuff_brick_wall",
			"minecraft:polished_tuff_stairs", "minecraft:polished_tuff_slab", "minecraft:polished_tuff_wall",
			"minecraft:waxed_copper_block", "minecraft:waxed_cut_copper", "minecraft:waxed_oxidized_cut_copper",
			"minecraft:waxed_copper_door", "minecraft:waxed_copper_trapdoor", "minecraft:crafter"));
		m.put("ancient city", List.of(
			"minecraft:reinforced_deepslate", "minecraft:sculk", "minecraft:sculk_vein", "minecraft:sculk_sensor",
			"minecraft:calibrated_sculk_sensor", "minecraft:sculk_shrieker", "minecraft:sculk_catalyst",
			"minecraft:deepslate_bricks", "minecraft:cracked_deepslate_bricks", "minecraft:deepslate_tiles",
			"minecraft:cracked_deepslate_tiles", "minecraft:deepslate_tile_stairs", "minecraft:deepslate_tile_slab",
			"minecraft:chiseled_deepslate", "minecraft:soul_lantern", "minecraft:deepslate_brick_stairs",
			"minecraft:deepslate_brick_slab", "minecraft:deepslate_brick_wall", "minecraft:deepslate_tile_wall",
			"minecraft:polished_deepslate", "minecraft:polished_deepslate_stairs", "minecraft:polished_deepslate_slab",
			"minecraft:polished_deepslate_wall", "minecraft:cobbled_deepslate_wall", "minecraft:cobbled_deepslate_stairs",
			"minecraft:cobbled_deepslate_slab", "minecraft:polished_basalt", "minecraft:gray_wool", "minecraft:light_blue_wool",
			"minecraft:gray_carpet", "minecraft:light_blue_carpet", "minecraft:soul_fire", "minecraft:soul_sand",
			"minecraft:dark_oak_fence", "minecraft:packed_ice", "minecraft:blue_ice", "minecraft:skeleton_skull", "minecraft:skeleton_wall_skull"));
		// spawners are only a dungeon's marker: the block is the same in every structure, so as a mineshaft,
		// fortress or bastion marker every dungeon was a mineshaft too, and a fortress's blaze spawner a bastion
		m.put("mineshaft", List.of(
			"minecraft:cobweb", "minecraft:oak_planks", "minecraft:oak_fence",
			"minecraft:dark_oak_planks", "minecraft:dark_oak_fence", "minecraft:rail"));
		m.put("village", List.of("minecraft:bell", "minecraft:hay_block", "minecraft:dirt_path"));
		m.put("stronghold", List.of(
			"minecraft:end_portal_frame", "minecraft:end_portal", "minecraft:infested_stone_bricks",
			"minecraft:infested_cracked_stone_bricks", "minecraft:infested_mossy_stone_bricks", "minecraft:infested_chiseled_stone_bricks"));
		m.put("nether fortress", List.of(
			"minecraft:nether_bricks", "minecraft:nether_brick_fence", "minecraft:nether_wart",
			"minecraft:nether_brick_stairs"));
		// plain blackstone is left out on purpose: whole basalt delta biomes are made of it
		m.put("bastion", List.of(
			"minecraft:gilded_blackstone", "minecraft:polished_blackstone_bricks",
			"minecraft:cracked_polished_blackstone_bricks", "minecraft:chiseled_polished_blackstone"));
		m.put("end city", List.of(
			"minecraft:purpur_block", "minecraft:purpur_pillar", "minecraft:purpur_stairs", "minecraft:end_rod", "minecraft:end_stone_bricks"));
		m.put("ocean monument", List.of(
			"minecraft:prismarine_bricks", "minecraft:dark_prismarine", "minecraft:sea_lantern", "minecraft:wet_sponge"));
		m.put("jungle temple", List.of("minecraft:tripwire_hook", "minecraft:tripwire", "minecraft:mossy_cobblestone"));
		m.put("dungeon", List.of("minecraft:spawner", "minecraft:mossy_cobblestone"));
		m.put("ruined portal", List.of("minecraft:crying_obsidian", "minecraft:netherrack", "minecraft:magma_block", "minecraft:gold_block"));
		m.put("nether ruined portal", List.of("minecraft:crying_obsidian", "minecraft:gold_block"));
		// no logs: mansions stand in dark forests, which are full of them
		m.put("woodland mansion", List.of("minecraft:dark_oak_planks", "minecraft:birch_planks"));
		// camps have no block of their own players cannot make: their tents are recognised by shape (TemplateIndex) or
		// placed by a seed; these only add a little. (Cobwebs are excluded because mineshafts are full of
		// them, so a base in a mineshaft could be taken for a camp, whose beds and chests are natural.)
		if (McCompat.HAS_ABANDONED_CAMP)
			m.put("abandoned camp", List.of("minecraft:white_wool_stairs", "minecraft:straw_bed", "minecraft:oxidized_copper_golem_statue"));
		// no plain terracotta: badlands are made of it
		m.put("ruins", List.of("minecraft:suspicious_sand", "minecraft:suspicious_gravel",
			"minecraft:mud_bricks", "minecraft:chiseled_sandstone", "minecraft:cut_sandstone"));
		return m;
	}

	/** Marker ids that older versions added by default and that are now known to cause false matches. */
	public static Map<String, List<String>> retiredMarkers() {
		return Map.of(
			"bastion", List.of("minecraft:blackstone", "minecraft:spawner"),
			// whole forests and badlands are made of these, so they spread structures over the land
			"mineshaft", List.of("minecraft:oak_log", "minecraft:dark_oak_log", "minecraft:spawner"),
			"abandoned camp", List.of("minecraft:cobweb"),
			"woodland mansion", List.of("minecraft:dark_oak_log"),
			"ruins", List.of("minecraft:terracotta"),
			// a spawner is in every kind of structure; it only marks dungeons
			"nether fortress", List.of("minecraft:spawner"));
	}
}
