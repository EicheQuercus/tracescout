package dev.tracescout;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The block weight and structure-marker tables: what each block is worth, which structure groups it marks,
 * and whether it is a building block or a natural light source. Rebuilt when the weights or settings change.
 */
final class BlockTables {
	/** Light sources that exist naturally; a lit area with none of these nearby was lit by a player. */
	static final Set<String> NATURAL_EMITTERS = Set.of(
		"lava", "fire", "soul_fire", "magma_block", "glowstone", "shroomlight", "cave_vines", "cave_vines_plant",
		"crying_obsidian", "sea_pickle", "lava_cauldron", "nether_portal", "amethyst_cluster", "large_amethyst_bud",
		"sculk_catalyst", "glow_lichen", "end_portal", "end_gateway");

	/**
	 * Everything the scans need to know about one block, in a single identity-keyed entry: its weight and
	 * signal key, its structure-marker groups/units/group indices, and whether it is a building block or a natural
	 * light source. A block is absent from the map when none of these apply, so a lookup miss is a null.
	 */
	record BlockMeta(double weight, String key, boolean weighted,
	                 String[] markerGroups, float[] markerUnits, int[] markerGroupIdx,
	                 boolean built, boolean emitter) {}

	private final Tracker t;
	/** One entry per interesting block; blocks with nothing to report are absent, so a miss is a null. */
	Map<Block, BlockMeta> blockMeta = new IdentityHashMap<>();
	/** Whether the tables hold at least one weighted / marker / built / emitter block, so emptiness is an O(1) check. */
	boolean anyWeighted = false, anyMarker = false, anyBuilt = false, anyEmitter = false;
	int markerGroupCount = 0;

	// predicates are created once so that section checks do not allocate
	final Predicate<BlockState> isWeighted = s -> { BlockMeta m = blockMeta.get(s.getBlock()); return m != null && m.weighted(); };
	final Predicate<BlockState> isMarker = s -> { BlockMeta m = blockMeta.get(s.getBlock()); return m != null && m.markerGroups() != null; };
	final Predicate<BlockState> isBuiltBlock = s -> { BlockMeta m = blockMeta.get(s.getBlock()); return m != null && m.built(); };
	final Predicate<BlockState> isEmitter = s -> { BlockMeta m = blockMeta.get(s.getBlock()); return m != null && m.emitter(); };

	private int weightRev = -1;
	private boolean weightsBuilt = false;
	/** The settings signature the tables were built for. */
	int scanSig = 0;

	BlockTables(Tracker t) {
		this.t = t;
	}

	/** Marker lists depend on the dimension, so forget them on a dimension or server change. */
	void onReset() {
		weightRev = -1;
	}

	/** True if this block state is a block that indicates building (used by the terrain delta). */
	boolean isBuilt(BlockState st) {
		BlockMeta m = blockMeta.get(st.getBlock());
		return m != null && m.built();
	}

	void ensureWeights(Config cfg) {
		if (weightRev != cfg.revision) rebuildWeights(cfg);
	}

	/** Crafted building blocks that are rare in the wild outside structures. */
	private static boolean isBuilt(String path) {
		return path.endsWith("_planks") || path.equals("cobblestone") || path.endsWith("_concrete") || path.equals("glass")
			|| path.endsWith("_stained_glass") || path.endsWith("_glazed_terracotta") || path.equals("tinted_glass")
			|| path.equals("smooth_stone") || path.equals("quartz_block") || path.equals("quartz_bricks")
			|| path.equals("smooth_quartz") || path.equals("quartz_pillar") || path.equals("chiseled_quartz_block");
	}

	private static boolean typeEnabled(String key, Config cfg) {
		switch (key) {
			case "minecraft:sign":
				return cfg.detectSigns;
			case "minecraft:banner", "minecraft:player_head":
				return cfg.detectDecor;
			case "tracescout:crop_farm":
				return cfg.detectCrops;
			case "tracescout:backfill":
				return cfg.detectBackfill;
			case "tracescout:ore_gap":
				return cfg.detectOreGap;
			case "tracescout:hidden_cave":
				return cfg.detectGhostCaves;
			case "tracescout:logout_spot":
				return cfg.logLogoutSpots;
			default:
				return true;
		}
	}

