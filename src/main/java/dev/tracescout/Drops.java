package dev.tracescout;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Items that lie on the ground without any player being involved, so a dropped item of that kind says nothing about
 * players: chickens lay eggs, armadillos and baby turtles shed scutes, farmer villagers harvest crops and throw food to
 * each other, zombies and skeletons burning at dawn drop their loot, squid stranded on land drop ink, foxes drop what
 * they carry. The list is in the config ({@code ignoredDrops}) and can be edited.
 *
 * <p>No Minecraft classes are used here, so it can be tested on its own.
 */
public final class Drops {
	private Drops() {}

	public static List<String> defaults() {
		return List.of(
			// animals
			"minecraft:egg", "minecraft:blue_egg", "minecraft:brown_egg", "minecraft:armadillo_scute", "minecraft:turtle_scute",
			"minecraft:feather", "minecraft:sweet_berries", "minecraft:glow_berries",
			// villagers: farmers harvest and replant, and share food by throwing it
			"minecraft:wheat", "minecraft:wheat_seeds", "minecraft:bread", "minecraft:carrot", "minecraft:potato",
			"minecraft:beetroot", "minecraft:beetroot_seeds", "minecraft:poisonous_potato",
			// mobs dying without a player: burning at dawn, falling, drowning, lava
			"minecraft:rotten_flesh", "minecraft:bone", "minecraft:arrow", "minecraft:string", "minecraft:spider_eye",
			"minecraft:ink_sac", "minecraft:glow_ink_sac", "minecraft:slime_ball", "minecraft:copper_ingot",
			"minecraft:kelp", "minecraft:nautilus_shell");
	}

	/** Lower case, with "minecraft:" added when no namespace is given, so "Egg" and "minecraft:egg" match. */
	public static String normalize(String id) {
		if (id == null) return "";
		String s = id.trim().toLowerCase(Locale.ROOT);
		if (s.isEmpty()) return s;
		return s.contains(":") ? s : "minecraft:" + s;
	}

	public static Set<String> normalizeAll(Collection<String> ids) {
		Set<String> out = new HashSet<>();
		if (ids != null) for (String id : ids) {
			String n = normalize(id);
			if (!n.isEmpty()) out.add(n);
		}
		return out;
	}

	/** True if a dropped item of this kind should not count. An item that cannot be read still counts. */
	public static boolean ignored(String itemId, Set<String> normalizedIgnored) {
		return itemId != null && !itemId.isEmpty() && normalizedIgnored.contains(normalize(itemId));
	}
}
