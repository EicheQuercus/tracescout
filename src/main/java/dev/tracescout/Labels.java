package dev.tracescout;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;

import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Small reflection-based readers (sign text, tab list names, "is this mob tamed/leashed", field of view, world spawn).
 * They use reflection on purpose: if Minecraft renames one of these methods, the feature quietly stops working
 * instead of breaking the whole build, and the mod logs a single warning. Looked-up methods are cached, so calling
 * them for hundreds of entities is cheap.
 */
public final class Labels {
	private static boolean warnedSign, warnedNames;
	private static final Method NONE;
	private static final Map<String, Method> CACHE = new HashMap<>();

	static {
		Method m = null;
		try {
			m = Object.class.getMethod("hashCode"); // placeholder meaning "looked up, not found"
		} catch (NoSuchMethodException ignored) {
			// cannot happen
		}
		NONE = m;
	}

	private Labels() {}

	/** Finds a public no-argument method once and remembers the answer (including "not there"). */
	private static Method method(Class<?> c, String name) {
		String key = c.getName() + "#" + name;
		Method m = CACHE.get(key);
		if (m == null) {
			try {
				m = c.getMethod(name);
			} catch (NoSuchMethodException e) {
				m = NONE;
			}
			CACHE.put(key, m);
		}
		return m == NONE ? null : m;
	}

