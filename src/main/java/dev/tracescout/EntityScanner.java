package dev.tracescout;

import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The entity scan: dropped items, XP orbs, item frames, armor stands, named mobs and stands, leashed mobs,
 * villager halls, livestock pens, pets, parked vehicles, live activity, hidden caves, logout spots and player
 * presence. Fleeting things (drops, orbs, projectiles) keep the time they were first seen and stop counting once
 * that is older than the signal TTL. Everything here is per-dimension.
 */
final class EntityScanner {
	/** A visible player's last spot and how long they have been seen in total. */
	record PlayerSeen(String name, BlockPos pos, long lastSeen, long seenMs) {}

	/** A recent logout: who, where and when. */
	record LogoutSpot(String name, BlockPos pos, long time) {}

	/** A player's presence state: their name and whether they were inside your area on the last check. */
	record PresenceInfo(String name, boolean inside) {}

	/** Structure group and evidence units for a marker mob type, cached per EntityType. */
	private record MobMarker(String group, float units) {}

	private static final MobMarker NO_MARKER = new MobMarker("", 0f);

	private final Tracker t;
	private final Map<Integer, Tracker.Signal> signals = new HashMap<>();
	/** When each dropped item, XP orb or live projectile was first seen; they stop counting after the signal TTL. */
	private final Map<Integer, Long> fleetingSince = new HashMap<>();
	/** Signal TTL for the scan in progress, in milliseconds (read by {@link #put}). */
	private long fleetingTtlMs = 120_000L;
	/** Fingerprint of the signals, markers and villager spots from the last scan (see {@link #computeHash}). */
	private int entityHash = 0;
	private final Map<Object, Integer> categoryCache = new HashMap<>();
	/** Structure a mob type belongs to ({@link #NO_MARKER} for none), worked out once per type. */
	private final Map<Object, MobMarker> mobMarkerCache = new HashMap<>();
	/** Cached isBaby result per livestock entity id, refreshed on heavy ticks or first sight. */
	private final Int2BooleanOpenHashMap babyCache = new Int2BooleanOpenHashMap(), babyCacheNext = new Int2BooleanOpenHashMap();
	/** Last spot and total seen time per visible player; a vanishing one leaves a logout spot. */
	private final Map<Integer, PlayerSeen> playerSeen = new HashMap<>();
	/** Recent logout spots, newest first, capped at 50. */
	private final List<LogoutSpot> logoutSpots = new ArrayList<>();
	/** Per visible player, their name and last known inside/outside of your area. */
	private final Map<Integer, PresenceInfo> presence = new HashMap<>();
	/** Where villagers were on the last entity scan (any villager: they tell a village apart when no bell is in reach). */
	private volatile List<BlockPos> villagerSpots = List.of();
	/** Chest minecarts and similar mobs that mark a natural structure, refreshed by every mob scan (reused, cleared each scan). */
	private final List<Tracker.Marker> entityMarkers = new ArrayList<>();
	/** Entity ids seen in the scan in progress, and the fleeting ones still alive; reused and cleared each scan. */
	private final IntOpenHashSet present = new IntOpenHashSet(), fleetingAlive = new IntOpenHashSet();
	/** Where each marker mob (a pillager, a warden...) was counted, by entity id, and the same for the scan in progress. */
	private final Map<Integer, BlockPos> markerMobAt = new HashMap<>(), markerMobNext = new HashMap<>();
	private Set<String> ignoredDropSet = Set.of();
	private int ignoredDropRev = -1;

	EntityScanner(Tracker t) {
		this.t = t;
	}

	Map<Integer, Tracker.Signal> signals() {
		return signals;
	}

	List<Tracker.Marker> markers() {
		return entityMarkers;
	}

	List<BlockPos> villagerSpots() {
		return villagerSpots;
	}

	/** Recent logout spots, newest first. */
	List<LogoutSpot> logoutSpots() {
		return logoutSpots;
	}

	void setVillagerSpots(List<BlockPos> spots) {
		villagerSpots = spots;
	}

	void setTtl(long ms) {
		fleetingTtlMs = ms;
	}

	/** Clears the per-type structure cache (called when the custom-mob list changes). */
	void clearMobMarkerCache() {
		mobMarkerCache.clear();
	}

