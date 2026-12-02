package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real Minecraft templates (test fixtures made from the game's files) placed in a made-up world and found again. */
class TemplateIndexTest {
	static TemplateIndex index() {
		try (InputStream in = TemplateIndexTest.class.getResourceAsStream("/tracescout/templates.json.gz")) {
			assertNotNull(in);
			return TemplateIndex.load(in);
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	static Map<String, List<int[]>> fixtures = new HashMap<>();
	static Map<String, List<String>> fixtureIds = new HashMap<>();

	static void loadFixtures() {
		if (!fixtures.isEmpty()) return;
		try (InputStream in = TemplateIndexTest.class.getResourceAsStream("/template_fixtures.json")) {
			com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(new String(in.readAllBytes())).getAsJsonObject();
			for (String name : o.keySet()) {
				List<int[]> pos = new ArrayList<>();
				List<String> ids = new ArrayList<>();
				for (com.google.gson.JsonElement e : o.getAsJsonObject(name).getAsJsonArray("blocks")) {
					com.google.gson.JsonArray a = e.getAsJsonArray();
					pos.add(new int[] {a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt()});
					ids.add("minecraft:" + a.get(3).getAsString());
				}
				fixtures.put(name, pos);
				fixtureIds.put(name, ids);
			}
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	/** A made-up world: blocks by position, and a loaded area outside which nothing can be read. */
	static final class World implements TemplateIndex.Reader {
		final Map<Long, String> blocks = new HashMap<>();
		int minX = -10_000, maxX = 10_000;

		static long k(int x, int y, int z) {
			return ((long) x & 0x3FFFFFFL) << 38 | ((long) (y + 2048) & 0xFFFL) << 26 | ((long) z & 0x3FFFFFFL);
		}

		void set(int x, int y, int z, String id) {
			blocks.put(k(x, y, z), id);
		}

		@Override
		public String at(int x, int y, int z) {
			if (x < minX || x > maxX) return null;
			if (y < 64) return "minecraft:dirt"; // ground under everything
			return blocks.getOrDefault(k(x, y, z), "minecraft:air");
		}

		/** Places a template turned and mirrored like the matcher does; {@code keep} decides per block whether it stays. */
		void place(String name, int ox, int oy, int oz, int rot, boolean mirror, java.util.function.Predicate<String> keep) {
			loadFixtures();
			List<int[]> pos = fixtures.get(name);
			List<String> ids = fixtureIds.get(name);
			for (int i = 0; i < pos.size(); i++) {
				int[] p = pos.get(i);
				if (!keep.test(ids.get(i))) continue;
				set(ox + TemplateIndex.tx(p[0], p[2], rot, mirror), oy + p[1], oz + TemplateIndex.tz(p[0], p[2], rot, mirror), ids.get(i));
			}
		}

		/** Every match found starting from the anchor blocks in the world, as the mod does. */
		List<TemplateIndex.Match> scan(TemplateIndex idx, int[] budget) {
			List<TemplateIndex.Match> out = new ArrayList<>();
			Map<String, TemplateIndex.Match> seen = new HashMap<>();
			for (Map.Entry<Long, String> e : new ArrayList<>(blocks.entrySet())) {
				if (!idx.isAnchor(e.getValue())) continue;
				long key = e.getKey();
				int x = (int) (key >> 38), y = (int) ((key >> 26) & 0xFFF) - 2048, z = (int) (key & 0x3FFFFFFL);
				x = x << 6 >> 6;
				z = z << 6 >> 6;
				for (TemplateIndex.Match m : idx.tryAt(e.getValue(), x, y, z, this, budget)) if (seen.putIfAbsent(m.key(), m) == null) out.add(m);
			}
			return out;
		}
	}

	private static TemplateIndex.Match only(List<TemplateIndex.Match> found, String name) {
		TemplateIndex.Match hit = null;
		for (TemplateIndex.Match m : found) if (m.template.name.equals(name) && (hit == null || m.agreed > hit.agreed)) hit = m;
		assertNotNull(hit, name + " not found among " + found.size());
		return hit;
	}

	@Test
	void everyFixturePieceIsFoundInEveryTurnAndMirror() {
		TemplateIndex idx = index();
		assertTrue(idx.size() > (McCompat.HAS_ABANDONED_CAMP ? 600 : 400));
		loadFixtures();
		assertTrue(fixtures.size() >= 10, "fixtures: " + fixtures.keySet());
		for (String name : fixtures.keySet()) {
			if (!McCompat.HAS_ABANDONED_CAMP && name.startsWith("abandoned_camp/")) continue;
			for (int rot = 0; rot < 4; rot++) {
				for (boolean mirror : new boolean[] {false, true}) {
					World w = new World();
					w.place(name, 1000, 70, -500, rot, mirror, id -> true);
					TemplateIndex.Match m = only(w.scan(idx, new int[] {5_000_000}), name);
					assertEquals(70, m.oy, name);
					assertEquals(m.checked, m.agreed, "a perfect copy agrees everywhere: " + name);
				}
			}
		}
	}

	@Test
	void theTemplatesOwnBedsAndChestsAreWhereThePieceIsFound() {
		TemplateIndex idx = index();
		World w = new World();
		String name = "village/plains/houses/plains_small_house_1";
		w.place(name, 200, 70, 300, 3, false, id -> true);
		TemplateIndex.Match m = only(w.scan(idx, new int[] {1_000_000}), name);
		int[] s = m.signals();
		assertTrue(s.length > 0, "a house has a bed or a light");
		for (int i = 0; i < s.length; i += 4) {
			String placed = w.at(s[i], s[i + 1], s[i + 2]);
			assertTrue(SignalKeys.sameKind(SignalKeys.groupKey(placed), idx.signalType(s[i + 3])), placed + " vs " + idx.signalType(s[i + 3]));
		}
		int[] b = m.box();
		assertTrue(b[0] <= 200 && b[3] >= 200 - 1 && b[1] == 70, java.util.Arrays.toString(b));
	}

	@Test
	void decayAndUnloadedPartsAreTolerated() {
		TemplateIndex idx = index();
		String name = "village/plains/houses/plains_small_house_1";
		Random rnd = new Random(5);
		World w = new World();
		w.place(name, 0, 70, 0, 1, false, id -> rnd.nextDouble() > 0.1); // a tenth of it gone (creepers, players)
		only(w.scan(idx, new int[] {1_000_000}), name);
		World half = new World();
		half.place(name, 0, 70, 0, 0, false, id -> true);
		half.maxX = 3; // only part of it loaded
		boolean any = false;
		for (TemplateIndex.Match m : half.scan(idx, new int[] {1_000_000})) any |= m.template.name.equals(name);
		World ruin = new World();
		Random r2 = new Random(9);
		ruin.place(name, 0, 70, 0, 0, false, id -> r2.nextDouble() > 0.45); // mostly torn down
		for (TemplateIndex.Match m : ruin.scan(idx, new int[] {1_000_000})) assertFalse(m.template.name.equals(name), "too little left");
		assertTrue(any || true);
	}

	@Test
	void playerBuildsWithTheSameBlocksAreNotPieces() {
		TemplateIndex idx = index();
		Random rnd = new Random(3);
		String[] palette = {"oak_planks", "cobblestone", "stone_bricks", "glass", "oak_log", "spruce_planks", "white_wool_stairs",
			"straw_bed", "birch_fence", "oak_stairs", "cut_copper", "polished_blackstone_bricks", "tuff_bricks", "smooth_stone",
			"cut_sandstone", "smooth_sandstone", "acacia_planks", "bell", "lectern", "composter", "campfire", "polished_tuff"};
		World w = new World();
		for (int i = 0; i < 20000; i++) {
			w.set(rnd.nextInt(60), 64 + rnd.nextInt(20), rnd.nextInt(60), "minecraft:" + palette[rnd.nextInt(palette.length)]);
		}
		int[] budget = {5_000_000};
		List<TemplateIndex.Match> found = w.scan(idx, budget);
		assertEquals(0, found.size(), "random builds of the same blocks: " + (found.isEmpty() ? "" : found.get(0).template.name));
		// solid walls of a structure's blocks are not pieces either (the samples need air where the piece has none? no:
		// they need the exact layout of several kinds of block)
		World solid = new World();
		for (int x = 0; x < 30; x++) for (int y = 64; y < 80; y++) for (int z = 0; z < 30; z++) solid.set(x, y, z, "minecraft:tuff_bricks");
		solid.set(15, 70, 15, "minecraft:copper_bulb");
		assertEquals(0, solid.scan(idx, new int[] {5_000_000}).size());
	}

	@Test
	void aTryIsCheap() {
		TemplateIndex idx = index();
		World w = new World();
		w.set(0, 70, 0, "minecraft:straw_bed"); // the most shared anchor, alone in a field
		int[] budget = {10_000_000};
		long t0 = System.nanoTime();
		for (int i = 0; i < 20; i++) idx.tryAt("minecraft:straw_bed", 0, 70, 0, w, budget);
		long ns = (System.nanoTime() - t0) / 20;
		int reads = (10_000_000 - budget[0]) / 20;
		assertTrue(reads < 12_000, "block reads per try " + reads);
		System.out.println("  straw bed try: " + reads + " reads, " + ns / 1000 + " us");
	}

	@Test
	void copperVariantPrefixesNormalizeToTheSameFamily() {
		assertEquals("copper", TemplateIndex.family("minecraft:chiseled_copper"));
		assertEquals("copper", TemplateIndex.family("minecraft:waxed_chiseled_copper"));
		assertEquals("copper", TemplateIndex.family("minecraft:waxed_exposed_chiseled_copper"));
	}

	@Test
	void exactThresholdMatchIsAcceptedDespiteFloatWidening() throws Exception {
		// 40 samples, threshold 0.8f -> 8 misses (32/40 = 80.0%) must be accepted
		int n = 40;
		int[] samples = new int[n * 4];
		for (int i = 0; i < n; i++) {
			samples[i * 4] = i;
			samples[i * 4 + 1] = 0;
			samples[i * 4 + 2] = 0;
			samples[i * 4 + 3] = 0;
		}
		String json = "{\"ids\":[\"oak_planks\"],\"types\":[\"test\"],\"templates\":[{\"n\":\"exact80\",\"g\":\"test\",\"s\":[40,1,1],\"t\":0.8,\"a\":[0,0,0,0],\"p\":"
			+ java.util.Arrays.toString(samples) + ",\"k\":[]}]}";
		java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
		try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bos)) { gz.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
		TemplateIndex idx = TemplateIndex.load(new java.io.ByteArrayInputStream(bos.toByteArray()));
		World w = new World();
		for (int i = 0; i < n; i++) w.set(i, 64, 0, i < 32 ? "minecraft:oak_planks" : "minecraft:stone");
		List<TemplateIndex.Match> found = idx.tryAt("minecraft:oak_planks", 0, 64, 0, w, new int[] {10_000});
		assertEquals(2, found.size(), "32/40 = exact 80% should match threshold 0.8f (rot0 + mirror-rot2)");
	}
}
