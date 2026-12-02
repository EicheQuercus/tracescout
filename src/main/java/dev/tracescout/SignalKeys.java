package dev.tracescout;

import java.util.Set;

/**
 * Which signal type a block gives ("minecraft:oak_bed" and "minecraft:red_bed" are both "minecraft:bed"). Shared by
 * the chunk scan and the structure templates, so a template's own beds and chests are recognised as the same signals
 * the scan finds. No Minecraft classes are used here.
 */
public final class SignalKeys {
	private SignalKeys() {}

	/**
	 * Placed light sources: torches, lanterns, lamps, campfires, end rods, froglights (not glowstone or shroomlight, which
	 * are natural). Sea lanterns are excluded: the Ocean Monument generates them.
	 */
	public static boolean isLightBlock(String path) {
		if (path.contains("redstone_torch") || path.contains("redstone_wall_torch")) return false;
		return path.endsWith("torch") || (path.endsWith("lantern") && !path.equals("sea_lantern"))
			|| path.equals("redstone_lamp") || path.equals("campfire")
			|| path.equals("soul_campfire") || path.equals("end_rod") || path.endsWith("froglight");
	}

	/** The signal key for a block id ("minecraft:white_bed" to "minecraft:bed"); other ids are returned as they are. */
	public static String groupKey(String id) {
		String path = id.substring(id.indexOf(':') + 1);
		if (path.endsWith("shulker_box")) return "minecraft:shulker_box";
		// copper chests (any age, waxed or not) are chests; filled cauldrons are cauldrons
		if (path.endsWith("copper_chest")) return "minecraft:chest";
		if (path.endsWith("_cauldron")) return "minecraft:cauldron";
		if (path.endsWith("_bed")) return "minecraft:bed";
		if (path.equals("chipped_anvil") || path.equals("damaged_anvil")) return "minecraft:anvil";
		if (path.endsWith("_lightning_rod")) return "minecraft:lightning_rod";
		if (path.endsWith("_sign")) return "minecraft:sign";
		if (path.endsWith("_banner")) return "minecraft:banner";
		if (path.equals("player_head") || path.equals("player_wall_head")) return "minecraft:player_head";
		if (isLightBlock(path)) return "tracescout:underground_light"; // copper lanterns before the waxed-copper rule
		if (path.startsWith("waxed_") && path.contains("copper") && !path.contains("ore")) return "minecraft:waxed_copper";
		if (path.equals("candle") || path.endsWith("_candle")) return "minecraft:candle";
		if (path.equals("cake") || path.endsWith("candle_cake")) return "minecraft:cake";
		switch (path) {
			case "rail", "powered_rail", "detector_rail", "activator_rail":
				return "minecraft:rail";
			default:
				return id.contains(":") ? id : "minecraft:" + id;
		}
	}

	/** Chest kinds that are the same storage for comparing with a template (a double chest is two chest blocks). */
	private static final Set<String> CHESTS = Set.of("minecraft:chest", "minecraft:trapped_chest", "minecraft:double_chest");

	/** True if two signal types are the same thing for comparing a structure with its template. */
	public static boolean sameKind(String a, String b) {
		if (a == null || b == null) return false;
		if (a.equals(b)) return true;
		return CHESTS.contains(a) && CHESTS.contains(b);
	}
}