	void put(Set<Integer> present, int key, BlockPos pos, String type, double w, long now, boolean fleeting) {
		present.add(key);
		Tracker.Signal old = signals.get(key);
		long time = now;
		if (fleeting) {
			// short-lived things (drops, XP, projectiles) keep the time they were first seen, and stop counting once that
			// is older than the signal TTL even if they are still lying there
			time = fleetingSince.computeIfAbsent(key, k -> now);
			if (now - time > fleetingTtlMs) {
				if (old != null) signals.remove(key);
				return;
			}
		}
		// A mob that has moved only a few blocks keeps the spot it was counted at: what it means is the same,
		// and the areas and zones are not worked out again because a cow took a step.
		if (old != null && old.type().equals(type) && Math.abs(old.pos().getX() - pos.getX()) <= 3
			&& Math.abs(old.pos().getY() - pos.getY()) <= 3 && Math.abs(old.pos().getZ() - pos.getZ()) <= 3) pos = old.pos();
		if (old != null && old.time() == time && old.weight() == w && old.pos().equals(pos) && old.type().equals(type)) return;
		signals.put(key, new Tracker.Signal(pos, type, w, time, fleeting));
	}

	/** True when this fleeting thing (a drop, an orb, a projectile) was not seen on the last scan. */
	boolean firstSight(int key) {
		return !fleetingSince.containsKey(key);
	}

	/** Keeps an expensive-to-check entity signal from the previous scan without re-reading the entity. */
	boolean keep(Set<Integer> present, int key) {
		if (signals.containsKey(key)) {
			present.add(key);
			return true;
		}
		return false;
	}

	/** Forgets the signals not seen in this scan, and the fleeting times not alive in this scan. */
	void forget(Set<Integer> present, Set<Integer> fleetingAlive) {
		signals.keySet().retainAll(present);
		fleetingSince.keySet().retainAll(fleetingAlive); // forget drops that are gone, so the map does not grow
	}

	/** Forgets everything about the last dimension (called from {@link Tracker#reset()}). */
	void reset() {
		signals.clear();
		fleetingSince.clear();
		fleetingTtlMs = 120_000L;
		entityHash = 0;
		categoryCache.clear();
		mobMarkerCache.clear();
		babyCache.clear();
		babyCacheNext.clear();
		playerSeen.clear();
		logoutSpots.clear();
		presence.clear();
		villagerSpots = List.of();
		entityMarkers.clear();
		present.clear();
		fleetingAlive.clear();
		markerMobAt.clear();
		markerMobNext.clear();
	}

	/** The config's ignored drop list, normalised once per settings change. */
	private Set<String> ignoredDrops(Config cfg) {
		if (ignoredDropRev != cfg.revision) {
			ignoredDropRev = cfg.revision;
			ignoredDropSet = Drops.normalizeAll(cfg.ignoredDrops);
		}
		return ignoredDropSet;
	}

	/** Flags describing an entity type, worked out once per type. */
	private int categoryOf(Entity e) {
		Object type = e.getType();
		Integer cached = categoryCache.get(type);
		if (cached != null) return cached;
		String s = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
		String path = s.substring(s.indexOf(':') + 1);
		int f = 0;
		if (path.equals("villager")) f |= Tracker.F_VILLAGER;
		if (path.equals("iron_golem")) f |= Tracker.F_GOLEM;
		if (Tracker.LIVESTOCK.contains(path)) f |= Tracker.F_LIVESTOCK;
		if (Tracker.PET_TYPES.contains(path)) f |= Tracker.F_PET;
		if (path.endsWith("boat") || path.endsWith("raft") || path.endsWith("minecart")) f |= Tracker.F_VEHICLE;
		if (Tracker.LIVE_TYPES.contains(path)) f |= Tracker.F_LIVE;
		if (path.equals("painting")) f |= Tracker.F_PAINTING;
		if (path.equals("zombie_villager")) f |= Tracker.F_ZOMBIE_VILLAGER;
		if (Tracker.LEASHABLE.contains(path)) f |= Tracker.F_LEASHABLE;
		categoryCache.put(type, f);
		return f;
	}

	/** The natural structure this mob type is evidence for in the current dimension, or null. Cached per type. */
	private MobMarker mobMarkerOf(Entity e) {
		Object type = e.getType();
		MobMarker m = mobMarkerCache.get(type);
		if (m == null) {
			String path = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
			String group = Structures.mobGroup(path);
			m = group != null && Structures.allowedIn(group, t.dimension()) ? new MobMarker(group, Structures.mobUnits(path)) : NO_MARKER;
			mobMarkerCache.put(type, m);
		}
		return m == NO_MARKER ? null : m;
	}

