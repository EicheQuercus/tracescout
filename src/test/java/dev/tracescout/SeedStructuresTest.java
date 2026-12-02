package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeedStructuresTest {
	/**
	 * Structure chunks from cubiomes (an independent C implementation of Minecraft's placement), as "seed set cx cz".
	 * A sample of 4,832 positions over 6 seeds that all matched when this was written. For nether_complexes only
	 * bastions are listed (cubiomes reports a bastion where the weighted pick chooses one).
	 */
	private static final String[] CUBIOMES = {
		"-1 ancient_cities -11 36",
		"-1 ancient_cities 73 -65",
		"-1 buried_treasures -9 -40",
		"-1 desert_pyramids -49 -56",
		"-1 igloos -10 17",
		"-1 igloos 51 19",
		"-1 jungle_temples 18 -53",
		"-1 mineshafts -50 -56",
		"-1 nether_complexes -18 31",
		"-1 ocean_monuments -82 107",
		"-1 ocean_ruins -32 24",
		"-1 pillager_outposts 110 -85",
		"-1 ruined_portals 5 -57",
		"-1 shipwrecks 28 -21",
		"-1 swamp_huts -86 80",
		"-1 trail_ruins -55 14",
		"-1 trail_ruins 93 86",
		"-1 trial_chambers 6 44",
		"-1 villages 18 53",
		"-1 woodland_mansions 103 -29",
		"-4172144997902289642 ancient_cities -48 -68",
		"-4172144997902289642 buried_treasures -18 17",
		"-4172144997902289642 buried_treasures 12 40",
		"-4172144997902289642 desert_pyramids -32 13",
		"-4172144997902289642 desert_pyramids 9 14",
		"-4172144997902289642 igloos 5 52",
		"-4172144997902289642 jungle_temples 119 -77",
		"-4172144997902289642 mineshafts -32 7",
		"-4172144997902289642 mineshafts 52 21",
		"-4172144997902289642 ocean_monuments -20 79",
		"-4172144997902289642 ocean_monuments 78 -51",
		"-4172144997902289642 ocean_ruins 41 -52",
		"-4172144997902289642 ruined_portals -29 3",
		"-4172144997902289642 shipwrecks -13 -53",
		"-4172144997902289642 shipwrecks 7 -61",
		"-4172144997902289642 swamp_huts 15 100",
		"-4172144997902289642 trail_ruins 1 -77",
		"-4172144997902289642 trial_chambers -66 120",
		"-4172144997902289642 villages -20 7",
		"-4172144997902289642 villages 8 22",
		"-4172144997902289642 woodland_mansions 21 261",
		"0 ancient_cities 25 -61",
		"0 buried_treasures -32 25",
		"0 buried_treasures 37 13",
		"0 desert_pyramids 23 77",
		"0 igloos 103 18",
		"0 jungle_temples -76 -87",
		"0 mineshafts -13 27",
		"0 mineshafts 50 -10",
		"0 ocean_monuments -41 -13",
		"0 ocean_monuments 86 -12",
		"0 ocean_ruins 5 23",
		"0 ruined_portals 0 48",
		"0 shipwrecks -55 7",
		"0 swamp_huts -27 69",
		"0 swamp_huts 77 35",
		"0 trail_ruins 35 -96",
		"0 trial_chambers 120 16",
		"0 villages -87 50",
		"0 woodland_mansions -199 -229",
		"0 woodland_mansions 95 -128",
		"1 ancient_cities 60 38",
		"1 buried_treasures -9 -40",
		"1 desert_pyramids -26 -76",
		"1 desert_pyramids 76 -62",
		"1 igloos 48 -73",
		"1 jungle_temples 112 10",
		"1 mineshafts -41 -28",
		"1 mineshafts 48 58",
		"1 nether_complexes 97 42",
		"1 ocean_monuments 51 -17",
		"1 ocean_ruins 30 49",
		"1 ruined_portals -16 -36",
		"1 ruined_portals 91 -107",
		"1 shipwrecks 63 91",
		"1 swamp_huts 17 47",
		"1 trail_ruins -94 -17",
		"1 trial_chambers -60 37",
		"1 villages -11 -28",
		"1 villages 71 -18",
		"1 woodland_mansions 24 -119",
		"123456789 ancient_cities 2 49",
		"123456789 buried_treasures -3 -35",
		"123456789 buried_treasures 4 0",
		"123456789 desert_pyramids 21 -84",
		"123456789 igloos 101 119",
		"123456789 jungle_temples -60 44",
		"123456789 mineshafts -16 -19",
		"123456789 mineshafts 16 35",
		"123456789 nether_complexes 54 34",
		"123456789 ocean_monuments 45 83",
		"123456789 ocean_ruins 25 -14",
		"123456789 ruined_portals -36 -75",
		"123456789 shipwrecks -13 -30",
		"123456789 shipwrecks 73 8",
		"123456789 swamp_huts 33 19",
		"123456789 trail_ruins 112 -94",
		"123456789 trial_chambers -61 18",
		"123456789 villages -22 -22",
		"123456789 villages 89 77",
		"123456789 woodland_mansions 266 4",
		"8675309 ancient_cities 34 2",
		"8675309 buried_treasures -31 -38",
		"8675309 buried_treasures 7 4",
		"8675309 desert_pyramids 46 82",
		"8675309 igloos 21 98",
		"8675309 jungle_temples -85 34",
		"8675309 mineshafts -23 -54",
		"8675309 mineshafts 18 11",
		"8675309 nether_complexes -53 -44",
		"8675309 ocean_monuments -91 76",
		"8675309 ocean_ruins -40 -12",
		"8675309 pillager_outposts -43 51",
		"8675309 ruined_portals 139 -80",
		"8675309 shipwrecks 14 -66",
		"8675309 swamp_huts -62 81",
		"8675309 trail_ruins -22 126",
		"8675309 trail_ruins 80 46",
		"8675309 trial_chambers 46 -53",
		"8675309 villages 110 77",
		"8675309 woodland_mansions -53 -47",
	};

	static SeedStructures bundled() {
		try (InputStream in = SeedStructuresTest.class.getResourceAsStream("/tracescout/worldgen.json")) {
			assertNotNull(in, "bundled worldgen rules");
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			com.google.gson.JsonObject files = com.google.gson.JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("files");
			return SeedStructures.load(p -> files.has(p) ? files.get(p).getAsString() : null, "bundled " + McCompat.MC_TAG);
		} catch (java.io.IOException e) {
			throw new RuntimeException(e);
		}
	}

	@Test
	void placementMatchesCubiomes() {
		SeedStructures s = bundled();
		assertEquals(McCompat.EXPECTED_SEED_SETS, s.setCount(), "every random-spread set (strongholds are rings)");
		for (String line : CUBIOMES) {
			String[] p = line.split(" ");
			long seed = Long.parseLong(p[0]);
			String set = p[1];
			int cx = Integer.parseInt(p[2]), cz = Integer.parseInt(p[3]);
			SeedStructures.SetDef d = s.def(set);
			assertTrue(s.isPlacementChunk(d, seed, cx, cz), line);
			if (set.equals("nether_complexes")) assertEquals("bastion_remnant", s.orderOf(d, seed, cx, cz).get(0), line);
			if (set.equals("villages") || set.equals("mineshafts")) {
				boolean found = false;
				for (SeedStructures.Start st : s.starts(seed, "overworld", cx - 1, cz - 1, cx + 1, cz + 1)) {
					if (st.set().equals(set) && st.cx() == cx && st.cz() == cz) found = true;
				}
				assertTrue(found, "starts() lists " + line);
			}
		}
	}

	@Test
	void outpostsKeepAwayFromVillageCandidates() {
		SeedStructures s = bundled();
		SeedStructures.SetDef out = s.def("pillager_outposts");
		int kept = 0, dropped = 0;
		for (long seed = 1; seed <= 40; seed++) {
			for (SeedStructures.Start st : s.starts(seed, "overworld", -200, -200, 200, 200)) {
				if (!st.set().equals("pillager_outposts")) continue;
				kept++;
				assertFalse(s.otherSetNear("villages", seed, st.cx(), st.cz(), 10), "an outpost next to a village candidate");
			}
			for (int rx = -6; rx <= 6; rx++) for (int rz = -6; rz <= 6; rz++) {
				int[] c = s.candidateOf(out, seed, rx * out.spacing, rz * out.spacing);
				if (s.chance(out, seed, c[0], c[1]) && s.otherSetNear("villages", seed, c[0], c[1], 10)) dropped++;
			}
		}
		assertTrue(kept > 50 && dropped > 50, kept + " kept, " + dropped + " dropped");
	}

	@Test
	void ruinedPortalsNeverStartInTheEnd() {
		SeedStructures s = bundled();
		for (String dim : new String[] {"the_end", "minecraft:the_end"}) {
			for (SeedStructures.Start st : s.starts(0L, dim, -60, -60, 60, 60)) {
				assertFalse(st.set().equals("ruined_portals"), "ruined portals in " + dim + ": " + st);
			}
		}
		boolean inOverworld = false;
		for (SeedStructures.Start st : s.starts(0L, "overworld", -60, -60, 60, 60)) inOverworld |= st.set().equals("ruined_portals");
		assertTrue(inOverworld, "seed 0 has a ruined portal at 0,48 in the overworld");
	}

	@Test
	void biomesComeFromTheTags() {
		SeedStructures s = bundled();
		assertTrue(s.biomeAllows("village_desert", "minecraft:desert"));
		assertFalse(s.biomeAllows("village_desert", "minecraft:plains"));
		assertTrue(s.biomeAllows("village_plains", "plains"));
		assertTrue(s.biomeAllows("ancient_city", "minecraft:deep_dark"));
		assertFalse(s.biomeAllows("bastion_remnant", "minecraft:basalt_deltas"), "bastions skip basalt deltas");
		assertTrue(s.biomeAllows("fortress", "minecraft:basalt_deltas"));
		if (McCompat.HAS_ABANDONED_CAMP) assertTrue(s.biomeAllows("abandoned_camp_forest", "minecraft:forest"));
		assertTrue(s.biomeAllows("mineshaft_mesa", "minecraft:badlands"), "nested tag #is_badlands resolved");
		assertTrue(s.biomeAllows("ocean_ruin_cold", "minecraft:deep_cold_ocean"));
	}

	@Test
	void biomeSpotsFollowEachStructuresRule() {
		SeedStructures s = bundled();
		assertEquals(List.of(160, 320, 0, 1), toList(s.biomeSpot("village_plains", 10, 20)), "jigsaw: chunk corner, on the surface");
		assertEquals(List.of(160, 320, -27, 0), toList(s.biomeSpot("ancient_city", 10, 20)), "fixed depth");
		assertEquals(List.of(160, 320, -15, 1), toList(s.biomeSpot("trail_ruins", 10, 20)), "15 under the surface");
		assertEquals(167, s.biomeSpot("mineshaft", 10, 20)[0]);
		assertEquals(2, s.biomeSpot("igloo", 10, 20)[3], "single piece: on the surface");
	}

	@Test
	void seedsAreReadLikeMinecraftReadsThem() {
		assertEquals(Long.valueOf(123L), SeedStructures.parseSeed(" 123 "));
		assertEquals(Long.valueOf(-5L), SeedStructures.parseSeed("-5"));
		assertEquals(Long.valueOf("glacier".hashCode()), SeedStructures.parseSeed("glacier"));
		assertEquals(null, SeedStructures.parseSeed("  "));
	}

	@Test
	void everyPlaceableStructureHasAGroup() {
		SeedStructures s = bundled();
		Set<String> groups = new HashSet<>();
		for (String set : SeedStructures.SET_NAMES) {
			SeedStructures.SetDef d = s.def(set);
			if (d == null) continue;
			for (String st : d.structures) {
				String g = SeedStructures.groupOf(st);
				if (g != null) groups.add(g);
			}
		}
		java.util.Set<String> expected = new java.util.HashSet<>(SeedStructures.PLACEABLE);
		if (!McCompat.HAS_ABANDONED_CAMP) expected.remove("abandoned camp");
		assertEquals(expected, groups);
	}

	@Test
	void nonProjectedJigsawStructuresAreRecognisedAsJigsaw() {
		SeedStructures s = bundled();
		assertTrue(s.isJigsaw("ancient_city"));
		assertTrue(s.isJigsaw("trial_chambers"));
		assertTrue(s.isJigsaw("bastion_remnant"));
		assertTrue(s.isJigsaw("village_plains"));
		assertFalse(s.isJigsaw("mineshaft"));
		assertFalse(s.isJigsaw("fortress"));
	}

	@Test
	void caveBiomesCoverEveryCaveBiomeInBundledWorldgen() throws java.io.IOException {
		String text;
		try (var in = SeedStructuresTest.class.getClassLoader().getResourceAsStream("tracescout/worldgen.json")) {
			assertTrue(in != null);
			text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
		}
		java.util.regex.Matcher m = java.util.regex.Pattern.compile("minecraft:([a-z0-9_]+_caves|deep_dark)").matcher(text);
		Set<String> found = new HashSet<>();
		while (m.find()) found.add(m.group());
		assertFalse(found.isEmpty());
		for (String b : found) {
			assertTrue(SeedMode.CAVE_BIOMES.contains(b), "SeedMode.CAVE_BIOMES is missing " + b);
		}
	}

	@Test
	void noteBiomesDoesNotTriggerOnRetriesOfTheSameStart() {
		SeedMode.INSTANCE.resetBiomeTrust();
		try {
			// Retrying the exact same start 20 times must not count as 10 distinct starts
			for (int i = 0; i < 20; i++) {
				assertFalse(SeedMode.INSTANCE.noteBiomes("overworld|villages|0,0", "minecraft:plains"));
			}
		} finally {
			SeedMode.INSTANCE.resetBiomeTrust();
		}
	}

	private static List<Integer> toList(int[] a) {
		return java.util.Arrays.stream(a).boxed().toList();
	}
}
