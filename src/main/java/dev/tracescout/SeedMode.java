package dev.tracescout;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * The game side of seed mode: which seed is known, where structures start around the loaded chunks, whether
 * their biome allows them, and a check that the seed really matches this world.
 *
 * <p>Where the seed comes from: only what the player typed with {@code /tracescout seed} for this server, or, in their
 * own single-player world, that world's seed. Nothing here cracks or guesses a seed. Starts are worked out only around
 * chunks the client has loaded, to judge those chunks; it is not a structure finder.
 *
 * <p>The check: blocks only one structure has (a trial spawner, reinforced deepslate, a village bell) are compared with
 * the seed's starts. If three or more such spots have no start of their structure within reach, and they outnumber
 * the spots that do, the seed is wrong for this world (or the server places structures with a separate seed, as Paper
 * can), and seed mode turns itself off with a message. The block-based detection then works as before.
 *
 * <p>All calls into Minecraft that differ between versions (biomes, heights, the single-player seed) go through
 * reflection, so a renamed method only switches the feature off.
 */
public final class SeedMode {
	public static final SeedMode INSTANCE = new SeedMode();

	private SeedMode() {}

	private SeedStructures rules;
	private boolean rulesTried;
	private Long seed;
	private String seedText, seedFrom = "";
	private String seedKey;
	private final Set<Long> matched = new HashSet<>(), mismatched = new HashSet<>();
	private Long spSeed;
	private long spReadAt;
	private String spKey = "";
	private boolean rejected, told;
	/** Start chunk + set -> chosen structure ("" = none: the biome allows none), for starts whose biome was read. */
	private final Map<String, String> verdicts = new HashMap<>();
	private final Map<String, Integer> markerYs = new HashMap<>();
	private final Map<String, Long> unreadableAt = new HashMap<>();
	private final Map<String, Long> noneAt = new HashMap<>();
	private long lastStartsAt;
	private List<StructureZones.SeedStart> lastStarts = List.of();
	private String lastBox = "";
	private int lastLoaded = -1;
	/** When the last box next needs reworking: the earliest pending start reading, capped at 5 seconds. */
	private long nextRecheckAt = 0;

	// ------------------------------------------------------------------------------------------------- rules

	/** The game's own files when they can be read, else the copy of this Minecraft version's files bundled with the mod. */
	public SeedStructures rules() {
		if (rulesTried) return rules;
		rulesTried = true;
		ClassLoader cl = Minecraft.class.getClassLoader();
		SeedStructures fromGame = SeedStructures.load(p -> read(cl, p), "game files");
		if (fromGame.setCount() >= 15) {
			rules = fromGame;
		} else {
			Map<String, String> bundled = bundled();
			rules = SeedStructures.load(bundled::get, "bundled " + McCompat.MC_TAG);
		}
		TraceScoutClient.LOGGER.info("Trace Scout: seed rules from {} ({} structure sets)", rules.source, rules.setCount());
		return rules;
	}

