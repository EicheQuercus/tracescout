package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns chunk, entity, and activity signals into scored areas ({@link Tracker.Cluster}), builds structure zones,
 * filters natural structures, checks pings, and tracks Nether/Overworld dimension links.
 */
final class ClusterEngine {
	/** Most points grouped into areas per rebuild. */
	private static final int GROUP_LIMIT = 6000;

	/** Decoration that servers put around the world spawn; ignored there when "ignore near spawn" is on. */
	private static final Set<String> SPAWN_DECOR = Set.of(
		"minecraft:sign", "minecraft:banner", "minecraft:player_head", "minecraft:item_frame", "minecraft:armor_stand",
		"minecraft:painting", "tracescout:sign_keyword", "tracescout:sign_player", "tracescout:framed_map",
		"tracescout:named_stand", "tracescout:named_mob", "tracescout:villager_hall", "tracescout:iron_golem",
		"tracescout:livestock_pen", "tracescout:built_blocks", "tracescout:lit_cave");

	private static final Set<String> STORAGE = Set.of("minecraft:shulker_box", "minecraft:ender_chest", "minecraft:double_chest",
		"minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel");
	/** What people live and work with; a stash has little of it. */
	private static final Set<String> LIVING = Set.of("minecraft:crafting_table", "minecraft:furnace", "minecraft:blast_furnace",
		"minecraft:smoker", "minecraft:bed", "minecraft:farmland", "minecraft:enchanting_table", "minecraft:anvil",
		"minecraft:brewing_stand", "minecraft:smithing_table", "tracescout:villager_hall", "tracescout:livestock_pen", "minecraft:beacon");

	private final Tracker t;
	/** Muted spots that can matter for this rebuild (this dimension, near the loaded area); worked out once per rebuild. */
	private List<Mutes.Spot> nearMutes = List.of();

	ClusterEngine(Tracker t) {
		this.t = t;
	}

	/** Central dimension gate: every structure-evidence source must pass through this check. */
	static boolean allowStructure(String group, String dim) {
		return group != null && Structures.allowedIn(group, dim);
	}

	/** A piece's structure group (ruined portals in the Nether are the Nether kind). */
	static String pieceGroup(String rawGroup, String dim) {
		return "ruined portal".equals(rawGroup) && dim != null && dim.endsWith("the_nether") ? "nether ruined portal" : rawGroup;
	}

	private String pieceGroup(TemplateIndex.Match m) {
		return pieceGroup(m.template.group, t.dim);
	}

	/** A block signal as the structure pieces found see it: null if it is a piece's own, re-typed if added to one. */
	private static Tracker.Signal templateAdjusted(Tracker.Signal s, TemplateDiff d) {
		if (d == null) return s;
		int v = d.verdict(s.pos().getX(), s.pos().getY(), s.pos().getZ(), s.type());
		if (v == TemplateDiff.DROP) return null;
		if (v == TemplateDiff.ADDED) return new Tracker.Signal(s.pos(), TemplateDiff.ADDITION, s.weight(), s.time(), s.fleeting());
		return s;
	}

	/**
	 * Decides which natural structure (if any) a cluster belongs to, honouring dimension rules for zones,
	 * nearby markers, and villager-based village makeup.
	 */
	static String resolveStructure(String dim, StructureZones zs, Tracker.Cluster c, Map<String, double[]> near, double need, double explainCap) {
		// the structure the area was joined into, unless one found near it explains its signals better
		String nearBest = Structures.bestFor(near, need, c.typeW, explainCap);
		if (!allowStructure(nearBest, dim)) nearBest = null;
		String bestStruct;
		if (c.zone >= 0 && zs != null && c.zone < zs.all().size()) {
			bestStruct = zs.all().get(c.zone).group;
			if (!allowStructure(bestStruct, dim)) bestStruct = null;
			if (nearBest != null && (bestStruct == null
				|| Structures.explained(nearBest, c.typeW, explainCap) > Structures.explained(bestStruct, c.typeW, explainCap) + 1e-9)) {
				bestStruct = nearBest;
			}
		} else {
			bestStruct = nearBest;
		}
		// no bell close enough, but the area is plainly part of a village (see Structures.villageByMakeup)
		if (!"village".equals(bestStruct) && allowStructure("village", dim)
			&& Structures.villageByMakeup(near, need, c.typeW, explainCap, c.villagersNear) && (bestStruct == null
			|| Structures.explained("village", c.typeW, explainCap) > Structures.explained(bestStruct, c.typeW, explainCap) + 1e-9)) {
			bestStruct = "village";
		}
		return bestStruct;
	}

	/** Seed starts around the loaded chunks, and the check that the seed matches this world (see SeedMode). */
	private List<StructureZones.SeedStart> seedStarts(Config cfg) {
		SeedMode sm = SeedMode.INSTANCE;
		Minecraft mc = Minecraft.getInstance();
		sm.refresh(mc);
		if (!sm.active() || t.state.chunks.isEmpty()) return List.of();
		int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
		for (long k : t.state.chunks.keySet()) {
			int x = Util.keyX(k), z = Util.keyZ(k);
			x0 = Math.min(x0, x);
			z0 = Math.min(z0, z);
			x1 = Math.max(x1, x);
			z1 = Math.max(z1, z);
		}
		List<StructureZones.SeedStart> st = sm.starts(mc, t.dim, x0, z0, x1, z1, t.state.chunks.keySet());
		// blocks only one structure has: does the seed have that structure near them?
		Set<Long> seen = new HashSet<>();
		for (Tracker.ChunkData cd : t.state.chunks.values()) {
			for (Tracker.Marker m : cd.markers) {
				String g = m.group();
				boolean telltale = (g.equals("trial chamber") || g.equals("ancient city")) && m.units() >= Structures.STRONG
					|| g.equals("village") && m.units() >= 3f; // a bell
				if (!telltale) continue;
				int cx = m.pos().getX() >> 4, cz = m.pos().getZ() >> 4;
				if (!seen.add(StructureZones.key(cx, cz) * 31 + g.hashCode())) continue;
				// the frame of a real ancient city stands in the deep dark: if the biome there reads otherwise, the server
				// changes biomes and they are not used (see SeedMode.checkAncientCityBiome); the starts are then worked out
				// again without them on the next rebuild, so nothing is counted from this round
				if (g.equals("ancient city") && !sm.biomesHidden()) {
					sm.checkAncientCityBiome(mc, m.pos().getX(), m.pos().getY(), m.pos().getZ());
					if (sm.biomesHidden()) {
						t.state.forceRebuild = true;
						return List.of();
					}
				}
				boolean near = false;
				int r = SeedStructures.reachChunks(g);
				for (StructureZones.SeedStart s : st) {
					if (s.group().equals(g) && Math.abs(s.cx() - cx) <= r && Math.abs(s.cz() - cz) <= r) {
						near = true;
						break;
					}
				}
				sm.evidence(g, cx, cz, near);
			}
		}
		t.state.seedAll = st;
		// only a seed whose structures have been seen where it puts them changes anything (see SeedMode.trusted)
		return sm.trusted() ? st : List.of();
	}