	/** Villagers seen within Structures.VILLAGER_REACH blocks (horizontally) of this spot. */
	int villagersNear(double x, double z) {
		double r2 = Structures.VILLAGER_REACH * Structures.VILLAGER_REACH;
		int n = 0;
		for (BlockPos b : villagerSpots) {
			double dx = b.getX() + 0.5 - x, dz = b.getZ() + 0.5 - z;
			if (dx * dx + dz * dz <= r2) n++;
		}
		return n;
	}

	/**
	 * Scans the entities in range and refreshes every entity-backed signal. Returns true when the fingerprint of
	 * what an area rebuild would see ({@link #computeHash}) changed, so the caller knows to mark the areas stale.
	 */
	boolean scan(ClientLevel level, LocalPlayer player, Config cfg) {
		long now = System.currentTimeMillis();
		t.scanCount++;
		setTtl(Math.max(5, cfg.signalTtlSeconds) * 1000L);
		boolean heavy = t.scanCount % 4 == 0; // reflection-based checks run at a quarter of the rate; results are kept in between
		double r = cfg.radiusChunks * 16.0;
		double r2 = r * r;
		present.clear();
		fleetingAlive.clear();
		boolean drops = cfg.detectDrops;
		boolean trailOn = cfg.trailEnabled && drops;
		double itemW = drops ? cfg.weights.getOrDefault("tracescout:dropped_item", 0.0) : 0.0;
		double xpW = drops ? cfg.weights.getOrDefault("tracescout:xp_orb", 0.0) : 0.0;
		double frameW = t.wOf(cfg, "minecraft:item_frame", cfg.detectBlocks);
		double standW = t.wOf(cfg, "minecraft:armor_stand", cfg.detectBlocks);
		double paintW = t.wOf(cfg, "minecraft:painting", cfg.detectDecor);
		double mapW = t.wOf(cfg, "tracescout:framed_map", cfg.detectDecor);
		double namedStandW = t.wOf(cfg, "tracescout:named_stand", cfg.detectNamed);
		double namedW = t.wOf(cfg, "tracescout:named_mob", cfg.detectNamed);
		double golemW = t.wOf(cfg, "tracescout:iron_golem", cfg.detectVillagers);
		double hallW = t.wOf(cfg, "tracescout:villager_hall", cfg.detectVillagers);
		double penW = t.wOf(cfg, "tracescout:livestock_pen", cfg.detectPens);
		double petW = t.wOf(cfg, "tracescout:pet", cfg.detectPets);
		double leashW = t.wOf(cfg, "tracescout:leashed_mob", cfg.detectPets);
		double vehW = t.wOf(cfg, "tracescout:parked_vehicle", cfg.detectVehicles);
		double liveW = t.wOf(cfg, "tracescout:live_activity", cfg.detectLive);
		double logoutW = t.wOf(cfg, "tracescout:logout_spot", cfg.logLogoutSpots);
		double ghostW = t.wOf(cfg, "tracescout:hidden_cave", cfg.detectGhostCaves);
		boolean customOn = cfg.detectCustomMobs && !t.customEntityW.isEmpty();
		boolean mobMarkers = cfg.suppressStructures;
		boolean mapsOn = cfg.detectMapBanners && heavy && MapReader.working();
		List<Entity> mapFrames = mapsOn ? new ArrayList<>() : null;
		List<BlockPos> villagers = new ArrayList<>();
		List<BlockPos> seenVillagers = new ArrayList<>();
		List<BlockPos> animals = new ArrayList<>();
		Set<BlockPos> babyAnimals = new HashSet<>();
		entityMarkers.clear();
		markerMobNext.clear();
		babyCacheNext.clear();

		for (Entity e : level.entitiesForRendering()) {
			if (e == player || e instanceof Player) continue;
			double d2 = e.distanceToSqr(player);
			if (d2 > r2) continue;
			int id = e.getId();

			if (e instanceof ItemEntity) {
				if (itemW <= 0 || d2 < 36) continue;
				// eggs, scutes, villagers' food, loot of mobs burning at dawn: on the ground with no player involved
				if (Drops.ignored(Labels.heldItemId(e), ignoredDrops(cfg))) continue;
				BlockPos bp = e.blockPosition();
				fleetingAlive.add(id);
				boolean fresh = firstSight(id);
				put(present, id, bp, "tracescout:dropped_item", itemW, now, true);
				if (fresh && trailOn) t.addTrailPoint(bp, now, cfg);
			} else if (e instanceof ExperienceOrb) {
				if (xpW <= 0 || d2 < 36) continue;
				BlockPos bp = e.blockPosition();
				fleetingAlive.add(id);
				boolean fresh = firstSight(id);
				put(present, id, bp, "tracescout:xp_orb", xpW, now, true);
				if (fresh && trailOn) t.addTrailPoint(bp, now, cfg);
			} else if (e instanceof ItemFrame) {
				BlockPos bp = e.blockPosition();
				if (frameW > 0) put(present, id, bp, "minecraft:item_frame", frameW, now, false);
				if (mapsOn || mapW > 0) {
					int mk = 0x10000000 + id;
					if (!heavy) {
						if (mapW > 0) keep(present, mk);
					} else {
						boolean filledMap = Labels.heldItemId(e).endsWith(":filled_map");
						if (mapsOn && filledMap) mapFrames.add(e);
						if (mapW > 0 && filledMap) put(present, mk, bp, "tracescout:framed_map", mapW, now, false);
					}
				}
			} else if (e instanceof ArmorStand) {
				BlockPos bp = e.blockPosition();
				if (standW > 0) put(present, id, bp, "minecraft:armor_stand", standW, now, false);
				if (namedStandW > 0 && e.hasCustomName()) {
					put(present, 0x30000000 + id, bp, "tracescout:named_stand", namedStandW, now, false);
				}
			} else {
				int cat = categoryOf(e);
				BlockPos bp = e.blockPosition();
				if (mobMarkers && entityMarkers.size() < 64) {
					MobMarker mm = mobMarkerOf(e);
					if (mm != null) {
						// loot minecarts only mean "mineshaft" underground; one on the surface was put there by a player
						if (!mm.group().equals("mineshaft") || bp.getY() < 80) {
							// like mob signals, a marker mob keeps its counted spot until it has moved more than 3 blocks
							BlockPos was = markerMobAt.get(id);
							BlockPos at = was != null && Math.abs(was.getX() - bp.getX()) <= 3 && Math.abs(was.getY() - bp.getY()) <= 3
								&& Math.abs(was.getZ() - bp.getZ()) <= 3 ? was : bp;
							markerMobNext.put(id, at);
							entityMarkers.add(new Tracker.Marker(at, mm.group(), mm.units()));
						}
					}
				}
				if (namedW > 0 && e.hasCustomName()) {
					put(present, 0x20000000 + id, bp, "tracescout:named_mob", namedW, now, false);
				}
				if (leashW > 0 && (cat & Tracker.F_LEASHABLE) != 0) {
					int lk = 0x50000000 + id;
					if (!heavy) keep(present, lk);
					else if (Labels.flag(e, "isLeashed") && !Tracker.heldByTrader(e)) put(present, lk, bp, "tracescout:leashed_mob", leashW, now, false);
				}
				if ((cat & ~Tracker.F_LEASHABLE) == 0 && !customOn) continue;
				if ((cat & Tracker.F_PAINTING) != 0 && paintW > 0) {
					put(present, 0x70000000 + id, bp, "minecraft:painting", paintW, now, false);
				}
				if ((cat & Tracker.F_GOLEM) != 0 && golemW > 0) {
					put(present, id, bp, "tracescout:iron_golem", golemW, now, false);
				}
				if ((cat & Tracker.F_VILLAGER) != 0) {
					seenVillagers.add(bp);
					if (hallW > 0) villagers.add(bp);
				}
				if ((cat & Tracker.F_ZOMBIE_VILLAGER) != 0) seenVillagers.add(bp); // an abandoned village's residents
				if ((cat & Tracker.F_LIVESTOCK) != 0 && penW > 0) {
					animals.add(bp);
					Boolean cachedBaby = heavy || !babyCache.containsKey(id) ? null : babyCache.get(id);
					boolean baby = cachedBaby != null ? cachedBaby : Labels.flag(e, "isBaby");
					babyCacheNext.put(id, baby);
					if (baby) babyAnimals.add(bp);
				}
				if ((cat & Tracker.F_PET) != 0 && petW > 0) {
					int pk = 0x08000000 + id;
					if (!heavy) {
						keep(present, pk); // kept from the last full check
					} else if (Labels.flag(e, "isTame", "isTamed") && !Tracker.nearAnyPlayer(level, e, 8)) {
						// pets right next to a player are just following their owner, so only parked ones count
						put(present, pk, bp, "tracescout:pet", petW, now, false);
					}
				}
				if ((cat & Tracker.F_VEHICLE) != 0 && vehW > 0 && !e.isVehicle() && e.getDeltaMovement().lengthSqr() < 0.002) {
					put(present, id, bp, "tracescout:parked_vehicle", vehW, now, false);
				}
				if ((cat & Tracker.F_LIVE) != 0 && liveW > 0) {
					Object owner = Labels.ownerOf(e);
					if (owner instanceof Player op && op != player && !cfg.friends.contains(op.getName().getString().toLowerCase(Locale.ROOT))) {
						int lk = 0x60000000 + id;
						fleetingAlive.add(lk);
						put(present, lk, bp, "tracescout:live_activity", liveW, now, true);
					}
				}
				if (customOn) {
					Tracker.CustomEntityWeight cw = t.customEntityW.get(e.getType());
					if (cw != null) {
						put(present, 0x68000000 + id, bp, cw.id(), cw.weight(), now, false);
					}
				}
			}
		}

		if (cfg.logLogoutSpots) trackPlayerLogouts(level, player, present, logoutW, r2, now, cfg);
		else {
			playerSeen.clear();
			logoutSpots.clear();
		}

		if (mapsOn) {
			try {
				t.mapBanners.scan(level, player, mapFrames, cfg);
			} catch (RuntimeException ex) {
				Perf.error("map banners", ex);
			}
		}
		setVillagerSpots(seenVillagers);
		if (hallW > 0) groupSignals(present, villagers, 6.0, Math.max(2, cfg.hallMinVillagers), "tracescout:villager_hall", hallW, now, 1);
		// Natural herds of 4 (cows, sheep, mooshrooms) overlap in fresh plains and mushroom fields and look like a pen.
		// Animals do not breed by themselves, and only about 1 in 20 spawns as a baby, so 2 or more babies mean someone
		// is breeding them: full points. Without, a group counts half, unless it is twice the size a herd reaches.
		if (penW > 0) groupSignals(present, animals, 8.0, Math.max(3, cfg.penMinAnimals), "tracescout:livestock_pen", penW, now, 2,
			babyAnimals, penW * 0.5);

		if (ghostW > 0) scanGhostCaves(level, player, present, ghostW, r2, now);

		forget(present, fleetingAlive);
		t.pruneTrail(now, cfg);

		// Change check for the area rebuild. Positions are rounded to 4 block cells, so mobs wandering inside a pen or a
		// falling item do not force the areas to be recomputed every second.
		markerMobAt.clear();
		markerMobAt.putAll(markerMobNext);
		markerMobNext.clear();
		babyCache.clear();
		babyCache.putAll(babyCacheNext);
		babyCacheNext.clear();
		int h = computeHash(entityMarkers);
		if (h != entityHash) {
			entityHash = h;
			return true;
		}
		return false;
	}