	private static String read(ClassLoader cl, String path) {
		try (InputStream in = cl.getResourceAsStream(path)) {
			return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (Exception e) {
			return null;
		}
	}

	private static Map<String, String> bundled() {
		Map<String, String> out = new HashMap<>();
		String text = read(SeedMode.class.getClassLoader(), "tracescout/worldgen.json");
		if (text == null) return out;
		try {
			com.google.gson.JsonObject files = com.google.gson.JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("files");
			for (String k : files.keySet()) out.put(k, files.get(k).getAsString());
		} catch (RuntimeException ignored) {
			// leave it empty: seed mode then stays off
		}
		return out;
	}

	// ------------------------------------------------------------------------------------------------- the seed

	/** Works out which seed applies now. Cheap; called before each rebuild. */
	public void refresh(Minecraft mc) {
		Config cfg = Config.INSTANCE;
		String text = null, from = "";
		if (cfg.seedMode) {
			String key = AreaMemory.serverKey(mc);
			if (!key.equals(spKey)) { // another world or server: read its seed again now
				spKey = key;
				spReadAt = 0;
			}
			text = Config.seedFor(key);
			if (text != null) from = "typed in";
			if (text == null && cfg.seedFromSingleplayer) {
				long now = System.currentTimeMillis();
				if (now - spReadAt > 10_000) { // the world's seed does not change while it is open
					spReadAt = now;
					spSeed = singleplayerSeed(mc);
				}
				Long sp = spSeed;
				if (sp != null) {
					text = String.valueOf(sp);
					from = "this single-player world";
				}
			}
		}
		Long s = SeedStructures.parseSeed(text);
		String k = s == null ? null : s + "|" + AreaMemory.serverKey(mc);
		if (!java.util.Objects.equals(k, seedKey)) {
			seedKey = k;
			seed = s;
			seedText = text;
			seedFrom = from;
			matched.clear();
			mismatched.clear();
			verdicts.clear();
			markerYs.clear();
			unreadableAt.clear();
			noneAt.clear();
			biomesSeen.clear();
			biomeKinds.clear();
			biomeCheckedStarts.clear();
			biomeStarts = 0;
			biomesHidden = false;
			undergroundDiscord.clear();
			lastDim = "";
			lastRaw = List.of();
			diagnosed = 0;
			rejected = false;
			told = false;
			lastBox = "";
			nextRecheckAt = 0;
		}
	}

	/** The seed of the single-player world being played, read from the game's own server, or null. */
	static Long singleplayerSeed(Minecraft mc) {
		try {
			Object server = call(mc, "getSingleplayerServer");
			if (server == null) return null;
			Object level = call(server, "overworld");
			Object seed = level == null ? null : call(level, "getSeed");
			if (seed instanceof Long l) return l;
			Object data = call(server, "getWorldData");
			Object opts = data == null ? null : call(data, "worldGenOptions");
			Object s2 = opts == null ? null : call(opts, "seed");
			return s2 instanceof Long l2 ? l2 : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	public boolean active() {
		return seed != null && !rejected && rules() != null && !rules().isEmpty();
	}

	// ------------------------------------------------------------------------------------------------- starts

	/**
	 * Structure starts that can reach the loaded chunks (the box cx0..cx1, cz0..cz1), for the zone builder. A start in
	 * a loaded chunk gets its biome checked; the first structure of its set whose biome list holds that biome is the
	 * one there (as the game tries them), and with none there is no structure. A start outside the loaded chunks cannot
	 * be checked: it is passed on as unchecked for each structure it could be.
	 */
	public List<StructureZones.SeedStart> starts(Minecraft mc, String dim, int cx0, int cz0, int cx1, int cz1, Set<Long> loaded) {
		if (!active() || mc.level == null) return List.of();
		String d = dim.substring(dim.indexOf(':') + 1);
		if (!d.equals(lastDim)) { // biome readings never mix dimensions
			lastDim = d;
			biomeKinds.clear();
			biomeCheckedStarts.clear();
			biomesSeen.clear();
			biomeStarts = 0;
			undergroundDiscord.clear();
		}
		int pad = 11; // the furthest any structure reaches (ancient cities, see SeedStructures.reachChunks)
		String box = d + "|" + (cx0 - pad) + "," + (cz0 - pad) + "," + (cx1 + pad) + "," + (cz1 + pad);
		// the same box: the last answer, kept while no start in the box is due for a reading and reworked at most every
		// 5 seconds; a start that is still waiting (a chunk that was settling, see biomeAt, or a "none" due for its
		// once-a-minute re-read) sets the next rework time, worked out per start
		long now = System.currentTimeMillis();
		if (box.equals(lastBox) && loaded.size() == lastLoaded && now < nextRecheckAt) return lastStarts;
		List<StructureZones.SeedStart> out = new ArrayList<>();
		List<Raw> raw = new ArrayList<>();
		// the earliest time a start in this box next needs a reading; nothing waiting leaves it at its maximum
		long recheckAt = Long.MAX_VALUE;
		if (verdicts.size() > 50_000) {
			verdicts.clear();
			markerYs.clear();
			unreadableAt.clear();
			noneAt.clear();
		}
		if (unreadableAt.size() > 10_000) unreadableAt.clear();
		for (SeedStructures.Start st : rules.starts(seed, d, cx0 - pad, cz0 - pad, cx1 + pad, cz1 + pad)) {
			boolean useful = false;
			for (String so : st.order()) if (SeedStructures.groupOf(so) != null) { useful = true; break; }
			if (!useful) continue; // no group has this set's structures (buried treasures, nether fossils): nothing to check
			String vkey = d + "|" + st.set() + "|" + st.cx() + "," + st.cz();
			String chosen = verdicts.get(vkey);
			// "no structure here" is read again once a minute, in case the biomes it came from were not final
			if (chosen != null && chosen.isEmpty()) {
				Long at = noneAt.get(vkey);
				if (at == null || now - at > 60_000) {
					verdicts.remove(vkey);
					noneAt.remove(vkey);
					chosen = null;
				}
			}
			if (!biomesHidden && chosen == null && loaded.contains(Util.key(st.cx(), st.cz()))) {
				// a biome that could not be read yet is tried again after a few seconds, not on every rebuild
				Long failed = unreadableAt.get(vkey);
				if (failed == null || now - failed > 3000) {
					chosen = choose(mc, st, vkey, d);
					if (biomesHidden) return starts(mc, dim, cx0, cz0, cx1, cz1, loaded);
					if (chosen != null) {
						verdicts.put(vkey, chosen);
						if (chosen.isEmpty()) noneAt.put(vkey, now);
						unreadableAt.remove(vkey);
					} else {
						unreadableAt.put(vkey, now);
					}
				}
			}
			// when this start next needs a reading: a "none" is re-read once a minute, an unreadable biome
			// every 3 seconds
			if (chosen != null && chosen.isEmpty()) recheckAt = Math.min(recheckAt, noneAt.get(vkey) + 60_000);
			else if (!biomesHidden && chosen == null && loaded.contains(Util.key(st.cx(), st.cz()))) {
				Long failed = unreadableAt.get(vkey);
				if (failed != null) recheckAt = Math.min(recheckAt, failed + 3_000);
			}
			raw.add(new Raw(st.set(), st.cx(), st.cz(), st.order(), chosen, biomesSeen.get(vkey)));
			if (chosen != null) {
				if (chosen.isEmpty()) continue; // the biome allows none of them: no structure here
				String g = SeedStructures.groupOf(chosen);
				if (g != null) {
					// the height is read once per start (it was read again on every rebuild while moving)
					Integer my = markerYs.get(vkey);
					if (my == null) {
						my = markerY(mc, chosen, st.cx(), st.cz());
						if (my != Integer.MIN_VALUE || !markerYMayChange(chosen)) markerYs.put(vkey, my);
					}
					out.add(new StructureZones.SeedStart(g, st.cx(), st.cz(), true, my));
				}
			} else {
				Set<String> groups = new HashSet<>();
				for (String s : st.order()) {
					String g = SeedStructures.groupOf(s);
					if (g != null && groups.add(g)) out.add(new StructureZones.SeedStart(g, st.cx(), st.cz(), false, Integer.MIN_VALUE));
				}
			}
		}
		lastBox = box;
		lastStartsAt = System.currentTimeMillis();
		lastRaw = raw;
		lastLoaded = loaded.size();
		lastStarts = out;
		nextRecheckAt = Math.min(recheckAt, System.currentTimeMillis() + 5_000L);
		return out;
	}

	/**
	 * The structure the game would place at this start, "" for none, or null if the biome cannot be read. Jigsaw
	 * structures (villages, camps, outposts...) check the biome at the middle of their first piece, which sits up to
	 * about 15 blocks from the chunk corner depending on how it is turned, so a 3 x 3 grid 12 blocks apart is sampled
	 * and any sample that allows it counts; the others are checked where the game checks them.
	 */
	private String choose(Minecraft mc, SeedStructures.Start st, String vkey, String dim) {
		if (biomesHidden) return null; // nothing to check against: the start stays possible (see noteBiomes)
		boolean unreadable = false, readAny = false;
		java.util.Set<String> seen = new java.util.TreeSet<>();
		for (String s : st.order()) {
			if (!rules.hasBiomes(s)) continue;
			int[] spot = rules.biomeSpot(s, st.cx(), st.cz());
			boolean grid = rules.isJigsaw(s);
			int from = grid ? -1 : 0, to = grid ? 1 : 0;
			int[] heights = spot[3] == 0 ? rules.checkHeights(s, spot[2]) : new int[] {spot[2]};
			for (int ox = from; ox <= to; ox++) {
				for (int oz = from; oz <= to; oz++) {
					int x = spot[0] + 8 * (grid ? 1 : 0) + ox * 12, z = spot[1] + 8 * (grid ? 1 : 0) + oz * 12;
					for (int hy : heights) {
						int y = hy;
						if (spot[3] != 0) {
							int surface = surfaceY(mc, x, z);
							if (surface == Integer.MIN_VALUE) {
								unreadable = true;
								continue;
							}
							y = spot[3] == 1 ? surface + spot[2] : surface;
						}
						String biome = biomeAt(mc, x, y, z);
						if (biome == null) {
							unreadable = true;
							continue;
						}
						if (seen.size() < 6) seen.add(biome + "@y" + y);
						if (!readAny) {
							readAny = true;
							// one-biome servers are only detectable where biomes genuinely vary: the overworld, off the
							// oceans (a whole ocean is one biome, and the end and nether have few biomes to begin with)
							if ("overworld".equals(dim) && !biome.contains("ocean") && noteBiomes(vkey, biome)) return null;
						}
						if (y < 0 && impossibleUnderground(mc, x, z, biome)) return null;
						if (rules.biomeAllows(s, biome)) return s;
					}
				}
			}
		}
		if (biomesSeen.size() > 5000) biomesSeen.clear();
		biomesSeen.put(vkey, String.join(" ", seen));
		return unreadable ? null : "";
	}

	/** Biomes read so far for this seed and server, and from how many distinct starts (see noteBiomes). */
	private final Set<String> biomeKinds = new HashSet<>();
	private final Set<String> biomeCheckedStarts = new HashSet<>();
	private int biomeStarts;
	private boolean biomesHidden;
	/** The last dimension starts() was asked for: biome readings never mix dimensions. */
	private String lastDim = "";
	/** Chunk columns that read an impossible underground biome; three distinct ones mean the server changes biomes. */
	private final Set<Long> undergroundDiscord = new HashSet<>();

	/**
	 * Some servers do not send the real biomes: every chunk says "plains", also deep underground under an ancient city
	 * (your server did). Checking starts against that rules out real ancient cities and trial chambers, and
	 * would "prove" a plains village at every village start. So when the first starts read (from at least 10 distinct
	 * places, above and below ground) all show one and the same biome, biome checks stop for this server: every start
	 * the seed has stays possible, and seed mode uses the positions alone. Nothing is done to find out the hidden
	 * biomes. Returns true if biome checks have just been switched off.
	 */
	boolean noteBiomes(String vkey, String biome) {
		if (biomeKinds.size() > 1) return false; // real biomes: nothing more to check
		biomeKinds.add(biome);
		if (biomeKinds.size() > 1) return false;
		if (!biomeCheckedStarts.add(vkey)) return false; // retries of the same start do not count again
		biomeStarts++;
		if (biomeStarts >= 10) {
			biomesUntrusted("every biome it sends is " + biome + ", also underground");
			return true;
		}
		return false;
	}

	/** Clears biome-trust state (for unit tests). */
	void resetBiomeTrust() {
		biomeKinds.clear();
		biomeCheckedStarts.clear();
		biomeStarts = 0;
		biomesHidden = false;
		undergroundDiscord.clear();
	}

	/** The biomes that only exist underground. */
	static final Set<String> CAVE_BIOMES = Set.of(
		"minecraft:deep_dark", "minecraft:dripstone_caves", "minecraft:lush_caves", "minecraft:sulfur_caves");

	/**
	 * True (and biome checks are switched off for this server) if a biome read underground cannot be real.
	 * In a normal world, underground is either a cave biome (deep dark, dripstone caves, lush caves) or the same biome as
	 * the surface above it. Your server answered "plains" at y -27 where the world has the deep dark (under ancient
	 * cities) and under snowy plains and stony shores: it changes some biomes before sending them. Checking structure
	 * starts against those rules real ones out, so as soon as three distinct columns read like that, the biome check is
	 * not used on this server and seed mode works from the structure positions alone. The real biomes are not worked out.
	 */
	private boolean impossibleUnderground(Minecraft mc, int x, int z, String biome) {
		if (CAVE_BIOMES.contains(biome)) return false;
		int sy = surfaceY(mc, x, z);
		if (sy == Integer.MIN_VALUE) return false;
		String top = biomeAt(mc, x, sy - 1, z);
		if (top == null || top.equals(biome) || CAVE_BIOMES.contains(top)) return false;
		// one such column can be a real steep slope (3D voronoi biomes vary with height); three distinct columns are not
		if (undergroundDiscord.add(Util.key(x >> 4, z >> 4)) && undergroundDiscord.size() >= 3) {
			biomesUntrusted(biome + " at y below 0 under " + top + " at the surface (x " + x + ", z " + z + ")");
			return true;
		}
		return false;
	}

	/** Stops biome checks for this server: every start stays possible, and votes so far are dropped. */
	private void biomesUntrusted(String why) {
		if (biomesHidden) return;
		biomesHidden = true;
		verdicts.clear();
		markerYs.clear();
		noneAt.clear();
		biomeCheckedStarts.clear();
		undergroundDiscord.clear();
		matched.clear(); // votes so far were counted with the wrong biomes
		mismatched.clear();
		rejected = false;
		told = false;
		lastBox = "";
		nextRecheckAt = 0;
		TraceScoutClient.LOGGER.info("Trace Scout: this server's biomes cannot be real ({}), so seed mode does not check biomes here "
			+ "and uses the structure positions alone", why);
		Message.chat("§eTrace Scout: this server changes some biomes before sending them, so seed mode cannot check biomes here. "
			+ "It uses where the seed puts structures, without the biome check.");
	}

	/** Where a marker for a checked start goes: the structure's height, or none for ones whose height varies a lot. */
	private int markerY(Minecraft mc, String structure, int cx, int cz) {
		String g = SeedStructures.groupOf(structure);
		if (g == null || g.equals("mineshaft") || g.equals("nether fortress") || g.equals("ocean monument")
			|| g.equals("nether ruined portal")) return Integer.MIN_VALUE;
		int[] spot = rules.biomeSpot(structure, cx, cz);
		if (spot[3] == 0) return spot[2];
		int surface = surfaceY(mc, cx * 16 + 8, cz * 16 + 8);
		if (surface == Integer.MIN_VALUE) return Integer.MIN_VALUE;
		return spot[3] == 1 ? surface + spot[2] : surface;
	}

	/** False for structures that never get a marker height, so "none" is final for them. */
	private boolean markerYMayChange(String structure) {
		String g = SeedStructures.groupOf(structure);
		return !(g == null || g.equals("mineshaft") || g.equals("nether fortress") || g.equals("ocean monument")
			|| g.equals("nether ruined portal") || rules.biomeSpot(structure, 0, 0)[3] == 0);
	}

	// ------------------------------------------------------------------------------------------------- the check

	/** A spot with a block only one structure has (see the class comment), and whether the seed has that structure near. */
	public void evidence(String group, int cx, int cz, boolean startNear) {
		if (!active()) return;
		// one vote per structure-sized spot (8 x 8 chunks): one trial chamber spans several chunks with spawners
		long k = StructureZones.key(cx >> 3, cz >> 3) * 31 + group.hashCode();
		if (startNear) {
			matched.add(k);
			mismatched.remove(k);
		} else if (!matched.contains(k)) {
			if (mismatched.add(k)) diagnose(group, cx, cz);
		}
		if (mismatched.size() >= 3 && mismatched.size() > matched.size()) {
			if (fromWorld()) {
				// The single-player world's own seed is right by definition: if its structures do not line up, the mod's
				// prediction is wrong (a bug, or a world made by another version). It is never switched off for that;
				// while the disagreement lasts it simply is not trusted (see trusted()), and the block checks decide.
				if (!told) {
					told = true;
					Message.chat("§eTrace Scout: this world's structures do not line up with where its seed puts them (" + mismatched.size()
						+ " places), so seed mode is not used here; the block checks decide instead. Please send the \"seed check\" lines "
						+ "from the game log so this can be fixed.");
				}
				return;
			}
			rejected = true;
			if (!told) {
				told = true;
				Message.chat("§eTrace Scout: the seed does not match this world (" + mismatched.size() + " structures where it has none). "
					+ "Seed mode is off until you change it with /tracescout seed. If the server uses its own structure seed, seed mode cannot work there.");
			}
		}
	}

	/**
	 * Ancient cities only start in the deep dark, and the game checks it at the middle of the city's centre piece, where
	 * its reinforced deepslate frame stands. So the biome at a reinforced deepslate block of a real city must read as
	 * deep dark; anything else means the server changes biomes (yours sends plains there), and biome checks
	 * stop for this server. Nothing about the real biome is worked out.
	 */
	public boolean biomesHidden() {
		return biomesHidden;
	}

	public void checkAncientCityBiome(Minecraft mc, int x, int y, int z) {
		if (biomesHidden || !active()) return;
		String b = biomeAt(mc, x, y, z);
		if (b == null || b.equals("minecraft:deep_dark")) return;
		biomesUntrusted("the reinforced deepslate of an ancient city at " + x + ", " + y + ", " + z + " reads as " + b
			+ ", but ancient cities only start in the deep dark");
	}

	/** True if the seed in use was read from the single-player world being played (not typed in). */
	private boolean fromWorld() {
		return seedFrom.startsWith("this single-player");
	}

	/** Places that agree before the seed may decide anything. */
	public static final int TRUST_AFTER = 2;

	/**
	 * True once the seed's structures have been seen where it puts them, at least {@link #TRUST_AFTER} times and more
	 * often than not. Until then seed mode only checks: it neither adds nor rules out structures. Before, an
	 * unconfirmed seed ruled structures out straight away, so a trial chamber or ancient city it got wrong showed as a
	 * base until the self-check switched seed mode off.
	 */
	public boolean trusted() {
		return active() && matched.size() >= TRUST_AFTER && mismatched.size() < matched.size();
	}

	/** Writes what the seed has around a structure it was expected to have, to the game log (at most 12 per world). */
	private void diagnose(String group, int cx, int cz) {
		if (diagnosed >= 12) return;
		diagnosed++;
		StringBuilder sb = new StringBuilder();
		int r = SeedStructures.reachChunks(group) + 8;
		for (Raw st : lastRaw) {
			if (Math.abs(st.cx() - cx) > r || Math.abs(st.cz() - cz) > r) continue;
			boolean mine = false;
			for (String o : st.order()) if (group.equals(SeedStructures.groupOf(o))) mine = true;
			if (!mine) continue;
			sb.append(" ").append(st.set()).append("@").append(st.cx()).append(",").append(st.cz()).append("=")
				.append(st.verdict() == null ? "?" : st.verdict().isEmpty() ? "none" : st.verdict());
			if (st.biomes() != null) sb.append(" [").append(st.biomes()).append("]");
			// and what the same spot reads now, to tell a wrong early reading from a lasting one
			try {
				int[] spot = rules.biomeSpot(st.order().get(0), st.cx(), st.cz());
				if (spot[3] == 0) sb.append(" now ").append(biomeAt(Minecraft.getInstance(), spot[0], spot[2], spot[1]));
			} catch (RuntimeException ignored) {
				// only for the log
			}
		}
		TraceScoutClient.LOGGER.info("Trace Scout seed check: {} found in chunk {},{} but the seed ({}, rules from {}) has none within {} chunks."
			+ " Starts near:{}", group, cx, cz, seedFrom, rules == null ? "?" : rules.source, SeedStructures.reachChunks(group),
			sb.length() == 0 ? " none" : sb.toString());
	}

	/** Every start placement worked out on the last call, with its verdict and the biomes read for it (for the log). */
	private record Raw(String set, int cx, int cz, List<String> order, String verdict, String biomes) {}

	private List<Raw> lastRaw = List.of();
	private int diagnosed;
	private final Map<String, String> biomesSeen = new HashMap<>();

	/** One line for /tracescout seed and the settings page. */
	public String status() {
		if (!Config.INSTANCE.seedMode) return "off (setting)";
		if (seed == null) return "no seed for this server (/tracescout seed <seed>)";
		String r = rules() == null || rules().isEmpty() ? ", no structure rules could be read" : ", rules from " + rules().source;
		if (rejected) return "seed " + seedText + " (" + seedFrom + ") does not match this world: off" + r;
		String check = matched.isEmpty() && mismatched.isEmpty() ? "not checked yet"
			: matched.size() + " structures confirm it" + (mismatched.isEmpty() ? "" : ", " + mismatched.size() + " do not");
		String use = trusted() ? ", in use" : mismatched.size() >= matched.size() && !mismatched.isEmpty()
			? ", not used (its structures do not line up here)" : ", waiting for " + TRUST_AFTER + " structures to confirm it before it is used";
		return "seed " + seedText + " (" + seedFrom + "), " + check + use + (biomesHidden ? ", biomes hidden by this server (positions only)" : "") + r;
	}

	// ------------------------------------------------------------------------------------------------- Minecraft, by reflection

	/** Methods found by name, per class; a name a class lacks is remembered too, so it is not looked up (and thrown) again. */
	private static final Map<String, java.util.Optional<Method>> METHODS = new java.util.concurrent.ConcurrentHashMap<>();

	private static Object call(Object o, String name) {
		if (o == null) return null;
		java.util.Optional<Method> m = METHODS.computeIfAbsent(o.getClass().getName() + "#" + name, k -> {
			try {
				return java.util.Optional.of(o.getClass().getMethod(name));
			} catch (ReflectiveOperationException | RuntimeException e) {
				return java.util.Optional.empty();
			}
		});
		if (m.isEmpty()) return null;
		try {
			return m.get().invoke(o);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	private static Method noiseBiome, heightMethod;
	private static Object surfaceType;
	private static boolean biomeProbed, heightProbed;

	private static Method sectionBiome;
	private static boolean sectionProbed;
	/** When each chunk object was first looked at (weak: a chunk that is unloaded and loaded again starts over). */
	private static final Map<Object, Long> CHUNK_FIRST_SEEN = new java.util.WeakHashMap<>();
	/** How long a chunk must have been there before its biomes are read. */
	static final long SETTLE_MS = 5_000L;

	/**
	 * The biome id ("minecraft:desert") at a block, from the biome data the client received with the chunk, or null if
	 * that chunk is not loaded.
	 *
	 * <p>Reads straight from the chunk's section rather than {@code level.getNoiseBiome}, which can fall back to
	 * "minecraft:plains" for chunks it fails to resolve and falsely rule out underground structures like ancient cities.
	 */
	static String biomeAt(Minecraft mc, int x, int y, int z) {
		ClientLevel level = mc.level;
		if (level == null) return null;
		int cx = x >> 4, cz = z >> 4;
		try {
			if (!level.hasChunk(cx, cz)) return null; // not received: unknown, never a guess
			LevelChunk chunk = level.getChunk(cx, cz);
			// A chunk's biomes are only trusted once it has been there a while. Your F3 showed deep_dark at
			// -15950, -34, 560, where the mod had read plains, which is what an empty chunk section holds before its
			// biomes are filled in. The mod read it too early and kept the answer; now a chunk is first left alone.
			long nowMs = System.currentTimeMillis();
			Long first = CHUNK_FIRST_SEEN.get(chunk);
			if (first == null) {
				CHUNK_FIRST_SEEN.put(chunk, nowMs);
				return null;
			}
			if (nowMs - first < SETTLE_MS) return null;
			LevelChunkSection[] secs = chunk.getSections();
			if (secs.length == 0) return null;
			// the game clamps the height to the chunk's sections, so does this
			int si = Math.max(0, Math.min(secs.length - 1, (y >> 4) - level.getMinSectionY()));
			LevelChunkSection sec = secs[si];
			if (sec == null) return null;
			if (!sectionProbed) {
				sectionProbed = true;
				for (Method m : sec.getClass().getMethods()) {
					Class<?>[] p = m.getParameterTypes();
					if (m.getName().equals("getNoiseBiome") && p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == int.class) {
						sectionBiome = m;
						break;
					}
				}
				TraceScoutClient.LOGGER.info("Trace Scout: seed mode reads biomes {}", sectionBiome != null ? "from chunk sections"
					: "through the level (no section biome method found)");
			}
			Object holder;
			if (sectionBiome != null) {
				// inside the section, in 4-block cells: 0..3 each way
				int qy = Math.max(level.getMinSectionY() * 4, Math.min((level.getMinSectionY() + secs.length) * 4 - 1, y >> 2));
				holder = sectionBiome.invoke(sec, (x >> 2) & 3, qy & 3, (z >> 2) & 3);
			} else {
				holder = levelBiome(level, x, y, z);
			}
			String name = biomeName(holder);
			// Plains away from you is not trusted. Your server sends the real biomes for the chunks around you
			// (F3 showed deep_dark in the ancient city) and plains for chunks further off: the log read plains at every
			// start, even after waiting, where earlier, nearer readings had dripstone caves and snowy plains. Plains is
			// also what an unfilled chunk holds. So plains counts only within 3 chunks of you; further off the spot is
			// "not known yet" and the start stays possible until you come closer. Other biomes are trusted anywhere.
			if ("minecraft:plains".equals(name) && mc.player != null) {
				int pcx = mc.player.getBlockX() >> 4, pcz = mc.player.getBlockZ() >> 4;
				if (Math.max(Math.abs(pcx - cx), Math.abs(pcz - cz)) > PLAINS_TRUST_CHUNKS) return null;
			}
			return name;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	/** How near (in chunks) a plains reading must be to count. */
	static final int PLAINS_TRUST_CHUNKS = 3;

	/** The old way (only used if the section has no biome method): the level's noise biome. */
	private static Object levelBiome(ClientLevel level, int x, int y, int z) throws ReflectiveOperationException {
		if (!biomeProbed) {
			biomeProbed = true;
			for (Method m : level.getClass().getMethods()) {
				Class<?>[] p = m.getParameterTypes();
				if (m.getName().equals("getNoiseBiome") && p.length == 3 && p[0] == int.class && p[1] == int.class && p[2] == int.class) {
					noiseBiome = m;
					break;
				}
			}
		}
		return noiseBiome == null ? null : noiseBiome.invoke(level, x >> 2, y >> 2, z >> 2);
	}

	/** "minecraft:desert" from a biome holder, by whichever way this version offers. */
	static String biomeName(Object holder) {
		if (holder == null) return null;
		Object n = call(holder, "getRegisteredName");
		if (n instanceof String s && s.contains(":") && !s.startsWith("[")) return s;
		Object key = call(holder, "unwrapKey");
		if (key instanceof java.util.Optional<?> o && o.isPresent()) key = o.get();
		if (key == null) return null;
		for (String m : new String[] {"identifier", "location"}) {
			Object id = call(key, m);
			if (id != null) return id.toString();
		}
		String s = key.toString(); // "ResourceKey[minecraft:worldgen/biome / minecraft:desert]"
		int i = s.lastIndexOf(" / ");
		return i < 0 ? null : s.substring(i + 3).replace("]", "").trim();
	}

	/** The top non-air block's height + 1 at a column, from the heights the client received, or Integer.MIN_VALUE. */
	static int surfaceY(Minecraft mc, int x, int z) {
		ClientLevel level = mc.level;
		if (level == null) return Integer.MIN_VALUE;
		if (!level.hasChunk(x >> 4, z >> 4)) return Integer.MIN_VALUE; // no height data for an unloaded chunk
		try {
			if (!heightProbed) {
				heightProbed = true;
				for (Method m : level.getClass().getMethods()) {
					Class<?>[] p = m.getParameterTypes();
					if (m.getName().equals("getHeight") && p.length == 3 && p[0].isEnum() && p[1] == int.class && p[2] == int.class) {
						for (Object c : p[0].getEnumConstants()) {
							if (((Enum<?>) c).name().equals("WORLD_SURFACE")) {
								heightMethod = m;
								surfaceType = c;
							}
						}
						if (heightMethod != null) break;
					}
				}
				if (heightMethod == null) TraceScoutClient.LOGGER.warn("Trace Scout: no getHeight(WORLD_SURFACE); seed mode uses sea level");
			}
			if (heightMethod == null) return 63;
			Object h = heightMethod.invoke(level, surfaceType, x, z);
			return h instanceof Integer i ? i : Integer.MIN_VALUE;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return Integer.MIN_VALUE;
		}
	}
}