	/**
	 * With a seed, the structures near an area are what the seed allows there: a type the seed places but has no start
	 * of within reach is dropped (cut sandstone in a desert village is not ruins), and a checked start within reach
	 * counts as strong evidence. A lone desert well keeps its suspicious sand (wells are not placed by the seed).
	 */
	private void applySeed(Map<String, double[]> near, double x, double z) {
		if (t.state.seedNow.isEmpty()) return;
		int cx = (int) Math.floor(x) >> 4, cz = (int) Math.floor(z) >> 4;
		Map<String, Integer> verdict = new HashMap<>();
		for (StructureZones.SeedStart s : t.state.seedNow) {
			int r = SeedStructures.reachChunks(s.group());
			int dx = Math.abs(s.cx() - cx), dz = Math.abs(s.cz() - cz);
			if (dx > r || dz > r) continue;
			// anywhere in reach the structure may be there; only near its middle does the start alone say it is
			int v = s.valid() && dx <= Math.max(1, r / 2) && dz <= Math.max(1, r / 2) ? 1 : 0;
			verdict.merge(s.group(), v, Math::max);
		}
		near.keySet().removeIf(g -> SeedStructures.PLACEABLE.contains(g) && !verdict.containsKey(g)
			&& !(g.equals("ruins") && near.get(g)[1] >= Structures.STRONG));
		for (Map.Entry<String, Integer> e : verdict.entrySet()) {
			if (e.getValue() < 1 || !allowStructure(e.getKey(), t.dim)) continue;
			double[] a = near.computeIfAbsent(e.getKey(), k -> new double[2]);
			a[0] += StructureZones.SEED_UNITS;
			a[1] += StructureZones.SEED_UNITS;
		}
	}

	/**
	 * The points to group when there are more than GROUP_LIMIT signals: each chunk's signals come already combined in
	 * 4-block cubes (worked out once per chunk change), the rest (mobs, activity, lit caves, changed pieces) are added
	 * one by one, and Grouper carries on combining exactly as it would have from scratch. The chunk part is
	 * cached between rebuilds: when the chunks' kept signals and content stamps are unchanged, the combined chunk
	 * points are reused and only the extra signals are appended.
	 */
	private Grouper.Prepared condensedPoints(List<Tracker.Signal> all, int fromChunks, long chunkPartFp, Config cfg) {
		int cCount = buildChunkPart(chunkPartFp);
		int count = cCount + all.size() - fromChunks;
		double[] x = new double[count], y = new double[count], z = new double[count], w = new double[count], cw = new double[count];
		int[] mult = new int[count], type = new int[count];
		int o = 0;
		for (int i = 0; i < cCount; i++, o++) {
			x[o] = t.state.chunkPtX[i];
			y[o] = t.state.chunkPtY[i];
			z[o] = t.state.chunkPtZ[i];
			w[o] = t.state.chunkPtW[i];
			cw[o] = t.state.chunkPtCw[i];
			mult[o] = t.state.chunkPtMult[i];
			type[o] = t.state.chunkPtType[i];
		}
		for (int i = fromChunks; i < all.size(); i++, o++) {
			Tracker.Signal s = all.get(i);
			x[o] = s.pos().getX();
			y[o] = s.pos().getY();
			z[o] = s.pos().getZ();
			w[o] = s.weight();
			cw[o] = s.weight() > 0 ? s.weight() : 1e-9;
			mult[o] = 1;
			type[o] = typeId(s.type(), t.state.pointTypeIds, t.state.pointTypeNames);
		}
		return Grouper.prepareCondensed(x, y, z, w, cw, mult, type, o, all.size(), GROUP_LIMIT, 4.0, Math.max(4.0, cfg.clusterRadius));
	}

	/**
	 * Build (or reuse) the combined chunk part of the points: each chunk's kept signals are condensed into 4-block
	 * cubes, and the result is cached with a fingerprint so unchanged rebuilds skip the work.
	 */
	private int buildChunkPart(long fp) {
		if (t.state.chunkPtCount > 0 && t.state.chunkPtFp == fp) return t.state.chunkPtCount;
		int count = 0;
		for (Tracker.ChunkData cd : t.state.chunks.values()) {
			if (cd.kept.isEmpty()) continue;
			if (cd.small == null) {
				int n = cd.kept.size();
				double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
				int[] ty = new int[n];
				Map<String, Integer> local = new HashMap<>();
				List<String> names = new ArrayList<>();
				for (int i = 0; i < n; i++) {
					Tracker.Signal s = cd.kept.get(i);
					x[i] = s.pos().getX();
					y[i] = s.pos().getY();
					z[i] = s.pos().getZ();
					w[i] = s.weight();
					Integer id = local.get(s.type());
					if (id == null) {
						id = names.size();
						local.put(s.type(), id);
						names.add(s.type());
					}
					ty[i] = id;
				}
				cd.small = Grouper.condenseSmall(x, y, z, w, ty, n);
				cd.smallTypes = names.toArray(new String[0]);
			}
			count += cd.small.count;
		}
		t.state.chunkPtX = new double[count];
		t.state.chunkPtY = new double[count];
		t.state.chunkPtZ = new double[count];
		t.state.chunkPtW = new double[count];
		t.state.chunkPtCw = new double[count];
		t.state.chunkPtMult = new int[count];
		t.state.chunkPtType = new int[count];
		int o = 0;
		for (Tracker.ChunkData cd : t.state.chunks.values()) {
			Grouper.Prepared p = cd.small;
			if (cd.kept.isEmpty() || p == null) continue;
			double[] pcw = Grouper.centreWeights(p);
			int[] ids = new int[cd.smallTypes.length];
			for (int i = 0; i < ids.length; i++) ids[i] = typeId(cd.smallTypes[i], t.state.pointTypeIds, t.state.pointTypeNames);
			for (int i = 0; i < p.count; i++, o++) {
				t.state.chunkPtX[o] = p.x[i];
				t.state.chunkPtY[o] = p.y[i];
				t.state.chunkPtZ[o] = p.z[i];
				t.state.chunkPtW[o] = p.w[i];
				t.state.chunkPtCw[o] = pcw[i];
				t.state.chunkPtMult[o] = p.mult[i];
				t.state.chunkPtType[o] = ids[p.type[i]];
			}
		}
		t.state.chunkPtCount = count;
		t.state.chunkPtFp = fp;
		return count;
	}

	private static int typeId(String type, Map<String, Integer> typeIds, List<String> typeNames) {
		Integer id = typeIds.get(type);
		if (id == null) {
			id = typeNames.size();
			typeIds.put(type, id);
			typeNames.add(type);
		}
		return id;
	}

	private void collectNearMutes(Config cfg) {
		List<Mutes.Spot> out = new ArrayList<>();
		if (t.state.lastPcx != Integer.MIN_VALUE) {
			double cx = t.state.lastPcx * 16 + 8, cz = t.state.lastPcz * 16 + 8, reach = (cfg.radiusChunks + 2) * 16.0;
			for (Mutes.Spot sp : Mutes.INSTANCE.all()) {
				if (!sp.dim.equals(t.dim)) continue;
				double r = reach + sp.radius;
				if (Math.abs(sp.x - cx) <= r && Math.abs(sp.z - cz) <= r) out.add(sp);
			}
		} else {
			for (Mutes.Spot sp : Mutes.INSTANCE.all()) if (sp.dim.equals(t.dim)) out.add(sp);
		}
		nearMutes = out;
	}

