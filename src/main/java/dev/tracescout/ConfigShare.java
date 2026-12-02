package dev.tracescout;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Shareable "packs" of the settings that decide how areas are scored: the signal weights, the tool
 * switches and the sensitivity settings. A pack is one short line, {@code TS7:} plus Base64 of a
 * GZIPped JSON object, so it can be pasted in chat.
 *
 * <p>Importing never trusts the string: every key and value is checked and clamped, unknown parts are
 * ignored, and a broken pack leaves the settings exactly as they were.
 */
public final class ConfigShare {
	public static final String PREFIX = "TS7:";
	private static final Gson GSON = new Gson();

	private ConfigShare() {}

	/** The pack string for these weights, tool switches and sensitivity settings. */
	public static String export(Config c) {
		JsonObject root = new JsonObject();
		root.addProperty("v", 1);
		JsonObject w = new JsonObject();
		if (c.weights != null) {
			for (Map.Entry<String, Double> e : c.weights.entrySet()) {
				if (e.getKey() != null && e.getValue() != null) w.addProperty(e.getKey(), e.getValue());
			}
		}
		root.add("w", w);
		JsonObject t = new JsonObject();
		for (Tools.Tool tool : Tools.all()) {
			if (tool.id().equals("follow")) continue; // transient session-only Baritone toggle: never export or trigger on import
			t.addProperty(tool.id(), tool.getter().test(c));
		}
		root.add("t", t);
		JsonObject s = new JsonObject();
		s.addProperty("threshold", c.confidenceThreshold);
		s.addProperty("for100", c.pointsFor100);
		s.addProperty("cap", c.typeCap);
		s.addProperty("ping", c.pingConfidence);
		s.addProperty("memory", c.memoryMinConfidence);
		s.addProperty("keep", c.suppressionStrength);
		s.addProperty("nether", c.dimNetherMult);
		root.add("s", s);
		String encoded = gzipBase64(GSON.toJson(root));
		return encoded == null ? null : PREFIX + encoded;
	}

	/** True when the text starts like a pack (not a guarantee it parses). */
	public static boolean looksLikePack(String s) {
		return s != null && s.trim().startsWith(PREFIX);
	}

	/**
	 * Applies a pack to {@code c} (the active settings). Every value is checked and clamped and unknown
	 * parts are ignored. Returns true if anything was applied.
	 */
	public static boolean importInto(Config c, String pack) {
		if (c == null || pack == null) return false;
		String json = gunzipBase64(pack.trim());
		if (json == null) return false;
		JsonObject root;
		try {
			JsonElement el = JsonParser.parseString(json);
			if (el == null || !el.isJsonObject()) return false;
			root = el.getAsJsonObject();
		} catch (RuntimeException e) {
			return false;
		}
		boolean applied = false;
		applied |= importWeights(c, root);
		applied |= importTools(c, root);
		applied |= importScoring(c, root);
		return applied;
	}

	// ---------------------------------------------------------------- import parts

	private static boolean importWeights(Config c, JsonObject root) {
		JsonObject w = member(root, "w");
		if (w == null) return false;
		Map<String, Double> m = c.weights != null ? new LinkedHashMap<>(c.weights) : Config.defaultWeights();
		boolean any = false;
		for (Map.Entry<String, JsonElement> e : w.entrySet()) {
			if (!isKey(e.getKey())) continue;
			Double v = number(e.getValue());
			if (v == null) continue;
			m.put(e.getKey(), Math.max(0.0, Math.min(100.0, v)));
			any = true;
		}
		if (!any) return false;
		c.weights = m;
		return true;
	}

	private static boolean importTools(Config c, JsonObject root) {
		JsonObject t = member(root, "t");
		if (t == null) return false;
		boolean any = false;
		for (Map.Entry<String, JsonElement> e : t.entrySet()) {
			if (e.getKey().equals("follow")) continue; // transient session-only Baritone toggle: never trigger on import
			Tools.Tool tool = Tools.byId(e.getKey());
			if (tool == null) continue;
			if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isBoolean()) continue;
			tool.setter().accept(c, e.getValue().getAsBoolean());
			any = true;
		}
		return any;
	}

	private static boolean importScoring(Config c, JsonObject root) {
		JsonObject s = member(root, "s");
		if (s == null) return false;
		boolean any = false;
		Integer threshold = intMember(s, "threshold", 0, 100);
		if (threshold != null) {
			c.confidenceThreshold = threshold;
			any = true;
		}
		Double for100 = doubleMember(s, "for100", 1.0, 1000.0);
		if (for100 != null) {
			c.pointsFor100 = for100;
			any = true;
		}
		Double cap = doubleMember(s, "cap", 0.0, 100.0);
		if (cap != null) {
			c.typeCap = cap;
			any = true;
		}
		Integer ping = intMember(s, "ping", 0, 100);
		if (ping != null) {
			c.pingConfidence = ping;
			any = true;
		}
		Integer memory = intMember(s, "memory", 0, 100);
		if (memory != null) {
			c.memoryMinConfidence = memory;
			any = true;
		}
		Double keep = doubleMember(s, "keep", 0.0, 1.0);
		if (keep != null) {
			c.suppressionStrength = keep;
			any = true;
		}
		Double nether = doubleMember(s, "nether", 0.5, 2.0);
		if (nether != null) {
			c.dimNetherMult = nether;
			any = true;
		}
		return any;
	}

	// ---------------------------------------------------------------- small helpers

	private static boolean isKey(String key) {
		if (key == null || key.isEmpty() || key.length() > 128) return false;
		for (int i = 0; i < key.length(); i++) {
			char ch = key.charAt(i);
			if (Character.isWhitespace(ch) || Character.isISOControl(ch)) return false;
		}
		return true;
	}

	private static JsonObject member(JsonObject root, String name) {
		JsonElement el = root.get(name);
		return el != null && el.isJsonObject() ? el.getAsJsonObject() : null;
	}

	private static Double number(JsonElement el) {
		if (el == null || !el.isJsonPrimitive()) return null;
		var p = el.getAsJsonPrimitive();
		if (!p.isNumber()) return null;
		double v = p.getAsDouble();
		return Double.isNaN(v) || Double.isInfinite(v) ? null : v;
	}

	private static Integer intMember(JsonObject o, String name, int lo, int hi) {
		Double d = number(o.get(name));
		if (d == null) return null;
		return (int) Math.round(Math.max(lo, Math.min(hi, d)));
	}

	private static Double doubleMember(JsonObject o, String name, double lo, double hi) {
		Double d = number(o.get(name));
		if (d == null) return null;
		return Math.max(lo, Math.min(hi, d));
	}

	private static String gzipBase64(String text) {
		try {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			try (GZIPOutputStream g = new GZIPOutputStream(out)) {
				g.write(text.getBytes(StandardCharsets.UTF_8));
			}
			return Base64.getEncoder().encodeToString(out.toByteArray());
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	/** Hard cap on decompressed pack JSON (a normal pack is a few KB; blocks gzip bombs). */
	private static final int MAX_JSON_BYTES = 256 * 1024;

	private static String gunzipBase64(String packed) {
		if (!packed.startsWith(PREFIX)) return null;
		byte[] raw;
		try {
			raw = Base64.getDecoder().decode(packed.substring(PREFIX.length()));
		} catch (IllegalArgumentException e) {
			return null;
		}
		try (GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(raw))) {
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buf = new byte[4096];
			int total = 0, n;
			while ((n = g.read(buf)) >= 0) {
				total += n;
				if (total > MAX_JSON_BYTES) return null;
				out.write(buf, 0, n);
			}
			return out.toString(StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}
}
