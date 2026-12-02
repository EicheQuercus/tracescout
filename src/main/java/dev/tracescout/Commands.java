package dev.tracescout;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/** /tracescout... client commands: status, quiet zones, scan settings, points and tool switches. */
public final class Commands {
	private Commands() {}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
			literal("tracescout")
				.then(literal("status").executes(Commands::status))
				.then(literal("why").executes(Commands::why))
				.then(literal("map").executes(c -> {
					TraceScoutClient.openLater(() -> new WorldMapScreen(null));
					return 1;
				}))
				// a world seed the player already has (never worked out by the mod): places natural structures exactly
				.then(literal("seed")
					.executes(c -> {
						Minecraft mc = Minecraft.getInstance();
						if (mc.level != null) SeedMode.INSTANCE.refresh(mc);
						msg(c, "Seed mode: " + SeedMode.INSTANCE.status());
						return 1;
					})
					.then(literal("clear").executes(c -> {
						Config.setSeedFor(AreaMemory.serverKey(Minecraft.getInstance()), null);
						msg(c, "Forgot the seed you gave for this server or world. " + (SeedMode.singleplayerSeed(Minecraft.getInstance()) != null
							&& Config.INSTANCE.seedFromSingleplayer ? "In single player the world's own seed is still used (setting \"Seed from single player\")."
							: "Structures are judged by their shapes and blocks again."));
						return 1;
					}))
					.then(argument("seed", StringArgumentType.greedyString()).executes(c -> {
						String text = StringArgumentType.getString(c, "seed").trim();
						if (SeedStructures.parseSeed(text) == null) {
							msg(c, "Give the seed as /seed shows it, e.g. /tracescout seed -4172144997902289642");
							return 0;
						}
						Config.setSeedFor(AreaMemory.serverKey(Minecraft.getInstance()), text);
						msg(c, "Seed saved for this server. Structures around loaded chunks are now placed from it; if it does not "
							+ "match this world, seed mode switches itself off. /tracescout seed shows how it is doing.");
						return 1;
					})))
				.then(literal("mouse").executes(c -> {
					MouseProbe.debug = !MouseProbe.debug;
					msg(c, MouseProbe.debug ? "Mouse readout on: open the chunk map, hold the left button, and see which line turns green" : "Mouse readout off");
					return 1;
				}))
				.then(literal("players").executes(Commands::players))
				.then(literal("mark")
					.then(literal("real").executes(c -> mark(c, true)))
					.then(literal("false").executes(c -> mark(c, false))))
				.then(literal("learn")
					.then(literal("list").executes(Commands::listLearning))
					.then(literal("reset").executes(c -> {
						Tracker.INSTANCE.resetLearning();
						msg(c, "Forgot everything learned from your marks on this server");
						return 1;
					})))
				.then(literal("events").executes(Commands::listEvents))
				.then(literal("chunks")
					.then(literal("forget").executes(c -> {
						Tracker.INSTANCE.forgetAges();
						msg(c, "Forgot the saved chunk ages of this server and dimension");
						return 1;
					})))
				.then(literal("goto").executes(c -> {
					msg(c, TraceScoutClient.walkToTarget(Minecraft.getInstance()));
					return 1;
				}))
				.then(literal("stop").executes(c -> {
					boolean was = TrailFollower.active() || Config.INSTANCE.followTrail;
					TrailFollower.stop(null);
					TraceScoutClient.stopWalk();
					if (BaritoneBridge.available()) {
						BaritoneBridge.cancel();
						msg(c, was ? "Stopped following the trail" : "Told Baritone to stop");
					} else {
						msg(c, was ? "Stopped following the trail" : "Nothing to stop (Baritone is not installed)");
					}
					return 1;
				}))
				.then(literal("quiet")
					.then(literal("add")
						.then(argument("name", StringArgumentType.word())
							.executes(c -> addZone(c, 32))
							.then(argument("radius", IntegerArgumentType.integer(4, 1024))
								.executes(c -> addZone(c, IntegerArgumentType.getInteger(c, "radius"))))))
					.then(literal("remove")
						.then(argument("name", StringArgumentType.word()).executes(Commands::removeZone)))
					.then(literal("list").executes(Commands::listZones)))
				.then(literal("radius")
					.then(argument("chunks", IntegerArgumentType.integer(1, 64)).executes(c -> {
						Config.INSTANCE.radiusChunks = IntegerArgumentType.getInteger(c, "chunks");
						saved();
						msg(c, "Detection radius set to " + Config.INSTANCE.radiusChunks + " chunks");
						return 1;
					})))
				.then(literal("threshold")
					.then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c -> {
						Config.INSTANCE.confidenceThreshold = IntegerArgumentType.getInteger(c, "percent");
						saved();
						msg(c, "Confidence threshold set to " + Config.INSTANCE.confidenceThreshold + "%");
						return 1;
					})))
				.then(literal("rescan")
					.then(argument("seconds", IntegerArgumentType.integer(2, 600)).executes(c -> {
						Config.INSTANCE.rescanSeconds = IntegerArgumentType.getInteger(c, "seconds");
						saved();
						msg(c, "Each chunk is rescanned every " + Config.INSTANCE.rescanSeconds + "s");
						return 1;
					})))
				.then(literal("budget")
					.then(argument("ms", DoubleArgumentType.doubleArg(0.5, 20.0)).executes(c -> {
						Config.INSTANCE.scanBudgetMs = DoubleArgumentType.getDouble(c, "ms");
						saved();
						msg(c, "Scan time budget set to " + Config.INSTANCE.scanBudgetMs + " ms per tick");
						return 1;
					})))
				.then(literal("weight")
						.then(literal("list").executes(Commands::listWeights))
						.then(literal("reset").executes(c -> {
							Config.INSTANCE.weights = Config.defaultWeights();
							saved();
							Tracker.INSTANCE.rescanAll();
							msg(c, "All signal points reset to defaults");
							return 1;
						}))
						.then(argument("id", StringArgumentType.string())
							.then(argument("points", DoubleArgumentType.doubleArg(0, 100)).executes(Commands::setWeight))))
				.then(literal("tool")
					.then(literal("list").executes(Commands::listTools))
					.then(literal("allon").executes(c -> bulk(c, "all on")))
					.then(literal("alloff").executes(c -> bulk(c, "all off")))
					.then(literal("lowcost").executes(c -> bulk(c, "lowcost")))
					.then(literal("defaults").executes(c -> bulk(c, "defaults")))
					.then(argument("name", StringArgumentType.word())
						.executes(c -> setTool(c, null))
						.then(literal("on").executes(c -> setTool(c, true)))
						.then(literal("off").executes(c -> setTool(c, false)))))
					.then(literal("portal")
					.then(literal("reset").executes(c -> {
						Tracker.INSTANCE.resetPortalMemory();
						msg(c, "Forgot which portals you have already visited");
						return 1;
					})))
		));
	}

	/** /tracescout tool name [on|off]: without on/off the tool is flipped. */
	private static int setTool(CommandContext<FabricClientCommandSource> c, Boolean value) {
		String name = StringArgumentType.getString(c, "name");
		Tools.Tool t = Tools.byId(name);
		if (t == null) {
			msg(c, "Unknown tool '" + name + "'. See /tracescout tool list");
			return 0;
		}
		boolean v = value != null ? value : !t.on();
		t.set(v);
		msg(c, t.name() + (t.on() ? " on" : " off"));
		return 1;
	}

	private static int bulk(CommandContext<FabricClientCommandSource> c, String what) {
		switch (what) {
			case "all on" -> Tools.setAll(true);
			case "all off" -> Tools.setAll(false);
			case "lowcost" -> Tools.lowCost();
			default -> Tools.defaults();
		}
		msg(c, switch (what) {
			case "all on" -> "All detection tools on";
			case "all off" -> "All detection tools off";
			case "lowcost" -> "Low-cost mode: the most expensive tools are off";
			default -> "Every tool is back to its default";
		} + " (" + Tools.countOn() + "/" + Tools.all().size() + " on)");
		return 1;
	}

	private static int listTools(CommandContext<FabricClientCommandSource> c) {
		for (String g : Tools.groups()) {
			StringBuilder line = new StringBuilder(g).append(": ");
			boolean first = true;
			for (Tools.Tool t : Tools.all()) {
				if (!t.group().equals(g)) continue;
				if (!first) line.append(", ");
				line.append(t.id()).append(t.on() ? " \u00a7aon\u00a7r" : " \u00a7coff\u00a7r");
				first = false;
			}
			msg(c, line.toString());
		}
		msg(c, "Change one with /tracescout tool <name> [on / off]");
		return 1;
	}

	/** Entities handled by dedicated tools rather than custom entity weights. */
	private static final java.util.Set<String> SPECIAL_ENTITIES = java.util.Set.of(
		"item_frame", "glow_item_frame", "armor_stand", "painting", "item", "experience_orb", "player");

	/** Turns a typed name like "ender_chest" or "xp_orb" into the key used in the weights map, or null if unknown. */
	private static String resolveWeightKey(String raw) {
		String id = raw.toLowerCase(Locale.ROOT).trim();
		if (Config.INSTANCE.weights.containsKey(id)) return id;
		if (Config.INSTANCE.weights.containsKey("tracescout:" + id)) return "tracescout:" + id;
		if (Config.INSTANCE.weights.containsKey("minecraft:" + id)) return "minecraft:" + id;
		String key = id.contains(":") ? id : "minecraft:" + id;
		for (Block b : BuiltInRegistries.BLOCK) {
			if (BuiltInRegistries.BLOCK.getKey(b).toString().equals(key)) return SignalKeys.groupKey(key);
		}
		for (net.minecraft.world.entity.EntityType<?> t : BuiltInRegistries.ENTITY_TYPE) {
			if (BuiltInRegistries.ENTITY_TYPE.getKey(t).toString().equals(key)) {
				String path = key.substring(key.indexOf(':') + 1);
				return SPECIAL_ENTITIES.contains(path) ? null : key; // mobs, for example warden
			}
		}
		return null;
	}

	private static int setWeight(CommandContext<FabricClientCommandSource> c) {
		String raw = StringArgumentType.getString(c, "id");
		double points = DoubleArgumentType.getDouble(c, "points");
		String key = resolveWeightKey(raw);
		if (key == null) {
			msg(c, "Unknown name '" + raw + "'. Use a block or mob name like ender_chest or warden, a name from /tracescout weight list (for example strip_mine, sign_keyword, villager_hall, lit_cave), or a quoted id from another mod like \"somemod:thing\"");
			return 0;
		}
		Config.INSTANCE.weights.put(key, points);
		saved();
		Tracker.INSTANCE.rescanAll();
		msg(c, key + " now contributes " + points + " points" + (points == 0 ? " (disabled)" : ""));
		return 1;
	}

	private static int listWeights(CommandContext<FabricClientCommandSource> c) {
		List<Map.Entry<String, Double>> entries = new ArrayList<>(Config.INSTANCE.weights.entrySet());
		entries.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
		StringBuilder line = new StringBuilder();
		int n = 0;
		for (Map.Entry<String, Double> e : entries) {
			String name = e.getKey().replace("minecraft:", "").replace("tracescout:", "");
			if (line.length() > 0) line.append(", ");
			line.append(name).append("=").append(e.getValue());
			if (++n % 4 == 0) {
				msg(c, line.toString());
				line.setLength(0);
			}
		}
		if (line.length() > 0) msg(c, line.toString());
		return 1;
	}

	private static void saved() {
		Config.INSTANCE.changed();
		Config.INSTANCE.save();
	}

	private static void msg(CommandContext<FabricClientCommandSource> c, String text) {
		c.getSource().sendFeedback(Component.literal("[Trace Scout] " + text));
	}

	/**
	 * /tracescout players: everyone your client can see right now (name, coordinates, distance, direction, gear),
	 * nearest first, then players seen earlier in this dimension with where and when they were last seen.
	 * It only uses players the server has sent to your client; it cannot see anyone further away.
	 */
	private static int players(CommandContext<FabricClientCommandSource> c) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) return 0;
		Config cfg = Config.INSTANCE;
		var self = mc.player;
		String dim = Tracker.INSTANCE.dimension();
		if (dim.isEmpty()) dim = Util.dimKey(mc.level);

		List<net.minecraft.world.entity.player.Player> near = new ArrayList<>();
		for (net.minecraft.world.entity.player.Player p : mc.level.players()) if (p != self) near.add(p);
		near.sort((a, b) -> Double.compare(a.distanceToSqr(self), b.distanceToSqr(self)));

		java.util.Set<String> listed = new java.util.HashSet<>();
		if (near.isEmpty()) {
			msg(c, "No other players are loaded near you right now");
		} else {
			msg(c, "\u00a7bIn view (" + near.size() + "):");
			for (net.minecraft.world.entity.player.Player p : near) {
				String name = p.getName().getString();
				listed.add(name.toLowerCase(Locale.ROOT));
				var pos = p.blockPosition();
				double dx = p.getX() - self.getX(), dz = p.getZ() - self.getZ();
				String gear = cfg.showGear ? Sightings.extra(p) : "";
				msg(c, tag(name, cfg) + "\u00a7f" + name + " \u00a77" + pos.getX() + " " + pos.getY() + " " + pos.getZ() + "  \u00a7f"
					+ Util.distance(self, pos) + "m " + Util.compass(dx, dz) + " " + Util.vertical(self, pos)
					+ (gear.isEmpty() ? "" : " \u00a78[" + gear + "]"));
			}
		}

		if (cfg.trackSightings) {
			long now = System.currentTimeMillis();
			List<String> lines = new ArrayList<>();
			for (Sightings.Sighting s : Sightings.INSTANCE.all(dim)) {
				if (listed.contains(s.name().toLowerCase(Locale.ROOT))) continue;
				var pos = s.pos();
				double dx = pos.getX() + 0.5 - self.getX(), dz = pos.getZ() + 0.5 - self.getZ();
				lines.add(tag(s.name(), cfg) + "\u00a7f" + s.name() + " \u00a77" + pos.getX() + " " + pos.getY() + " " + pos.getZ() + "  \u00a7f"
					+ Util.distance(self, pos) + "m " + Util.compass(dx, dz) + " \u00a78" + ago((now - s.time()) / 1000L)
					+ (s.extra().isEmpty() ? "" : " [" + s.extra() + "]"));
				if (lines.size() >= 10) break;
			}
			if (!lines.isEmpty()) {
				msg(c, "\u00a7bSeen earlier (last known position):");
				for (String l : lines) msg(c, l);
			}
		} else {
			msg(c, "\u00a78(Player sightings are off, so nobody seen earlier is listed)");
		}
		return 1;
	}

	private static int mark(CommandContext<FabricClientCommandSource> c, boolean real) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return 0;
		msg(c, Tracker.INSTANCE.markArea(mc.player, real));
		return 1;
	}

	private static int listLearning(CommandContext<FabricClientCommandSource> c) {
		Tracker.INSTANCE.ensureLearning(Minecraft.getInstance());
		Learning l = Tracker.INSTANCE.learning;
		if (l.changedTypes() == 0) {
			msg(c, "Nothing learned yet. Mark areas with /tracescout mark real / false (or the keys) after you visit them");
			return 1;
		}
		msg(c, l.marks() + " marks on this server. Points multipliers:");
		List<Map.Entry<String, Double>> e = new ArrayList<>(l.factors().entrySet());
		e.sort((a, b) -> Double.compare(Math.abs(b.getValue() - 1), Math.abs(a.getValue() - 1)));
		StringBuilder line = new StringBuilder();
		int n = 0;
		for (Map.Entry<String, Double> en : e) {
			if (Math.abs(en.getValue() - 1) < 0.001) continue;
			if (line.length() > 0) line.append(", ");
			line.append(en.getKey().replace("minecraft:", "").replace("tracescout:", "")).append(" x").append(String.format(Locale.ROOT, "%.2f", en.getValue()));
			if (++n % 4 == 0) {
				msg(c, line.toString());
				line.setLength(0);
			}
		}
		if (line.length() > 0) msg(c, line.toString());
		return 1;
	}

	private static int listEvents(CommandContext<FabricClientCommandSource> c) {
		List<Tracker.WorldEvent> ev = Tracker.INSTANCE.worldEvents();
		if (ev.isEmpty()) {
			msg(c, "No world events heard yet (wither spawns, End portals opening, dragon kills)");
			return 1;
		}
		long now = System.currentTimeMillis();
		for (int i = ev.size() - 1; i >= 0; i--) {
			Tracker.WorldEvent e = ev.get(i);
			msg(c, e.what() + (e.maybeHidden() ? " (position hidden by the server)" : " at " + e.pos().getX() + " " + e.pos().getY() + " " + e.pos().getZ())
				+ (e.dim() == null ? ", any dimension" : ", " + e.dim().replace("minecraft:", "")) + ", " + ago((now - e.time()) / 1000L));
		}
		return 1;
	}

	private static String tag(String name, Config cfg) {
		String lower = name.toLowerCase(Locale.ROOT);
		if (cfg.friends.contains(lower)) return "\u00a7a[friend] ";
		if (cfg.watchList.contains(lower)) return "\u00a7c[watch] ";
		return "";
	}

	private static String ago(long sec) {
		if (sec < 60) return sec + "s ago";
		if (sec < 3600) return (sec / 60) + "m ago";
		return (sec / 3600) + "h " + (sec % 3600) / 60 + "m ago";
	}

	/** /tracescout why: how the area you are looking at (or the strongest one) was scored, and which structures were considered. */
	private static int why(CommandContext<FabricClientCommandSource> c) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return 0;
		Tracker t = Tracker.INSTANCE;
		Tracker.Cluster area = t.clusterInView(mc.player);
		if (area == null) area = t.strongestCluster();
		if (area == null) {
			msg(c, "No area to explain: look towards one, or wait for one to be found");
			return 1;
		}
		for (String line : t.explainArea(area)) msg(c, line);
		return 1;
	}

	private static int status(CommandContext<FabricClientCommandSource> c) {
		Config cfg = Config.INSTANCE;
		msg(c, "Detection " + cfg.detectionEnabled + ", HUD " + cfg.hudVisible + ", radius " + cfg.radiusChunks + "ch, threshold "
			+ cfg.confidenceThreshold + "%, areas " + Tracker.INSTANCE.clusters.size() + ", quiet zones " + cfg.quietZones.size()
			+ ", tools on " + Tools.countOn() + "/" + Tools.all().size());
		return 1;
	}

	private static int addZone(CommandContext<FabricClientCommandSource> c, int radius) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) return 0;
		String name = StringArgumentType.getString(c, "name");
		Config.INSTANCE.quietZones.removeIf(z -> z.name.equalsIgnoreCase(name));
		Config.QuietZone z = new Config.QuietZone();
		z.name = name;
		z.dimension = Util.dimKey(mc.level);
		z.x = (int) Math.round(mc.player.getX());
		z.z = (int) Math.round(mc.player.getZ());
		z.radius = radius;
		Config.INSTANCE.quietZones.add(z);
		saved();
		msg(c, "Quiet zone '" + name + "' added (radius " + radius + ")");
		return 1;
	}

	private static int removeZone(CommandContext<FabricClientCommandSource> c) {
		String name = StringArgumentType.getString(c, "name");
		boolean removed = Config.INSTANCE.quietZones.removeIf(z -> z.name.equalsIgnoreCase(name));
		if (removed) saved();
		msg(c, removed ? "Removed quiet zone '" + name + "'" : "No quiet zone named '" + name + "'");
		return removed ? 1 : 0;
	}

	private static int listZones(CommandContext<FabricClientCommandSource> c) {
		if (Config.INSTANCE.quietZones.isEmpty()) {
			msg(c, "No quiet zones");
			return 1;
		}
		for (Config.QuietZone z : Config.INSTANCE.quietZones) {
			msg(c, z.name + ": " + z.dimension + " (" + z.x + ", " + z.z + ") r=" + z.radius);
		}
		return 1;
	}
}