	/**
	 * Fingerprint of what an area rebuild would see: the entity signals, the structure markers and the villager
	 * spots, with positions rounded to 4 block cells, so a mob wandering inside a pen or a falling item does not
	 * force the areas to be recomputed every second.
	 */
	int computeHash(List<Tracker.Marker> newMarkers) {
		int h = signals.size();
		h = h * 31 + newMarkers.size();
		for (Tracker.Marker m : newMarkers) h += Long.hashCode(Tracker.coarse(m.pos())) * 7 + m.group().hashCode();
		h = h * 31 + villagerSpots.size();
		for (BlockPos vp : villagerSpots) h += Long.hashCode(Tracker.coarse(vp)) * 13;
		for (Map.Entry<Integer, Tracker.Signal> en : signals.entrySet()) {
			h += en.getKey() * 31 + Long.hashCode(Tracker.coarse(en.getValue().pos())) + en.getValue().type().hashCode();
		}
		return h;
	}

	/**
	 * Where another player was last seen before vanishing: a logout spot is a base. Visible players are
	 * updated on every entity scan; one who was seen for at least 3 s in total and then vanishes leaves a
	 * non-fleeting signal at their last spot, an AreaMemory event, and an entry in the recent list (capped at 50).
	 */
	private void trackPlayerLogouts(ClientLevel level, LocalPlayer self, Set<Integer> present, double w, double r2, long now, Config cfg) {
		Set<String> online = new HashSet<>();
		for (String n : Labels.onlineNamesExact(Minecraft.getInstance())) online.add(n.toLowerCase(Locale.ROOT));
		if (w > 0) {
			for (LogoutSpot s : logoutSpots) {
				double dx = s.pos().getX() - self.getX(), dz = s.pos().getZ() - self.getZ();
				if (dx * dx + dz * dz > r2) continue; // stale cross-map logout spots do not bloat entity signals
				long h = BlockPos.asLong(s.pos().getX() >> 3, s.pos().getY() >> 3, s.pos().getZ() >> 3) * 31L + 55;
				put(present, 0x58000000 | (int) ((h ^ (h >>> 29)) & 0x07ffffffL), s.pos(), "tracescout:logout_spot", w, s.time(), false);
			}
		}
		Map<Integer, PlayerSeen> seenNow = new HashMap<>();
		for (Player p : level.players()) {
			if (p == self || p.distanceToSqr(self) > r2) continue;
			String name = p.getName().getString();
			if (cfg.friends.contains(name.toLowerCase(Locale.ROOT))) continue; // friends do not count as threats
			PlayerSeen old = playerSeen.get(p.getId());
			long seenMs = old == null ? 0 : old.seenMs() + Math.max(0L, now - old.lastSeen());
			seenNow.put(p.getId(), new PlayerSeen(name, p.blockPosition(), now, seenMs));
		}
		for (Iterator<Map.Entry<Integer, PlayerSeen>> it = playerSeen.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<Integer, PlayerSeen> e = it.next();
			if (seenNow.containsKey(e.getKey())) continue;
			PlayerSeen s = e.getValue();
			boolean stillOnline = !online.isEmpty() && online.contains(s.name().toLowerCase(Locale.ROOT));
			int decision = Tracker.logoutDecision(s.seenMs(), s.lastSeen(), now, false, stillOnline);
			if (decision == 0) continue; // keep briefly while waiting for PlayerInfoRemove to follow RemoveEntities
			if (decision == 1) {
				AreaMemory.INSTANCE.addEvent(t.dimension(), s.pos().getX(), s.pos().getY(), s.pos().getZ(), s.name() + " logged out");
				logoutSpots.add(0, new LogoutSpot(s.name(), s.pos(), s.lastSeen()));
				while (logoutSpots.size() > 50) logoutSpots.remove(logoutSpots.size() - 1);
			}
			it.remove();
		}
		playerSeen.putAll(seenNow);
		playerSeen.entrySet().removeIf(en -> now - en.getValue().lastSeen() > Tracker.PLAYER_SEEN_TTL_MS);
	}