	/** Copper oxidation stage of a block id, or null if it is not an unwaxed oxidising copper block. */
	static String copperAge(String id) {
		String path = id.substring(id.indexOf(':') + 1);
		if (!path.contains("copper") || path.contains("ore") || path.contains("raw_") || path.startsWith("waxed_")
			|| path.contains("torch") || path.contains("lantern") || path.contains("golem") || path.contains("chest")) return null;
		// (copper chests and golem statues come already oxidised in 26.3's abandoned camps, so they say nothing about age)
		if (path.startsWith("oxidized_")) return "age:oxidized";
		if (path.startsWith("weathered_")) return "age:weathered";
		if (path.startsWith("exposed_")) return "age:exposed";
		return "age:fresh";
	}

	/** A number that changes whenever a setting that affects what the scans find changes. */
	private int signature(Config c) {
		return Objects.hash(t.dim, c.detectBlocks, c.detectPortals, c.detectIce, c.detectStrips, c.detectCopperAge, c.suppressStructures,
			c.weights, c.structureMarkers, c.signKeywords, c.detectSigns, c.signKeywordsEnabled, c.signPlayerNames,
			c.detectDecor, c.detectVillagers, c.detectPens, c.detectPets, c.detectNamed, c.detectVehicles, c.detectLit,
			c.detectCrops, c.logLogoutSpots, c.detectBuilt, c.detectNetherRoof, c.detectBackfill, c.detectOreGap, c.detectGhostCaves, c.detectShafts, c.detectStairs, c.detectWide, c.detectLive,
			c.presence,
			c.penMinAnimals, c.hallMinVillagers, c.litCaveLight, c.builtMinPerCell, c.builtMinY, c.undergroundLightMaxY,
			c.iceRunMin, c.stripMineMinLength, c.stairMinSteps, c.shaftMinHeight, c.wideMinLength, c.stripPrimeMult,
			c.chunkActivity, c.soundLocator, c.terrainDelta,
			c.stripOwMin, c.stripOwMax, c.stripOwPrimeMin, c.stripOwPrimeMax, c.stripNeMin, c.stripNeMax,
			c.stripNePrimeMin, c.stripNePrimeMax, c.stripEnMin, c.stripEnMax, c.obsidianMinY, c.templateMatching);
	}