	private boolean muted(double x, double y, double z) {
		for (Mutes.Spot sp : nearMutes) {
			double dx = sp.x - x, dz = sp.z - z;
			if (dx * dx + dz * dz <= (double) sp.radius * sp.radius && Math.abs(sp.y - y) <= Math.max(48, sp.radius)) return true;
		}
		return false;
	}

	private boolean skipSignal(Tracker.Signal s, boolean hasMutes, BlockPos spawn, double spawnR2) {
		if (hasMutes && muted(s.pos().getX(), s.pos().getY(), s.pos().getZ())) return true;
		if (spawn != null && SPAWN_DECOR.contains(s.type())) {
			double dx = s.pos().getX() - spawn.getX(), dz = s.pos().getZ() - spawn.getZ();
			if (dx * dx + dz * dz <= spawnR2) return true;
		}
		return false;
	}

	/**
	 * This chunk's part for the structure-zone builder: made again only when the chunk's markers or signals
	 * changed since it was made, so a zone build no longer walks every marker and signal of every chunk.
	 */
	private StructureZones.ChunkPart zonePart(long key, Tracker.ChunkData cd) {
		if (cd.zonePart != null && cd.zonePartMarkers == cd.markers && cd.zonePartVersion == cd.contentVersion && t.dim.equals(cd.zonePartDim)) {
			return cd.zonePart;
		}
		StructureZones.ChunkPart part = new StructureZones.ChunkPart(Util.keyX(key), Util.keyZ(key));
		for (Tracker.Marker m : cd.markers) {
			if (allowStructure(m.group(), t.dim)) part.marker(m.group(), m.pos().getX(), m.pos().getY(), m.pos().getZ(), m.units());
		}
		for (Tracker.Signal sg : cd.fast) if (!sg.fleeting()) part.signal(sg.type(), sg.pos().getX(), sg.pos().getY(), sg.pos().getZ(), sg.weight());
		for (Tracker.Signal sg : cd.deep) if (!sg.fleeting()) part.signal(sg.type(), sg.pos().getX(), sg.pos().getY(), sg.pos().getZ(), sg.weight());
		cd.zonePart = part;
		cd.zonePartMarkers = cd.markers;
		cd.zonePartVersion = cd.contentVersion;
		cd.zonePartDim = t.dim;
		return part;
	}