	/**
	 * Tells when another player enters or leaves the area around you. Each visible player is checked
	 * against a fixed radius around you: crossing in says where they came from (a 16-point compass direction, from
	 * you to where they were), crossing out just says they left. Players you have not seen before are only recorded,
	 * so you are not told about someone who was already standing there.
	 */
	void trackPresence(ClientLevel level, LocalPlayer self, Config cfg) {
		if (!cfg.presence) {
			presence.clear();
			return;
		}
		double r = Math.max(8.0, cfg.presenceRadius);
		double r2 = r * r;
		Map<Integer, PresenceInfo> now = new HashMap<>();
		for (Player p : level.players()) {
			if (p == self) continue;
			String name = p.getName().getString();
			if (cfg.friends.contains(name.toLowerCase(Locale.ROOT))) continue;
			double d2 = p.distanceToSqr(self);
			boolean inside = d2 <= r2;
			PresenceInfo old = presence.get(p.getId());
			now.put(p.getId(), new PresenceInfo(name, inside));
			if (old == null) continue; // first sight: no crossing to report
			if (!old.inside() && inside) {
				double dx = p.getX() - self.getX(), dz = p.getZ() - self.getZ();
				double bearing = Math.toDegrees(Math.atan2(dx, -dz)); // 0 = north, clockwise
				Message.say(name + " entered your area from the " + Tracker.compass(bearing));
			} else if (old.inside() && !inside) {
				Message.say(name + " left your area");
			}
		}
		for (Map.Entry<Integer, PresenceInfo> e : presence.entrySet()) {
			if (!now.containsKey(e.getKey()) && e.getValue().inside()
				&& !cfg.friends.contains(e.getValue().name().toLowerCase(Locale.ROOT))) {
				Message.say(e.getValue().name() + " left your area");
			}
		}
		presence.keySet().retainAll(now.keySet());
		presence.putAll(now);
	}

