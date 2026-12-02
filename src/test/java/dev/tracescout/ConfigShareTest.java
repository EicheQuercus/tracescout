package dev.tracescout;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigShareTest {
	@Test
	void aPackRoundTripsWeightsToolsAndScoring() {
		Config a = new Config();
		a.weights.put("minecraft:chest", 9.5);
		a.weights.put("minecraft:beacon", 0.0);
		a.detectIce = false;
		a.suppressStructures = false;
		a.confidenceThreshold = 55;
		a.pointsFor100 = 80.0;
		a.typeCap = 30.0;
		a.pingConfidence = 70;
		a.memoryMinConfidence = 60;
		a.suppressionStrength = 0.25;
		a.dimNetherMult = 1.5;

		String pack = ConfigShare.export(a);
		assertTrue(ConfigShare.looksLikePack(pack));

		Config b = new Config();
		assertTrue(ConfigShare.importInto(b, pack));
		assertEquals(a.weights, b.weights, "all weights");
		assertEquals(9.5, b.weights.get("minecraft:chest"));
		assertEquals(0.0, b.weights.get("minecraft:beacon"));
		assertFalse(b.detectIce);
		assertFalse(b.suppressStructures);
		assertEquals(55, b.confidenceThreshold);
		assertEquals(80.0, b.pointsFor100, 0.0001);
		assertEquals(30.0, b.typeCap, 0.0001);
		assertEquals(70, b.pingConfidence);
		assertEquals(60, b.memoryMinConfidence);
		assertEquals(0.25, b.suppressionStrength, 0.0001);
		assertEquals(1.5, b.dimNetherMult, 0.0001);
	}

	@Test
	void unknownKeysAndToolsAreIgnored() {
		Config c = new Config();
		String pack = pack("""
				{"v":1,
				 "w":{"bad key with spaces":5.0,"minecraft:chest":3.25},
				 "t":{"no_such_tool":true,"ice":false},
				 "s":{"threshold":45,"bogus":9}}
				""");
		assertTrue(ConfigShare.importInto(c, pack));
		assertEquals(3.25, c.weights.get("minecraft:chest"));
		assertFalse(c.weights.containsKey("bad key with spaces"));
		assertFalse(c.detectIce);
		assertEquals(45, c.confidenceThreshold);
	}

	@Test
	void outOfRangeValuesAreClamped() {
		Config c = new Config();
		String pack = pack("""
				{"v":1,
				 "w":{"minecraft:chest":1000.0,"minecraft:beacon":-5.0,"minecraft:sign":12.5},
				 "s":{"threshold":500,"for100":0.01,"cap":-1,"ping":-3,"memory":999,"keep":7.0,"nether":0.1}}
				""");
		assertTrue(ConfigShare.importInto(c, pack));
		assertEquals(100.0, c.weights.get("minecraft:chest"));
		assertEquals(0.0, c.weights.get("minecraft:beacon"));
		assertEquals(12.5, c.weights.get("minecraft:sign"));
		assertEquals(100, c.confidenceThreshold);
		assertEquals(1.0, c.pointsFor100, 0.0001);
		assertEquals(0.0, c.typeCap, 0.0001);
		assertEquals(0, c.pingConfidence);
		assertEquals(100, c.memoryMinConfidence);
		assertEquals(1.0, c.suppressionStrength, 0.0001);
		assertEquals(0.5, c.dimNetherMult, 0.0001);
	}

	@Test
	void corruptInputNeverTouchesTheSettings() {
		Config c = new Config();
		Map<String, Double> before = new LinkedHashMap<>(c.weights);
		int threshold = c.confidenceThreshold;
		for (String bad : new String[] {null, "", "hello", "TS7:", "TS7:!!!not base64!!!",
				"TS7:" + Base64.getEncoder().encodeToString("junk".getBytes(StandardCharsets.UTF_8)),
				"TS7:" + gzipBase64("[]"),
				"TS7:" + gzipBase64("not json")}) {
			assertFalse(ConfigShare.importInto(c, bad), "should reject: " + bad);
		}
		assertEquals(before, c.weights);
		assertEquals(threshold, c.confidenceThreshold);
	}

	@Test
	void oversizedGzipPayloadIsRejected() {
		Config c = new Config();
		String huge = "{\"v\":1,\"pad\":\"" + "a".repeat(300_000) + "\"}";
		assertFalse(ConfigShare.importInto(c, pack(huge)));
	}

	@Test
	void transientFollowToolIsNeverExportedOrImported() {
		Config a = new Config();
		a.followTrail = true;
		String exported = ConfigShare.export(a);
		Config b = new Config();
		b.followTrail = false;
		assertTrue(ConfigShare.importInto(b, exported));
		assertFalse(b.followTrail, "export/import must never enable transient Baritone trail-following");
		// Even a hand-crafted pack containing "follow": true must ignore it without side effects
		assertFalse(ConfigShare.importInto(b, pack("{\"v\":1,\"t\":{\"follow\":true}}")));
		assertFalse(b.followTrail);
	}

	private static String pack(String json) {
		return ConfigShare.PREFIX + gzipBase64(json);
	}

	private static String gzipBase64(String text) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (GZIPOutputStream g = new GZIPOutputStream(out)) {
				g.write(text.getBytes(StandardCharsets.UTF_8));
			}
			return Base64.getEncoder().encodeToString(out.toByteArray());
		} catch (Exception e) {
			throw new RuntimeException(e);
		}
	}
}