	/** Lit-area samples count only when the chunk and all its neighbours were deep-scanned and none has a natural light source. */
	private void addLitSignals(List<Tracker.Signal> all, Config cfg, boolean hasMutes, BlockPos spawn, double spawnR2) {
		if (!cfg.detectLit) return;
		double litW = cfg.weights.getOrDefault("tracescout:lit_cave", 0.0);
		if (litW <= 0) return;
		long now = System.currentTimeMillis();
		for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
			if (en.getValue().lit.isEmpty()) continue;
			int kx = Util.keyX(en.getKey()), kz = Util.keyZ(en.getKey());
			boolean clean = true;
			for (int dx = -1; dx <= 1 && clean; dx++) {
				for (int dz = -1; dz <= 1 && clean; dz++) {
					Tracker.ChunkData nd = t.state.chunks.get(Util.key(kx + dx, kz + dz));
					if (nd == null || nd.deepAt == Tracker.NEVER || nd.emitter) clean = false;
				}
			}
			if (!clean) continue;
			for (BlockPos p : en.getValue().lit) {
				Tracker.Signal s = new Tracker.Signal(p, "tracescout:lit_cave", litW, now, false);
				if (!skipSignal(s, hasMutes, spawn, spawnR2)) all.add(s);
			}
		}
	}

	private double dimensionMultiplier(Tracker.Cluster c) {
		Config cfg = Config.INSTANCE;
		if (t.dim.endsWith("the_nether")) return cfg.dimNetherMult;
		if (t.dim.endsWith("the_end")) {
			double dist = Math.sqrt(c.x * c.x + c.z * c.z);
			if (dist > cfg.dimEndOuterDistance) return cfg.dimEndOuterMult;
			return dist <= cfg.dimEndMainRadius ? cfg.dimEndMainMult : 1.0;
		}
		return 1.0;
	}

	/** Notifies once when a new strong area appears (not during the first seconds after joining or changing dimension). */
	private void checkPing(List<Tracker.Cluster> list, Config cfg) {
		for (Tracker.Cluster c : list) {
			if (c.confidence < cfg.pingConfidence) continue;
			String key = t.dim + ":" + ((int) Math.floor(c.x) >> 5) + ":" + ((int) Math.floor(c.y) >> 5) + ":" + ((int) Math.floor(c.z) >> 5);
			if (t.pinged.contains(key)) continue;
			if (t.state.tickCount < t.state.graceUntil) { // found while joining or changing dimension: counted, never announced
				t.pinged.add(key);
				Perf.sessionAreas++;
				continue;
			}
			t.pinged.add(key);
			Perf.sessionAreas++;
			if (cfg.journeyMapLinks && JourneyMapBridge.installed() && !Perf.stealth) {
				JourneyMapBridge.send(c.pos(), t.dim, c.label + " " + c.confidence + "%", c.label.startsWith("Possible stash") ? JourneyMapBridge.ORANGE : JourneyMapBridge.YELLOW, false);
			}
			if (cfg.pingEnabled && t.state.tickCount - t.state.lastPingTick >= 200) {
				t.state.lastPingTick = t.state.tickCount;
				Ping.notifyArea("New area: " + c.label + " " + c.confidence + "% at " + (int) Math.round(c.x) + ", " + (int) Math.round(c.y) + ", " + (int) Math.round(c.z));
			}
		}
		if (t.pinged.size() > 2000) t.pinged.clear();
	}

	/** What the per-chunk filters depend on besides the chunk itself (see {@link #rebuild}); a record, not a boxed list. */
	private record FilterKey(long muteSig, BlockPos spawn, double spawnR2, int revision) {}

	void rebuild(Config cfg) {
		collectNearMutes(cfg);
		boolean hasMutes = !nearMutes.isEmpty();
		BlockPos spawn = cfg.ignoreNearSpawn && t.dim.endsWith("overworld") ? t.spawnPos : null;
		double spawnR2 = (double) cfg.spawnIgnoreRadius * cfg.spawnIgnoreRadius;

		long tSig = System.nanoTime();
		List<Tracker.Signal> all = new ArrayList<>();
		// Inside structure pieces recognised by their shape, the piece's own blocks are dropped, things added to it count
		// in full, and its beds or chests that are gone show someone was there (see TemplateDiff).
		TemplateDiff tdiff = cfg.suppressStructures && cfg.templateMatching ? t.templates.diff() : null;
		// what the per-chunk filters depend on besides the chunk itself and the structure pieces: when any of it changes,
		// every chunk is redone
		long muteSig = 0;
		if (hasMutes) for (Mutes.Spot sp : nearMutes) muteSig = muteSig * 31 + ((long) sp.x * 73856093L ^ (long) sp.y * 83492791L ^ (long) sp.z * 19349663L ^ sp.radius);
		FilterKey filterKey = new FilterKey(muteSig, spawn, spawnR2, cfg.revision);
		// a fingerprint of the chunk part of the combined points (see condensedPoints): the parts are added up
		// rather than chained, so the order chunks come in does not matter
		long chunkPartFp = t.state.chunks.size();
		for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
			Tracker.ChunkData cd = en.getValue();
			// the chunk's content stamp is bumped by the scans and the block-update hook when its signals
			// change, so there is no need to re-add every signal's weight here
			// The structure pieces only matter to the chunks they touch: a chunk whose signals all lie inside it
			// is redone when the pieces touching it change (TemplateDiff.chunkStamp), not when a piece is found anywhere.
			long stamp = tdiff == null ? 0L : tdiff.chunkStamp(en.getKey());
			boolean sameDiff = cd.keptLocal ? cd.keptStamp == stamp : cd.keptDiff == tdiff;
			if (cd.contentVersion != cd.keptVersion || !filterKey.equals(cd.keptKey) || !sameDiff) {
				int ownX = Util.keyX(en.getKey()), ownZ = Util.keyZ(en.getKey());
				boolean local = true;
				List<Tracker.Signal> k = new ArrayList<>(cd.fast.size() + cd.deep.size());
				for (Tracker.Signal s : cd.fast) {
					if (s.pos().getX() >> 4 != ownX || s.pos().getZ() >> 4 != ownZ) local = false;
					Tracker.Signal a = templateAdjusted(s, tdiff);
					if (a != null && !skipSignal(a, hasMutes, spawn, spawnR2)) k.add(a);
				}
				for (Tracker.Signal s : cd.deep) {
					if (s.pos().getX() >> 4 != ownX || s.pos().getZ() >> 4 != ownZ) local = false;
					Tracker.Signal a = templateAdjusted(s, tdiff);
					if (a != null && !skipSignal(a, hasMutes, spawn, spawnR2)) k.add(a);
				}
				cd.kept = k;
				cd.keptVersion = cd.contentVersion;
				cd.keptKey = filterKey;
				cd.keptLocal = local;
				cd.keptStamp = stamp;
				cd.keptDiff = local ? null : tdiff;
				cd.small = null;
			}
			if (!cd.kept.isEmpty()) {
				chunkPartFp += Fp.start(en.getKey(), cd.contentVersion, cd.keptKey.hashCode(),
					cd.keptLocal ? cd.keptStamp : System.identityHashCode(cd.keptDiff));
			}
			all.addAll(cd.kept);
		}
		int fromChunks = all.size();
		if (tdiff != null) {
			double changedW = cfg.weights.getOrDefault(TemplateDiff.CHANGED, 0.0);
			ClientLevel lvl = Minecraft.getInstance().level;
			if (changedW > 0 && lvl != null) {
				long nowMs = System.currentTimeMillis();
				for (int[] m : t.templates.missing(lvl, t.state.chunks.keySet())) {
					Tracker.Signal s = new Tracker.Signal(new BlockPos(m[0], m[1], m[2]), TemplateDiff.CHANGED, changedW, nowMs, false);
					if (!skipSignal(s, hasMutes, spawn, spawnR2)) all.add(s);
				}
			}
		}
		for (Tracker.Signal s : t.entities.signals().values()) if (!skipSignal(s, hasMutes, spawn, spawnR2)) all.add(s);
		for (PacketActivity.Entry e : t.activity.signals()) { // what players were just seen doing (packet hooks)
			Tracker.Signal s = new Tracker.Signal(new BlockPos(e.x(), e.y(), e.z()), e.type(), e.weight(), e.time(), true);
			if (!skipSignal(s, hasMutes, spawn, spawnR2)) all.add(s);
		}
		addLitSignals(all, cfg, hasMutes, spawn, spawnR2);
		t.allSignals = all;
		Perf.part(Perf.SIGNALS, System.nanoTime() - tSig);
		long tGroup = System.nanoTime();

		// Grouping costs about 1.3 ms per 1000 points on the game thread, so at most GROUP_LIMIT points are grouped. Up
		// to that nothing changes. Above it (big render distance, a town, spawn), signals of one type in one small cube
		// are combined first, which keeps every type's total in every area; only if that is not enough are the weakest
		// left out, and counted (Performance page). See Grouper.prepare.
		int total = all.size();
		Grouper.Prepared pts = total > GROUP_LIMIT ? condensedPoints(all, fromChunks, chunkPartFp, cfg) : null;
		if (pts == null) {
			double[] ax = new double[total], ay = new double[total], az = new double[total], aw = new double[total];
			int[] at = new int[total];
			for (int i = 0; i < total; i++) {
				Tracker.Signal s = all.get(i);
				ax[i] = s.pos().getX();
				ay[i] = s.pos().getY();
				az[i] = s.pos().getZ();
				aw[i] = s.weight();
				at[i] = typeId(s.type(), t.state.pointTypeIds, t.state.pointTypeNames);
			}
			pts = Grouper.prepare(ax, ay, az, aw, at, total, GROUP_LIMIT, 4.0, Math.max(4.0, cfg.clusterRadius));
		}
		t.groupedPoints = pts.count;
		t.condenseCell = pts.cell;
		t.droppedSignals = pts.dropped;

		// group signals into areas (see Grouper; a hash grid keeps this fast when there are thousands of signals)
		int n = pts.count;
		Grouper.Result gr = Grouper.group(pts.x, pts.y, pts.z, pts.w, n, cfg.clusterRadius);
		List<Tracker.Cluster> grouped = new ArrayList<>(gr.count);
		for (int i = 0; i < gr.count; i++) {
			Tracker.Cluster c = new Tracker.Cluster();
			c.x = gr.x[i];
			c.y = gr.y[i];
			c.z = gr.z[i];
			c.sumW = gr.sumW[i];
			grouped.add(c);
		}
		for (int i = 0; i < n; i++) {
			Tracker.Cluster c = grouped.get(gr.of[i]);
			c.typeW.merge(t.state.pointTypeNames.get(pts.type[i]), pts.w[i], Double::sum);
			c.count += pts.mult[i]; // the number of signals, also when some were combined
			c.memberChunks.add(Util.key((int) Math.floor(pts.x[i]) >> 4, (int) Math.floor(pts.z[i]) >> 4));
		}

		Perf.part(Perf.GROUPING, System.nanoTime() - tGroup);
		long tMark = System.nanoTime(), seedNs = 0;
		// structure markers, sorted by structure and chunk column so each area adds up only what is in reach (see MarkerReach)
		List<Tracker.Marker> allMarkers = new ArrayList<>();
		double ageR = Math.max(8.0, cfg.suppressionRadius);
		double need = Math.max(1, cfg.suppressionMinMarkers);
		double keep = Math.max(0.0, Math.min(1.0, cfg.suppressionStrength));
		t.state.seedNow = List.of();
		// a fingerprint of the markers (and what decides their reach), for the per-area cache in judging; each chunk's
		// part is worked out once per scan of that chunk
		// Parts are added up rather than chained, so the order chunks come in does not matter, and chunks without
		// markers are left out: chunks loading and unloading at the edge of your view no longer count as a change.
		long chunkMarkersFp = 0, mobMarkersFp = 0;
		for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
			Tracker.ChunkData cd = en.getValue();
			if (cd.markers.isEmpty()) continue;
			allMarkers.addAll(cd.markers);
			chunkMarkersFp += Fp.mix(Fp.start(en.getKey()), cd.markerFp());
		}
		if (cfg.suppressStructures) {
			allMarkers.addAll(t.entities.markers());
			for (Tracker.Marker m : t.entities.markers()) {
				mobMarkersFp += Fp.mix(Fp.start(m.pos().asLong()), m.group().hashCode() * 31L + Float.floatToIntBits(m.units()));
			}
		}
		long markerKey = Fp.start(t.dim.hashCode(), cfg.revision, cfg.suppressStructures ? 1 : 0, chunkMarkersFp, mobMarkersFp);
		List<TemplateIndex.Match> pieces = cfg.suppressStructures && cfg.templateMatching ? t.templates.pieces() : List.of();
		if (cfg.suppressStructures) {
			// With a world seed the player gave (or their own single-player world's), structure starts are known exactly
			// around the loaded chunks (see SeedMode and StructureZones).
			long ts = System.nanoTime();
			t.state.seedAll = List.of();
			t.state.seedNow = seedStarts(cfg);
			seedNs = System.nanoTime() - ts;
			Perf.part(Perf.SEED, seedNs);
			// structure pieces recognised by their shape: does the seed have that structure there? (the seed's self-check)
			if (SeedMode.INSTANCE.active() && !t.state.forceRebuild) {
				for (TemplateIndex.Match m : pieces) {
					String g = pieceGroup(m);
					if (!allowStructure(g, t.dim) || !SeedStructures.PLACEABLE.contains(g) || m.template.name.startsWith("desert_well")) continue;
					int[] b = m.box();
					int cx = ((b[0] + b[3]) / 2) >> 4, cz = ((b[2] + b[5]) / 2) >> 4, r = SeedStructures.reachChunks(g);
					boolean near = false;
					for (StructureZones.SeedStart st : t.state.seedAll) {
						if (st.group().equals(g) && Math.abs(st.cx() - cx) <= r && Math.abs(st.cz() - cz) <= r) {
							near = true;
							break;
						}
					}
					SeedMode.INSTANCE.evidence(g, cx, cz, near);
				}
			}
			t.state.seedNow = SeedMode.INSTANCE.trusted() ? t.state.seedAll : List.of();
		}
		// The zones only change when what they are built from changes, which is seldom once the chunks around you are
		// scanned: everything the builder reads goes into a fingerprint, and the last zones are kept while it is the same
		// (building them took about 15 ms every second near an ancient city).
		long seedFp = 0, piecesFp = 0, chunkSignalsFp = 0, villagersFp = 0, mobSignalsFp = 0;
		// true while every chunk's markers and signals lie inside that chunk, which lets the builder take
		// each chunk's sums (StructureZones.ChunkPart) instead of every marker and signal
		boolean partsOk = true;
		if (cfg.suppressStructures) {
			for (StructureZones.SeedStart st : t.state.seedNow) seedFp += Fp.start(st.hashCode());
			for (TemplateIndex.Match m : pieces) piecesFp += Fp.start(m.key().hashCode());
			// a chunk's signals by what the zone builder reads of them (the lasting, player-made ones per height
			// band): a chest or a light changing in a chunk with markers no longer builds the zones again. The partsOk
			// check and the partsOk-path fingerprint are gathered in one pass; the whole-chunk fallback stamp is only
			// recomputed in the rare case where some chunk's part reaches outside it.
			long fpOk = 0;
			for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
				Tracker.ChunkData cd = en.getValue();
				if (cd.markers.isEmpty()) continue;
				StructureZones.ChunkPart zp = zonePart(en.getKey(), cd);
				if (!zp.inChunk()) partsOk = false;
				fpOk += Fp.start(en.getKey(), zp.signalFp());
			}
			if (!partsOk) {
				for (Map.Entry<Long, Tracker.ChunkData> en : t.state.chunks.entrySet()) {
					Tracker.ChunkData cd = en.getValue();
					if (cd.markers.isEmpty()) continue;
					chunkSignalsFp += Fp.start(en.getKey(), cd.contentVersion);
				}
			} else {
				chunkSignalsFp = fpOk;
			}
			// The builder only sees which chunk a villager is in, and which chunk-and-height bucket a mob's signal is in,
			// so that is all that goes in: a cow walking around inside its pen no longer rebuilds the zones.
			Set<Long> villagerChunks = new HashSet<>();
			for (BlockPos v : t.entities.villagerSpots()) villagerChunks.add(StructureZones.key(v.getX() >> 4, v.getZ() >> 4));
			for (long k : villagerChunks) villagersFp += Fp.start(k);
			for (Tracker.Signal sg : t.entities.signals().values()) {
				// only the signals the builder reads: a cow crossing a chunk border no longer builds the zones again
				if (sg.fleeting() || !StructureZones.countsForZones(sg.type(), sg.weight())) continue;
				BlockPos p = sg.pos();
				mobSignalsFp += Fp.start(p.getX() >> 4, Math.floorDiv(p.getY(), StructureZones.BAND), p.getZ() >> 4, sg.type().hashCode(),
					Double.doubleToLongBits(sg.weight()));
			}
		}
		long[] zoneParts = {chunkMarkersFp, mobMarkersFp, seedFp, piecesFp, chunkSignalsFp, villagersFp, mobSignalsFp};
		long zonesKey = Fp.start(markerKey, Double.doubleToLongBits(need), seedFp, piecesFp, chunkSignalsFp, villagersFp, mobSignalsFp);
		StructureZones zs;
		if (t.state.lastZones != null && zonesKey == t.state.lastZonesKey) {
			zs = t.state.lastZones;
		} else {
			StructureZones.Builder zb = new StructureZones.Builder();
			if (cfg.suppressStructures) {
				if (partsOk) {
					// each chunk's sums, then the mobs: the same order as the one-by-one feeding below
					for (Tracker.ChunkData cd : t.state.chunks.values()) {
						if (!cd.markers.isEmpty()) zb.addMarkers(cd.zonePart);
					}
					for (Tracker.Marker m : t.entities.markers()) {
						if (allowStructure(m.group(), t.dim)) zb.add(m.group(), m.pos().getX(), m.pos().getY(), m.pos().getZ(), m.units());
					}
				} else {
					for (Tracker.Marker m : allMarkers) {
						if (allowStructure(m.group(), t.dim)) zb.add(m.group(), m.pos().getX(), m.pos().getY(), m.pos().getZ(), m.units());
					}
				}
				if (!t.state.seedNow.isEmpty()) zb.seed(t.state.seedNow);
				// structure pieces recognised by their shape prove their structure, seed or no seed
				for (TemplateIndex.Match m : pieces) {
					String g = pieceGroup(m);
					if (!allowStructure(g, t.dim)) continue;
					int[] b = m.box();
					zb.addTemplate(g, (b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2);
				}
				// Where players have built, a chain of everyday blocks (planks, fences, rails) stops: a plank town next to a
				// mineshaft stays a town. Only chunks that hold markers can matter, so only their lasting signals are passed on.
				for (Tracker.ChunkData cd : t.state.chunks.values()) {
					if (cd.markers.isEmpty()) continue;
					if (partsOk) {
						zb.addSignals(cd.zonePart);
						continue;
					}
					for (Tracker.Signal sg : cd.fast) if (!sg.fleeting()) zb.addSignal(sg.type(), sg.pos().getX(), sg.pos().getY(), sg.pos().getZ(), sg.weight());
					for (Tracker.Signal sg : cd.deep) if (!sg.fleeting()) zb.addSignal(sg.type(), sg.pos().getX(), sg.pos().getY(), sg.pos().getZ(), sg.weight());
				}
				if (allowStructure("village", t.dim)) {
					for (BlockPos v : t.entities.villagerSpots()) zb.addPresence("village", v.getX(), v.getZ());
				}
				for (Tracker.Signal sg : t.entities.signals().values()) {
					if (!sg.fleeting()) zb.addSignal(sg.type(), sg.pos().getX(), sg.pos().getY(), sg.pos().getZ(), sg.weight());
				}
			}
			zs = zb.build(need);
			// what changed, for Settings > Performance > "Zone rebuilds"
			if (t.state.lastZones != null) {
				boolean named = false;
				for (int i = 0; i < zoneParts.length; i++) {
					if (zoneParts[i] != t.state.lastZoneParts[i]) {
						Perf.zoneRebuilt(i);
						named = true;
					}
				}
				if (!named) Perf.zoneRebuilt(-1);
			}
			t.state.lastZones = zs;
			t.state.lastZonesKey = zonesKey;
			t.state.lastZoneParts = zoneParts;
		}
		// "structure zones": collecting the markers and signals for the builder, and building
		Perf.part(Perf.ZONES, System.nanoTime() - tMark - seedNs);
		long tJudge = System.nanoTime();
		t.zones = zs;
		Map<String, Integer> markerGroupIds = new HashMap<>();
		List<String> markerGroups = new ArrayList<>();
		java.util.TreeSet<String> groupNames = new java.util.TreeSet<>(); // sorted: the same groups always get the same numbers
		for (Tracker.Marker m : allMarkers) groupNames.add(m.group());
		for (String g : groupNames) {
			markerGroupIds.put(g, markerGroups.size());
			markerGroups.add(g);
		}
		int mg = markerGroups.size();
		double[] markerReach = new double[mg];
		boolean[] markerBall = new boolean[mg];
		for (int g = 0; g < mg; g++) {
			String gn = markerGroups.get(g);
			markerBall[g] = gn.startsWith("age:");
			markerReach[g] = !allowStructure(gn, t.dim) ? -1 : markerBall[g] ? ageR : Structures.radius(gn, cfg.suppressionRadius);
		}
		// Areas whose middle is where it was on the last rebuild, with the same markers, get the same sums again (most of
		// them: a rebuild only moves the areas near what changed). The index is built only if some area needs it.
		if (markerKey != t.state.nearCacheKey) {
			t.state.nearCache = new HashMap<>();
			t.state.nearCacheKey = markerKey;
		}
		Map<List<Double>, double[]> nearNext = new HashMap<>();
		MarkerReach markerReachIndex = null;
		double[] reachSums = new double[mg * 2];
		boolean[] reachFound = new boolean[mg];
		long markersNs = System.nanoTime() - tJudge; // building the index counts too

		// whole structures: every area inside one proven structure becomes one area. When an area is inside two (a
		// village above a mineshaft), it belongs to the one that explains its signals, not the bigger one.
		double explainCap = Math.max(0.1, cfg.typeCap);
		if (cfg.suppressStructures && !zs.isEmpty()) {
			for (Tracker.Cluster c : grouped) {
				StructureZones.Zone pick = null;
				double pickEx = -1;
				for (StructureZones.Zone z : zs.allAt(c.x, c.y, c.z)) { // most evidence first, so ties keep the bigger one
					double ex = Structures.explained(z.group, c.typeW, explainCap);
					if (ex > pickEx + 1e-9) {
						pick = z;
						pickEx = ex;
					}
				}
				if (pick != null) c.zone = pick.id;
			}
		}
		List<Tracker.Cluster> cs = mergeClusters(grouped, cfg.mergeAreas ? Math.max(cfg.clusterRadius, cfg.areaMergeRadius) : 0);

		boolean newLand = false;
		if (cfg.detectNewChunks && t.state.lastPcx != Integer.MIN_VALUE) {
			int[] ac = t.ages.counts(t.state.lastPcx, t.state.lastPcz, Math.max(8, Math.min(48, cfg.radiusChunks * 2)));
			newLand = ac[1] >= 12 && ac[1] * 10 >= (ac[0] + ac[1]) * 6;
		}
		int hidden = 0;
		List<double[]> explained = new ArrayList<>();
		List<Tracker.Cluster> kept = new ArrayList<>();
		List<Tracker.Cluster> natural = new ArrayList<>();
		long nowMs = System.currentTimeMillis();
		boolean anyWarm = false;
		long maxSoundAt = 0;
		for (Tracker.Cluster c : cs) {
			// 1. which natural structure, if any, is this area part of? Evidence = marker blocks within that structure's reach.
			// near[group] = {all evidence, evidence from non-common blocks}
			Map<String, double[]> near = new HashMap<>();
			if (mg > 0) {
				long tq = System.nanoTime();
				List<Double> at = List.of(c.x, c.y, c.z);
				double[] got = t.state.nearCache.get(at); // sums, then 1 for each group found
				if (got == null) {
					if (markerReachIndex == null) {
						markerReachIndex = new MarkerReach(markerReach, markerBall, Structures.VERTICAL, Structures.SIGNATURE);
						for (Tracker.Marker m : allMarkers) {
							markerReachIndex.add(m.pos().getX(), m.pos().getY(), m.pos().getZ(), markerGroupIds.get(m.group()), m.units());
						}
						markerReachIndex.build();
					}
					markerReachIndex.query(c.x, c.y, c.z, reachSums, reachFound);
					got = java.util.Arrays.copyOf(reachSums, mg * 3);
					for (int g = 0; g < mg; g++) got[mg * 2 + g] = reachFound[g] ? 1 : 0;
				}
				nearNext.put(at, got);
				for (int g = 0; g < mg; g++) {
					if (got[mg * 2 + g] > 0) near.put(markerGroups.get(g), new double[] {got[g * 2], got[g * 2 + 1]});
				}
				markersNs += System.nanoTime() - tq;
			}
			applySeed(near, c.x, c.z);
			if (tdiff != null) {
				String pg = pieceGroup(tdiff.pieceAt((int) Math.floor(c.x), (int) Math.floor(c.y), (int) Math.floor(c.z)), t.dim);
				if (allowStructure(pg, t.dim)) {
					double[] a = near.computeIfAbsent(pg, k -> new double[2]);
					a[0] += StructureZones.SEED_UNITS;
					a[1] += StructureZones.SEED_UNITS;
				}
			}
			double fresh = 0, old = 0;
			for (Map.Entry<String, double[]> e : near.entrySet()) {
				String g = e.getKey();
				if (!g.startsWith("age:")) continue;
				if (g.equals("age:oxidized") || g.equals("age:weathered")) old += e.getValue()[0];
				else fresh += e.getValue()[0];
			}
			String bestStruct = null;
			if (cfg.suppressStructures) {
				c.villagersNear = t.entities.villagersNear(c.x, c.z);
				bestStruct = resolveStructure(t.dim, zs, c, near, need, explainCap);
			}
			c.near = near;
			boolean inStructure = cfg.suppressStructures && bestStruct != null;

			// 2. score the area. Signals a structure creates by itself are scaled down; everything else counts in full.
			Map<String, Double> adjusted = new HashMap<>();
			double baseCap = Math.max(0.1, cfg.typeCap);
			double capped = 0, cappedRaw = 0, naturalPart = 0;
			int strongTypes = 0, strongRaw = 0, realTypes = 0;
			for (Map.Entry<String, Double> te : c.typeW.entrySet()) {
				String type = te.getKey();
				double lim = baseCap;
				if (type.equals("tracescout:built_blocks")) lim = Math.min(lim, Math.max(0.1, cfg.builtCap));
				else if (type.equals("tracescout:lit_cave")) lim = Math.min(lim, Math.max(0.1, cfg.litCap));
				// what your "real base" / "false alarm" marks taught for this server
				double raw = te.getValue() * (cfg.learnFromMarks ? t.learning.factor(type) : 1.0);
				cappedRaw += Math.min(raw, lim);
				if (raw >= 1.0) strongRaw++;
				// inside a structure only what players make (and the structure does not) keeps its full value
				if (inStructure && !Structures.playerMadeIn(bestStruct, type)) {
					double w = Math.min(raw, lim) * keep;
					adjusted.put(type, w);
					naturalPart += w;
					continue;
				}
				adjusted.put(type, raw);
				capped += Math.min(raw, lim);
				if (raw >= 1.0) strongTypes++;
				if (raw >= 0.5) realTypes++;
			}
			// Everything a structure made by itself adds a few points at most, however big the structure is (a whole
			// trial chamber merged into one area would otherwise add up to a base). It never counts towards variety.
			if (inStructure) capped += Math.min(naturalPart, baseCap * keep);
			else capped += naturalPart;
			// only types that add real weight count towards the variety bonus, so a pile of weak signals cannot inflate it
			double effective = capped * (1.0 + Math.min(1.0, 0.25 * (Math.max(1, strongTypes) - 1)));
			double rawEffective = cappedRaw * (1.0 + Math.min(1.0, 0.25 * (Math.max(1, strongRaw) - 1)));
			// chunk activity heat: an area in a chunk being worked right now gets a small bonus
			if (cfg.chunkActivity && !c.memberChunks.isEmpty()) {
				double maxHeat = 0;
				for (long k : c.memberChunks) {
					double h = t.chunkHeat.heat(t.dim, Util.keyX(k), Util.keyZ(k), nowMs);
					if (h > maxHeat) maxHeat = h;
				}
				if (maxHeat > 0) {
					double boost = 0.3 * maxHeat;
					effective += boost;
					rawEffective += boost;
					anyWarm = true;
				}
			}
			// sound locator: a fresh player or block sound inside this area says someone is right there
			if (cfg.soundLocator) {
				double r2 = Tracker.sq(Math.max(16.0, cfg.clusterRadius));
				double bestSound = 0;
				long clusterSoundAt = 0;
				for (Tracker.Sound s : t.state.sounds) {
					if (nowMs - s.time() > Tracker.SOUND_TTL_MS) continue;
					if (!("PLAYERS".equals(s.source()) || "BLOCKS".equals(s.source()) || "HOSTILE".equals(s.source()) || "NEUTRAL".equals(s.source()))) continue;
					double d2 = Tracker.sq(c.x - s.pos().getX()) + Tracker.sq(c.y - s.pos().getY()) + Tracker.sq(c.z - s.pos().getZ());
					if (d2 <= r2) {
						double w = Tracker.soundWeight(s.source()) * 0.5;
						if (w > bestSound) bestSound = w;
						if (s.time() > clusterSoundAt) clusterSoundAt = s.time();
					}
				}
				if (bestSound > 0) {
					effective += bestSound;
					rawEffective += bestSound;
					if (clusterSoundAt > maxSoundAt) maxSoundAt = clusterSoundAt;
				}
			}
			c.structure = inStructure ? bestStruct : null;
			c.age = null;
			if (cfg.dimensionScoring) {
				double dm = dimensionMultiplier(c);
				effective *= dm;
				rawEffective *= dm;
			}
			c.linked = cfg.netherLinks && nearLink(c.x, c.z) != null;
			if (c.linked) {
				effective *= cfg.linkBonus;
				rawEffective *= cfg.linkBonus;
			}
			// Chunk age: nothing a player made can be in a chunk that was generated just now, so areas there are natural.
			// An old chunk in land that is otherwise new was visited by someone, which makes an area there more likely.
			if (cfg.detectNewChunks) {
				byte age = t.ages.get((int) Math.floor(c.x) >> 4, (int) Math.floor(c.z) >> 4);
				if (age == ChunkAges.NEW) {
					effective *= cfg.newChunkMult;
					rawEffective *= cfg.newChunkMult;
				} else if (age == ChunkAges.OLD && newLand) {
					effective *= cfg.oldChunkBonus;
					rawEffective *= cfg.oldChunkBonus;
				}
			}
			int aged = (int) Math.round(fresh + old);
			if (aged >= 3) {
				if (old * 10 >= aged * 6) c.age = "old";
				else if (fresh * 10 >= aged * 6) c.age = "new";
			}

			c.score = effective;
			c.confidence = (int) Math.min(100, Math.round(100.0 * effective / Math.max(1.0, cfg.pointsFor100)));
			if (c.confidence < cfg.confidenceThreshold) {
				int rawConf = (int) Math.min(100, Math.round(100.0 * rawEffective / Math.max(1.0, cfg.pointsFor100)));
				if (c.structure != null) explained.add(new double[] {c.x, c.y, c.z, rawConf});
				if (c.structure != null && rawConf >= cfg.confidenceThreshold) {
					hidden++;
					String dom = c.typeW.entrySet().stream().max(Map.Entry.comparingByValue()).get().getKey();
					c.natural = true;
					c.confidence = rawConf;
					c.label = Util.pretty(dom) + " (might be " + article(c.structure) + ")";
					natural.add(c);
				}
				continue;
			}
			String dominant = null;
			double domW = -1;
			for (Map.Entry<String, Double> e : adjusted.entrySet()) {
				if (c.structure != null && !Structures.playerMadeIn(c.structure, e.getKey())) continue;
				if (e.getValue() > domW) {
					domW = e.getValue();
					dominant = e.getKey();
				}
			}
			if (dominant == null) dominant = adjusted.entrySet().stream().max(Map.Entry.comparingByValue()).get().getKey();
			String base = Util.pretty(dominant);
			c.label = realTypes >= 3 ? "Possible base (" + base.toLowerCase() + ")" : base;
			String stash = cfg.stashLabel ? stashKind(adjusted) : null;
			if (stash != null) c.label = stash;
			if (c.linked) c.label += " [nether link]";
			if (c.structure != null) c.label += " (inside " + article(c.structure) + ")";
			if (c.age != null) c.label += " [" + c.age + "]";
			kept.add(c);
		}
		t.state.hadWarmCluster = anyWarm;
		t.state.soundExpireAt = maxSoundAt > 0 ? maxSoundAt + Tracker.SOUND_TTL_MS : 0;
		t.state.pool = kept;
		t.state.naturalPool = cfg.labelNatural ? natural : List.of();
		t.state.explainedSpots = explained;
		t.hiddenStructures = hidden;
		checkPing(kept, cfg);
		if (cfg.memoryEnabled && cfg.suppressStructures && !natural.isEmpty()) AreaMemory.INSTANCE.forgetNatural(t.dim, zs, kept, natural);
		t.state.nearCache = nearNext;
		Perf.part(Perf.MARKERS, markersNs);
		Perf.part(Perf.JUDGING, System.nanoTime() - tJudge - markersNs);
	}

	/** Orders the current areas nearest first. Cheap, so it runs every second without recomputing the areas. */
	void sortClusters(LocalPlayer player) {
		List<Tracker.Cluster> sorted = new ArrayList<>(t.state.pool);
		double px = player.getX(), py = player.getY(), pz = player.getZ();
		sorted.sort(Comparator.comparingDouble(c -> Tracker.sq(c.x - px) + Tracker.sq(c.y - py) + Tracker.sq(c.z - pz)));
		t.clusters = sorted;
		List<Tracker.Cluster> nat = new ArrayList<>(t.state.naturalPool);
		nat.sort(Comparator.comparingDouble(c -> Tracker.sq(c.x - px) + Tracker.sq(c.y - py) + Tracker.sq(c.z - pz)));
		t.naturalAreas = nat;
		t.clusterRev++;
	}

	/** "a mineshaft", "an ancient city". */
	static String article(String name) {
		if (name == null || name.isEmpty()) return "a structure";
		char f = Character.toLowerCase(name.charAt(0));
		return ("aeiou".indexOf(f) >= 0 ? "an " : "a ") + name;
	}

	/**
	 * Joins areas that belong together, by distance (see AreaMerge): strongest first, each joining the nearest group
	 * whose centre is within {@code mergeDist} blocks, and only with areas of the same structure (or with others outside
	 * any). A big structure therefore lists its parts where they are, instead of one entry in the middle of it.
	 */
	static List<Tracker.Cluster> mergeClusters(List<Tracker.Cluster> in, double mergeDist) {
		int n = in.size();
		double[] x = new double[n], y = new double[n], z = new double[n], w = new double[n];
		int[] zone = new int[n];
		for (int i = 0; i < n; i++) {
			Tracker.Cluster c = in.get(i);
			x[i] = c.x;
			y[i] = c.y;
			z[i] = c.z;
			w[i] = c.sumW;
			zone[i] = c.zone;
		}
		int[] parent = AreaMerge.groups(x, y, z, w, zone, mergeDist);
		Map<Integer, Tracker.Cluster> merged = new java.util.LinkedHashMap<>();
		for (int i = 0; i < n; i++) {
			Tracker.Cluster c = in.get(i);
			int root = find(parent, i);
			Tracker.Cluster m = merged.get(root);
			if (m == null) {
				merged.put(root, c);
				continue;
			}
			double total = m.sumW + c.sumW;
			if (total > 0) {
				m.x = (m.x * m.sumW + c.x * c.sumW) / total;
				m.y = (m.y * m.sumW + c.y * c.sumW) / total;
				m.z = (m.z * m.sumW + c.z * c.sumW) / total;
			}
			m.sumW = total;
			m.count += c.count;
			if (m.zone < 0) m.zone = c.zone;
			m.memberChunks.addAll(c.memberChunks);
			for (Map.Entry<String, Double> e : c.typeW.entrySet()) m.typeW.merge(e.getKey(), e.getValue(), Double::sum);
		}
		return new ArrayList<>(merged.values());
	}

	private static int find(int[] p, int i) {
		while (p[i] != i) {
			p[i] = p[p[i]];
			i = p[i];
		}
		return i;
	}

	/**
	 * "Possible stash" when storage makes up most of an area (at least 10 points and 70%) and things people live and
	 * work with hardly appear (under 15%), otherwise null.
	 */
	static String stashKind(Map<String, Double> adjusted) {
		double total = 0, storage = 0, living = 0, shulkers = 0;
		for (Map.Entry<String, Double> e : adjusted.entrySet()) {
			double v = e.getValue();
			total += v;
			if (STORAGE.contains(e.getKey())) storage += v;
			if (LIVING.contains(e.getKey())) living += v;
			if (e.getKey().equals("minecraft:shulker_box")) shulkers += v;
		}
		if (total <= 0 || storage < 10 || storage < 0.7 * total || living >= 0.15 * total) return null;
		return shulkers >= storage * 0.5 ? "Possible stash (shulkers)" : "Possible stash";
	}

	// ---- Nether / Overworld links

	/** Recomputes the linked spots (every few seconds; the remembered areas change rarely). */
	void refreshLinks(Config cfg) {
		if (!cfg.netherLinks) {
			t.state.links = List.of();
			return;
		}
		AreaMemory.INSTANCE.ensureLoaded(Minecraft.getInstance());
		boolean ow = t.dim.endsWith("overworld"), ne = t.dim.endsWith("the_nether");
		if (!ow && !ne) {
			t.state.links = List.of();
			return;
		}
		String other = ow ? "minecraft:the_nether" : "minecraft:overworld";
		double f = ow ? 8.0 : 1.0 / 8.0;
		List<Tracker.Link> out = new ArrayList<>();
		for (AreaMemory.Area a : AreaMemory.INSTANCE.all()) {
			if (!other.equals(a.dim)) continue;
			out.add(new Tracker.Link(a.x * f, a.z * f, a.label));
		}
		if (!out.equals(t.state.links)) {
			t.state.links = out;
			t.dataChanged();
		}
	}

	/** The linked spot an (x, z) position is near (96 blocks in the Overworld, 24 in the Nether), or null. */
	Tracker.Link nearLink(double x, double z) {
		double r = t.dim.endsWith("the_nether") ? 24 : 96;
		Tracker.Link best = null;
		double bd = r * r;
		for (Tracker.Link l : t.state.links) {
			double d = (l.x() - x) * (l.x() - x) + (l.z() - z) * (l.z() - z);
			if (d < bd) {
				bd = d;
				best = l;
			}
		}
		return best;
	}

	/** HUD line for the nearest linked spot within 1000 blocks, or null. */
	String linkSummary(LocalPlayer p) {
		Tracker.Link best = null;
		double bd = 1000 * 1000;
		for (Tracker.Link l : t.state.links) {
			double d = (l.x() - p.getX()) * (l.x() - p.getX()) + (l.z() - p.getZ()) * (l.z() - p.getZ());
			if (d < bd) {
				bd = d;
				best = l;
			}
		}
		if (best == null) return null;
		String from = t.dim.endsWith("overworld") ? "Nether" : "Overworld";
		double dx = best.x() - p.getX(), dz = best.z() - p.getZ();
		return from + " link: " + best.label() + " -> " + Math.round(best.x()) + ", " + Math.round(best.z()) + " ("
			+ Math.round(Math.sqrt(bd)) + "m " + Util.compass(dx, dz) + ")";
	}
}