	/**
	 * A mob rendered inside solid rock means the server sent hidden cave geometry. Checks at most 64
	 * nearby mob entities per pass (a block read each; items, orbs, frames and stands never count), and emits one
	 * non-fleeting signal per 8x8x8 cell, so a cave stays marked while a mob is rendered in it and is forgotten
	 * once the mob moves on.
	 */
	private void scanGhostCaves(ClientLevel level, LocalPlayer player, Set<Integer> present, double w, double r2, long now) {
		Set<Long> cells = new HashSet<>();
		int checked = 0;
		for (Entity e : level.entitiesForRendering()) {
			if (e == player) continue;
			if (!(e instanceof LivingEntity) || e instanceof Player || e instanceof ArmorStand) continue;
			if (e.distanceToSqr(player) > r2) continue;
			if (checked >= 64) break;
			checked++;
			BlockPos bp = e.blockPosition();
			BlockState st = level.getBlockState(bp);
			if (!st.isSolid()) continue;
			if (!Tracker.isGhostRock(BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath())) continue;
			long cell = BlockPos.asLong(bp.getX() >> 3, bp.getY() >> 3, bp.getZ() >> 3);
			if (!cells.add(cell)) continue;
			int key = 0x78000000 | (int) ((cell ^ (cell >>> 29)) & 0x07ffffffL);
			put(present, key, bp, "tracescout:hidden_cave", w, now, false);
		}
	}