	private static Object call(Object o, String name) {
		if (o == null) return null;
		Method m = method(o.getClass(), name);
		if (m == null) return null;
		try {
			return m.invoke(o);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	/** All text on both sides of a sign, lower case, lines joined with spaces. Empty if unreadable. */
	public static String signText(Object signEntity) {
		if (signEntity == null) return "";
		java.util.List<Object> sides = new java.util.ArrayList<>(2);
		// 26.2: getFrontText() / getBackText()
		Object front = call(signEntity, "getFrontText");
		if (front != null) {
			sides.add(front);
			Object back = call(signEntity, "getBackText");
			if (back != null) sides.add(back);
		} else {
			// 26.3: getText(SignTextSlot) with SignTextSlot.FRONT / BACK
			try {
				Class<?> slotType = Class.forName("net.minecraft.world.level.block.entity.SignTextSlot");
				Method getText = signEntity.getClass().getMethod("getText", slotType);
				Object[] slots = slotType.getEnumConstants();
				if (slots != null) {
					for (Object slot : slots) {
						Object text = getText.invoke(signEntity, slot);
						if (text != null) sides.add(text);
					}
				}
			} catch (ReflectiveOperationException | RuntimeException e) {
				warnSign();
				return "";
			}
		}
		if (sides.isEmpty()) {
			warnSign();
			return "";
		}
		StringBuilder sb = new StringBuilder();
		for (Object text : sides) {
			Object msgs;
			try {
				Method m = text.getClass().getMethod("getMessages", boolean.class);
				msgs = m.invoke(text, false);
			} catch (NoSuchMethodException e) {
				msgs = call(text, "getMessages");
			} catch (ReflectiveOperationException | RuntimeException e) {
				warnSign();
				return "";
			}
			if (msgs instanceof Object[] arr) {
				for (Object o : arr) {
					if (o instanceof Component c) sb.append(c.getString()).append(' ');
				}
			} else if (msgs instanceof Iterable<?> it) {
				for (Object o : it) {
					if (o instanceof Component c) sb.append(c.getString()).append(' ');
				}
			}
		}
		return sb.toString().toLowerCase(Locale.ROOT).trim();
	}

	private static void warnSign() {
		if (!warnedSign) {
			warnedSign = true;
			TraceScoutClient.LOGGER.warn("Could not read sign text (API changed?); sign text matching disabled");
		}
	}

	/** Names of everyone on the server's tab list (lower case). Empty if it cannot be read. */
	public static Set<String> onlineNames(Minecraft mc) {
		Set<String> out = new HashSet<>();
		for (String n : onlineNamesExact(mc)) {
			if (n.length() >= 3) out.add(n.toLowerCase(Locale.ROOT));
		}
		return out;
	}

	/** Names of everyone on the server's tab list, as written. Empty if it cannot be read. */
	public static Set<String> onlineNamesExact(Minecraft mc) {
		Set<String> out = new HashSet<>();
		try {
			Object conn = Minecraft.class.getMethod("getConnection").invoke(mc);
			if (conn == null) return out;
			Object coll = conn.getClass().getMethod("getOnlinePlayers").invoke(conn);
			if (!(coll instanceof Collection<?> infos)) return out;
			for (Object info : infos) {
				Object profile = call(info, "getProfile");
				if (profile == null) continue;
				Object n = call(profile, "name");
				if (n == null) n = call(profile, "getName");
				if (n != null && !String.valueOf(n).isEmpty()) out.add(String.valueOf(n));
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			if (!warnedNames) {
				warnedNames = true;
				TraceScoutClient.LOGGER.warn("Could not read the tab list (API changed?); only nearby players are used", e);
			}
		}
		return out;
	}

	/** True if any of the named no-argument boolean methods exists on the object and returns true. */
	public static boolean flag(Object o, String... methodNames) {
		for (String name : methodNames) {
			if (call(o, name) instanceof Boolean b && b) return true;
		}
		return false;
	}

	/** What a leashed mob is tied to (a player, a fence knot, a wandering trader), or null. */
	public static Object leashHolder(Object mob) {
		return call(mob, "getLeashHolder");
	}

	/** Who shot or placed a projectile / primed TNT / fishing bobber, or null if that cannot be read. */
	public static Object ownerOf(Entity e) {
		Object owner = call(e, "getOwner");
		if (owner == null) owner = call(e, "getPlayerOwner");
		return owner;
	}

	/**
	 * Registry id of the item held in an item frame, or lying on the ground as an item entity (both have getItem()),
	 * for example minecraft:filled_map. Empty if unreadable.
	 */
	public static String heldItemId(Object frame) {
		try {
			Object stack = call(frame, "getItem");
			Object item = call(stack, "getItem");
			return item == null ? "" : BuiltInRegistries.ITEM.getKey((Item) item).toString();
		} catch (RuntimeException e) {
			return "";
		}
	}

	/** World spawn position (for ignoring server decoration around it), or null if it cannot be read. */
	public static BlockPos spawnPos(Object level) {
		Object p = call(level, "getSharedSpawnPos");
		if (p instanceof BlockPos bp) return bp;
		Object data = call(level, "getRespawnData");
		Object pos = call(data, "pos");
		return pos instanceof BlockPos bp ? bp : null;
	}

	/** The player's field of view setting in degrees (vertical), 70 if it cannot be read. */
	public static double fov(Minecraft mc) {
		try {
			Object opt = call(mc.options, "fov");
			Object v = call(opt, "get");
			if (v instanceof Number n) return Math.max(30, Math.min(110, n.doubleValue()));
		} catch (RuntimeException ignored) {
			// fall through
		}
		return 70.0;
	}

	/** True while a single-player game is paused (menu open). Reads false if the method cannot be found. */
	public static boolean isPaused(Minecraft mc) {
		return call(mc, "isPaused") instanceof Boolean b && b;
	}

	/** The screen that is open right now, or null. Looked up by reflection because its name differs between versions. */
	public static Object currentScreen(Minecraft mc) {
		if (mc == null) return null;
		// 26.2 / 26.3: mc.gui.screen()
		try {
			Object gui = Minecraft.class.getField("gui").get(mc);
			Object s = call(gui, "screen");
			if (s != null) return s;
		} catch (ReflectiveOperationException | RuntimeException ignored) {
			// try older Minecraft.screen accessors below
		}
		Object s = call(mc, "screen");
		if (s == null) s = call(mc, "getScreen");
		if (s == null) {
			try {
				s = Minecraft.class.getField("screen").get(mc);
			} catch (ReflectiveOperationException | RuntimeException e) {
				s = null;
			}
		}
		return s;
	}

	// ---- left mouse button, polled (the HUD editor and the chunk map); see MouseProbe

	/** False means no way to read the button was found (the editor and the map then rely on arrow buttons). */
	public static boolean canPollMouse() {
		return MouseProbe.available(Minecraft.getInstance());
	}

	/** Whether dragging can be offered inside screens. */
	public static boolean mouseReadsInScreens() {
		return MouseProbe.available(Minecraft.getInstance());
	}

	/** True while the left mouse button is held down, also inside screens. Always false if it cannot be read. */
	public static boolean leftMouseDown(Minecraft mc) {
		return MouseProbe.leftDown(mc);
	}

	/** activeButton is the held button's number (-1 for none) on recent versions; a button object on others. */
	static boolean isLeft(Object active) {
		if (active == null) return false;
		int left = InputConstants.MOUSE_BUTTON_LEFT; // 0 on GLFW (26.2), 1 on SDL3 (26.3)
		if (active instanceof Number n) return n.intValue() == left;
		Object b = call(active, "button");
		if (b == null) b = call(active, "getButton");
		if (b instanceof Number n) return n.intValue() == left;
		return false; // an object of unknown shape: cannot tell which button it is
	}
}
