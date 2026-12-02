package dev.tracescout;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Log of other players that were loaded on your client: name, where they were last seen, when, and what they wear. */
public final class Sightings {
	public static final Sightings INSTANCE = new Sightings();

	public record Sighting(String name, BlockPos pos, String dim, long time, String extra) {}

	private final Map<UUID, Sighting> seen = new HashMap<>();
	private final Set<UUID> everSeen = new HashSet<>();
	/** Last few sightings per player, oldest first: the path the chunk map draws as faint arrows. */
	private final Map<UUID, List<Sighting>> history = new HashMap<>();
	private final Map<UUID, Long> historyAt = new HashMap<>();
	/** How many trail points one player keeps (the chunk map draws arrows between consecutive ones). */
	static final int TRAIL_MAX = 16;

	private Sightings() {}

	public void reset() {
		seen.clear();
		everSeen.clear();
		history.clear();
		historyAt.clear();
	}

	public void tick(ClientLevel level, LocalPlayer self, String dim) {
		Config cfg = Config.INSTANCE;
		long now = System.currentTimeMillis();
		for (Player p : level.players()) {
			if (p == self) continue;
			String name = p.getName().getString();
			String lower = name.toLowerCase(Locale.ROOT);
			if (cfg.friends.contains(lower)) continue;
			UUID id = p.getUUID();
			Sighting before = seen.get(id);
			if (everSeen.add(id)) Perf.sessionPlayers++;
			if (before == null || now - before.time() > 120_000L) {
				if (cfg.watchAlerts && cfg.watchList.contains(lower)) {
					Ping.notifyArea("Watched player " + name + " spotted " + Util.distance(self, p.blockPosition()) + "m away");
				}
			}
			seen.put(id, new Sighting(name, p.blockPosition(), dim, now, cfg.showGear ? extra(p) : ""));
			List<Sighting> h = history.get(id);
			Sighting prev = h == null || h.isEmpty() ? null : h.get(h.size() - 1);
			BlockPos np = p.blockPosition();
			if (historyStep(prev, historyAt.getOrDefault(id, 0L), now, np)) {
				if (h == null) h = history.computeIfAbsent(id, k -> new ArrayList<>());
				Sighting entry = new Sighting(name, np, dim, now, "");
				if (prev != null && prev.pos().equals(np) && prev.dim().equals(dim)) {
					h.set(h.size() - 1, entry); // standing still: refresh timestamp without erasing their movement trail
				} else {
					h.add(entry);
					while (h.size() > TRAIL_MAX) h.remove(0);
				}
				historyAt.put(id, now);
			}
		}
		long ttl = cfg.sightingTtlSeconds * 1000L;
		seen.values().removeIf(s -> now - s.time() > ttl || cfg.friends.contains(s.name().toLowerCase(Locale.ROOT)));
		history.keySet().retainAll(seen.keySet());
		historyAt.keySet().retainAll(seen.keySet());
	}

	/** "netherite, elytra, mace" or "riding boat". Empty if nothing can be read. */
	static String extra(Player p) {
		try {
			String[] tiers = {"leather", "chainmail", "golden", "iron", "diamond", "netherite"};
			int best = -1;
			boolean elytra = false, any = false;
			for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
				String path = itemPath(p.getItemBySlot(slot));
				if (path.equals("air")) continue;
				if (path.equals("elytra")) {
					elytra = true;
					continue;
				}
				any = true;
				for (int i = 0; i < tiers.length; i++) {
					if (path.startsWith(tiers[i] + "_")) best = Math.max(best, i);
				}
			}
			StringBuilder sb = new StringBuilder();
			sb.append(best >= 0 ? tiers[best].replace("golden", "gold") : (any ? "other armor" : "no armor"));
			if (elytra) sb.append(", elytra");
			String hand = itemPath(p.getMainHandItem());
			if (!hand.equals("air")) sb.append(", ").append(hand.replace('_', ' '));
			if (p.getVehicle() != null) {
				String v = BuiltInRegistries.ENTITY_TYPE.getKey(p.getVehicle().getType()).toString();
				sb.append(", riding ").append(v.substring(v.indexOf(':') + 1).replace('_', ' '));
			}
			return sb.toString();
		} catch (RuntimeException e) {
			return "";
		}
	}

	private static String itemPath(ItemStack stack) {
		String s = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
		return s.substring(s.indexOf(':') + 1);
	}

	/** Every remembered sighting in this dimension (within the sighting time limit), newest first. */
	public List<Sighting> all(String dim) {
		Config cfg = Config.INSTANCE;
		long now = System.currentTimeMillis();
		long ttl = cfg.sightingTtlSeconds * 1000L;
		List<Sighting> out = new ArrayList<>();
		for (Sighting s : seen.values()) {
			if (!s.dim().equals(dim) || now - s.time() > ttl) continue;
			if (cfg.friends.contains(s.name().toLowerCase(Locale.ROOT))) continue;
			out.add(s);
		}
		out.sort(Comparator.comparingLong(Sighting::time).reversed());
		return out;
	}

	/** One trail per player in this dimension (within the sighting TTL): their recent sightings, oldest first. */
	public List<List<Sighting>> trails(String dim) {
		Config cfg = Config.INSTANCE;
		return filterTrails(history, dim, System.currentTimeMillis(), cfg.sightingTtlSeconds * 1000L, cfg.friends);
	}

	/** True when a sighting belongs in a player's trail: the first one, a second or more after the last, or a move of two blocks or more. */
	static boolean historyStep(Sighting prev, long lastAt, long now, BlockPos pos) {
		return prev == null || now - lastAt >= 1000L || prev.pos().distSqr(pos) >= 4;
	}

	/** The per-player trails to draw: one list per player, oldest first, only entries in this dimension within the TTL. */
	static List<List<Sighting>> filterTrails(Map<UUID, List<Sighting>> history, String dim, long now, long ttl, List<String> friends) {
		List<List<Sighting>> out = new ArrayList<>();
		for (List<Sighting> h : history.values()) {
			if (h == null || h.isEmpty()) continue;
			Sighting last = h.get(h.size() - 1);
			if (!last.dim().equals(dim) || friends.contains(last.name().toLowerCase(Locale.ROOT))) continue;
			List<Sighting> f = new ArrayList<>();
			for (Sighting s : h) if (s.dim().equals(dim) && now - s.time() <= ttl) f.add(s);
			if (f.size() >= 2) out.add(f);
		}
		return out;
	}

	/** Recent sightings in this dimension, newest first. Players standing right next to you are skipped (you can see them). */
	public List<Sighting> recent(LocalPlayer self, String dim) {
		Config cfg = Config.INSTANCE;
		long now = System.currentTimeMillis();
		long ttl = cfg.sightingTtlSeconds * 1000L;
		double minD2 = (double) cfg.sightingMinDistance * cfg.sightingMinDistance;
		List<Sighting> out = new ArrayList<>();
		for (Sighting s : seen.values()) {
			if (!s.dim().equals(dim) || now - s.time() > ttl) continue;
			if (cfg.friends.contains(s.name().toLowerCase(Locale.ROOT))) continue;
			double dx = s.pos().getX() + 0.5 - self.getX(), dz = s.pos().getZ() + 0.5 - self.getZ();
			double dy = cfg.sighting3dDistance ? s.pos().getY() + 0.5 - self.getY() : 0.0;
			boolean justNow = now - s.time() < 3000;
			if (justNow && dx * dx + dy * dy + dz * dz < minD2) continue;
			out.add(s);
		}
		out.sort(Comparator.comparingLong(Sighting::time).reversed());
		return out;
	}
}