	/** Turns tight groups of mobs (a pen, a trading hall) into one signal at the middle of the group. */
	private void groupSignals(Set<Integer> present, List<BlockPos> pts, double radius, int min, String type, double w, long now, int salt) {
		groupSignals(present, pts, radius, min, type, w, now, salt, null, w);
	}

	/**
	 * Groups of at least {@code min} points within {@code radius}. With {@code babies}, a group with fewer than 2 of them
	 * and fewer than 2 x min members gets {@code plainW} instead of {@code w}.
	 */
	private void groupSignals(Set<Integer> present, List<BlockPos> pts, double radius, int min, String type, double w, long now, int salt,
							  Set<BlockPos> babies, double plainW) {
		if (pts.size() < min) return;
		List<BlockPos> list = pts.size() > 400 ? pts.subList(0, 400) : pts;
		boolean[] used = new boolean[list.size()];
		double r2 = radius * radius;
		for (int i = 0; i < list.size(); i++) {
			if (used[i]) continue;
			BlockPos a = list.get(i);
			List<Integer> members = new ArrayList<>();
			for (int j = 0; j < list.size(); j++) {
				if (used[j]) continue;
				BlockPos b = list.get(j);
				double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
				if (dx * dx + dz * dz <= r2 && Math.abs(a.getY() - b.getY()) <= 6) members.add(j);
			}
			if (members.size() < min) continue;
			double sx = 0, sy = 0, sz = 0;
			for (int j : members) {
				used[j] = true;
				sx += list.get(j).getX();
				sy += list.get(j).getY();
				sz += list.get(j).getZ();
			}
			BlockPos c = BlockPos.containing(sx / members.size(), sy / members.size(), sz / members.size());
			double gw = w;
			if (babies != null && members.size() < 2 * min) {
				int nb = 0;
				for (int j : members) if (babies.contains(list.get(j))) nb++;
				if (nb < 2) gw = plainW;
			}
			long h = BlockPos.asLong(c.getX() >> 3, c.getY() >> 3, c.getZ() >> 3) * 31L + salt;
			int key = 0x40000000 | (int) ((h ^ (h >>> 29)) & 0x0fffffffL);
			put(present, key, c, type, gw, now, false);
		}
	}
}
