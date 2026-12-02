package dev.tracescout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a filled map's markers from your game's own copy of it (the copy the server's map packets fill in so the map
 * can be drawn), for {@link MapMath}. Only what your game already shows is read.
 *
 * <p>Everything here goes through reflection, like {@link Labels}: if a Minecraft update renames one of these
 * methods, map banners quietly stop working (one warning in the log) instead of breaking the build.
 */
public final class MapReader {
	private MapReader() {}

	/** One marker: its type id (minecraft:frame, minecraft:banner_red...), its position bytes, and its name if any. */
	public record Deco(String type, int bx, int bz, String name) {}

	/** One map: an object that is the same for every copy of the map, its scale, and its markers. */
	public record View(Object identity, int scale, List<Deco> decos) {}

	private static boolean warned, broken;
	private static Method getSavedData;
	private static final Map<String, Method> CACHE = new HashMap<>();
	private static final Method NONE;
	private static final Pattern TYPE_ID = Pattern.compile("map_decoration_type / ([a-z0-9_.-]+:[a-z0-9_./-]+)");

	static {
		Method m = null;
		try {
			m = Object.class.getMethod("hashCode");
		} catch (NoSuchMethodException ignored) {
			// cannot happen
		}
		NONE = m;
	}

	/** The map an item stack shows (a filled map in a frame or in your hand), or null. */
	public static View read(Object stack, Object level) {
		if (stack == null || level == null || broken) return null;
		try {
			if (getSavedData == null && !resolve(stack, level)) return null;
			Object data = getSavedData.invoke(null, stack, level);
			if (data == null) return null; // a map your game has not received yet
			int scale = scaleOf(data);
			if (scale < 0) return null;
			List<Deco> out = new ArrayList<>();
			for (Object d : decorations(data)) {
				Deco deco = deco(d);
				if (deco != null) out.add(deco);
			}
			return new View(data, scale, out);
		} catch (ReflectiveOperationException | RuntimeException e) {
			fail("could not read a map", e);
			return null;
		}
	}

	/** The item an item frame holds (reflection, like the rest). */
	public static Object frameItem(Object frame) {
		return call(frame, "getItem");
	}

	private static boolean resolve(Object stack, Object level) {
		try {
			Class<?> mapItem = Class.forName("net.minecraft.world.item.MapItem", false, stack.getClass().getClassLoader());
			for (Method m : mapItem.getMethods()) {
				if (!m.getName().equals("getSavedData") || m.getParameterCount() != 2 || !java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
				Class<?>[] p = m.getParameterTypes();
				if (p[0].isInstance(stack) && p[1].isInstance(level)) {
					getSavedData = m;
					return true;
				}
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			fail("could not find how maps are read on this version", e);
			return false;
		}
		fail("could not find how maps are read on this version", null);
		return false;
	}

	private static int scaleOf(Object data) throws ReflectiveOperationException {
		try {
			Field f = data.getClass().getField("scale");
			return ((Number) f.get(data)).intValue();
		} catch (NoSuchFieldException e) {
			Object v = call(data, "scale");
			if (v == null) v = call(data, "getScale");
			if (v instanceof Number n) return n.intValue();
			fail("could not read a map's scale", null);
			return -1;
		}
	}

	private static Iterable<?> decorations(Object data) throws ReflectiveOperationException {
		Object v = call(data, "getDecorations");
		if (v instanceof Iterable<?> it) return it;
		try {
			Field f = data.getClass().getDeclaredField("decorations");
			f.setAccessible(true);
			Object m = f.get(data);
			if (m instanceof Map<?, ?> map) return map.values();
			if (m instanceof Collection<?> c) return c;
		} catch (NoSuchFieldException ignored) {
			// fall through
		}
		fail("could not read a map's markers", null);
		return List.of();
	}

	private static Deco deco(Object d) {
		if (d == null) return null;
		Object x = call(d, "x"), z = call(d, "y"); // markers keep Z in their "y"
		if (x == null) x = call(d, "getX");
		if (z == null) z = call(d, "getY");
		String type = typeId(call(d, "type"));
		if (type == null) type = typeId(call(d, "getType"));
		if (type == null) type = match(String.valueOf(d));
		if (!(x instanceof Number nx) || !(z instanceof Number nz) || type == null) return null;
		return new Deco(type, nx.intValue(), nz.intValue(), nameOf(d));
	}

	/** Registry id of a marker type from its holder: getRegisteredName() when there, else read from its description. */
	private static String typeId(Object holder) {
		if (holder == null) return null;
		Object n = call(holder, "getRegisteredName");
		if (n instanceof String s && s.contains(":")) return s;
		return match(String.valueOf(holder));
	}

	private static String match(String text) {
		Matcher m = TYPE_ID.matcher(text);
		return m.find() ? m.group(1) : null;
	}

	private static String nameOf(Object d) {
		Object n = call(d, "name");
		if (n == null) n = call(d, "getName");
		if (n instanceof Optional<?> o) n = o.orElse(null);
		if (n == null) return null;
		Object s = call(n, "getString");
		String text = s instanceof String str ? str : String.valueOf(n);
		text = text.replaceAll("§.", "").trim();
		return text.isEmpty() ? null : text.length() > 40 ? text.substring(0, 40) : text;
	}

	private static Object call(Object o, String name) {
		if (o == null) return null;
		String key = o.getClass().getName() + "#" + name;
		Method m = CACHE.get(key);
		if (m == null) {
			try {
				m = o.getClass().getMethod(name);
			} catch (NoSuchMethodException e) {
				m = NONE;
			}
			CACHE.put(key, m);
		}
		if (m == NONE) return null;
		try {
			return m.invoke(o);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	private static void fail(String what, Throwable e) {
		broken = true;
		if (!warned) {
			warned = true;
			if (e != null) TraceScoutClient.LOGGER.warn("Trace Scout map banners: " + what + " (API changed?)", e);
			else TraceScoutClient.LOGGER.warn("Trace Scout map banners: " + what + " (API changed?)");
		}
	}

	/** False once the map reader could not be set up on this version. */
	public static boolean working() {
		return !broken;
	}
}