	private void rebuildWeights(Config cfg) {
		weightRev = cfg.revision;
		int sig = signature(cfg);
		if (sig == scanSig && weightsBuilt) return; // only display settings changed: nothing to rescan
		scanSig = sig;
		weightsBuilt = true;

		blockMeta = new IdentityHashMap<>();
		Map<String, Integer> groupNumbers = new HashMap<>();
		t.customEntityW = new HashMap<>();
		// Structure markers are only collected when something uses them, and only for structures of this dimension
		// (a nether wart farm in the Overworld says nothing about nether fortresses).
		Map<String, List<String>> byBlock = new HashMap<>();
		if (cfg.suppressStructures) {
			for (Map.Entry<String, List<String>> e : cfg.structureMarkers.entrySet()) {
				if (e.getValue() == null || !Structures.allowedIn(e.getKey(), t.dim)) continue;
				for (String id : e.getValue()) byBlock.computeIfAbsent(id, k -> new ArrayList<>()).add(e.getKey());
			}
		}
		Set<String> blockIds = new HashSet<>();
		t.templates.resetBlocks();
		boolean templatesOn = cfg.templateMatching && cfg.suppressStructures;
		if (!templatesOn) t.templates.clear(); // switched off: forget the pieces too (the map stops naming them)
		for (Block b : BuiltInRegistries.BLOCK) {
			String id = BuiltInRegistries.BLOCK.getKey(b).toString();
			blockIds.add(id);
			t.templates.considerBlock(b, id, templatesOn);
			String key = SignalKeys.groupKey(id);
			Double w = cfg.detectBlocks ? cfg.weights.get(key) : null;
			String bpath = id.substring(id.indexOf(':') + 1);
			boolean built = (cfg.detectBuilt || cfg.terrainDelta) && isBuilt(bpath);
			boolean emitter = cfg.detectLit && NATURAL_EMITTERS.contains(bpath);
			boolean weighted = w != null && w > 0 && typeEnabled(key, cfg);
			double weight = 0;
			String weightKey = null;
			if (weighted) {
				// a bed is two blocks; each half carries half the points so one bed counts once
				weight = key.equals("minecraft:bed") ? w / 2 : w;
				weightKey = key;
			}
			String[] markerGroups = null;
			float[] markerUnitsArr = null;
			int[] markerGroupIdxArr = null;
			List<String> groups = byBlock.get(id);
			String age = cfg.detectCopperAge ? copperAge(id) : null;
			if (groups != null || age != null) {
				List<String> g = groups == null ? new ArrayList<>() : new ArrayList<>(groups);
				float[] u = new float[g.size() + (age != null ? 1 : 0)];
				for (int i = 0; i < g.size(); i++) u[i] = Structures.unitsOf(g.get(i), id);
				if (age != null) {
					g.add(age);
					u[u.length - 1] = 1f;
				}
				markerGroups = g.toArray(new String[0]);
				markerUnitsArr = u;
				int[] gi = new int[g.size()];
				for (int i = 0; i < g.size(); i++) gi[i] = groupNumbers.computeIfAbsent(g.get(i), k -> groupNumbers.size());
				markerGroupIdxArr = gi;
			}
			if (weighted || markerGroups != null || built || emitter) {
				blockMeta.put(b, new BlockMeta(weight, weightKey, weighted, markerGroups, markerUnitsArr, markerGroupIdxArr, built, emitter));
			}
		}
		// Double chests share the chest block, so chests must be scanned whenever double chests are enabled.
		if (cfg.detectBlocks && cfg.weights.getOrDefault("minecraft:double_chest", 0.0) > 0) {
			for (int ci = 0; ci < 2; ci++) {
				Block chest = ci == 0 ? Blocks.CHEST : Blocks.TRAPPED_CHEST;
				BlockMeta m = blockMeta.get(chest);
				if (m == null || !m.weighted()) {
					blockMeta.put(chest, new BlockMeta(0.001, ci == 0 ? "minecraft:chest" : "minecraft:trapped_chest", true,
						m != null ? m.markerGroups() : null, m != null ? m.markerUnits() : null, m != null ? m.markerGroupIdx() : null,
						m != null && m.built(), m != null && m.emitter()));
				}
			}
		}
		// entity types you gave points to yourself (for example minecraft:warden), except ones handled specially
		for (EntityType<?> et : BuiltInRegistries.ENTITY_TYPE) {
			String id = BuiltInRegistries.ENTITY_TYPE.getKey(et).toString();
			Double w = cfg.weights.get(id);
			if (w == null || w <= 0) continue;
			String path = id.substring(id.indexOf(':') + 1);
			if (path.equals("item_frame") || path.equals("glow_item_frame") || path.equals("armor_stand") || path.equals("painting")
				|| path.equals("item") || path.equals("experience_orb") || path.equals("player")) continue;
			if (!blockIds.contains(id)) t.customEntityW.put(et, new Tracker.CustomEntityWeight(id, w));
		}
		markerGroupCount = groupNumbers.size();
		anyWeighted = false;
		anyMarker = false;
		anyBuilt = false;
		anyEmitter = false;
		for (BlockMeta m : blockMeta.values()) {
			if (m.weighted()) anyWeighted = true;
			if (m.markerGroups() != null) anyMarker = true;
			if (m.built()) anyBuilt = true;
			if (m.emitter()) anyEmitter = true;
		}
		t.entities.clearMobMarkerCache();
		t.chunkScanner.rescanAll();
	}
}
