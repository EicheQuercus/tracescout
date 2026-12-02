package dev.tracescout;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;

/**
 * Whether the left mouse button is held, readable inside screens (the chunk map and the HUD editor drag with it).
 *
 * <p>Screens get presses through mouseClicked/mouseDragged, whose signatures keep changing between versions, so the
 * button is polled instead. The probe asks the input library itself first: SDL (which 26.3 uses for input) or GLFW (older
 * versions). Those report the real button state whatever screen is open. Minecraft's own MouseHandler fields come
 * after, as a fallback. Every source is found by reflection, so a missing one costs nothing and cannot break the build.
 *
 * <p>{@code /tracescout mouse} turns on a live readout in the chunk map listing every source and every MouseHandler
 * field, so if dragging still fails on some version, holding the button shows which value actually changes.
 */
public final class MouseProbe {
	private MouseProbe() {}

	private interface Source {
		/** 1 = held, 0 = not held, -1 = cannot tell. */
		int read(Minecraft mc) throws Throwable;
	}

	private record Named(String name, Source src) {}

	private static boolean probed;
	private static final List<Named> sources = new ArrayList<>();
	/** Sources that have been seen reporting "held" at least once: trusted from then on. */
	private static final java.util.Set<String> seenDown = new java.util.HashSet<>();
	public static boolean debug;

	private static void probe(Minecraft mc) {
		probed = true;
		// SDL3 through LWJGL: SDL_GetMouseState(x, y) returns a bit mask, bit 0 = left button
		boolean sdlFound = false;
		try {
			Class<?> sdl = Class.forName("org.lwjgl.sdl.SDLMouse");
			for (Method m : sdl.getMethods()) {
				if (m.getName().equals("SDL_GetMouseState") && m.getParameterCount() == 2 && Modifier.isStatic(m.getModifiers())
					&& !m.getParameterTypes()[0].isPrimitive()) {
					m.setAccessible(true);
					Object test;
					try {
						test = m.invoke(null, null, null); // getMethods() orders overloads arbitrarily: only trust one that works
					} catch (Throwable t) {
						continue; // this overload does not work: try the next
					}
					if (test instanceof Number) {
						sdlFound = true;
						sources.add(new Named("SDL_GetMouseState", c -> {
							Object r = m.invoke(null, null, null);
							return r instanceof Number n ? ((n.longValue() & 1L) != 0 ? 1 : 0) : -1;
						}));
						break;
					}
				}
			}
		} catch (Throwable ignored) {
			// no SDL bindings
		}
		// GLFW: glfwGetMouseButton(window, 0) == 1. Never registered on top of SDL: on 26.x the window handle is an
		// SDL pointer, and feeding it to GLFW would crash the JVM natively
		if (!sdlFound) {
			try {
				Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW");
				Method m = glfw.getMethod("glfwGetMouseButton", long.class, int.class);
				long handle = windowHandle(mc);
				if (handle != 0) sources.add(new Named("glfwGetMouseButton", c -> ((Number) m.invoke(null, handle, 0)).intValue() == 1 ? 1 : 0));
			} catch (Throwable ignored) {
				// no GLFW
			}
		}
		// MouseHandler.activeButton (set on any press, screen or not, on many versions)
		Object mh = mouseHandler(mc);
		if (mh != null) {
			Field f = field(mh.getClass(), "activeButton");
			if (f != null) sources.add(new Named("MouseHandler.activeButton", c -> {
				Object v = f.get(mouseHandler(c));
				if (v == null) return 0;
				return Labels.isLeft(v) ? 1 : 0;
			}));
			try {
				Method m = mh.getClass().getMethod("isLeftPressed");
				sources.add(new Named("MouseHandler.isLeftPressed", c -> Boolean.TRUE.equals(m.invoke(mouseHandler(c))) ? 1 : 0));
			} catch (Throwable ignored) {
				// renamed
			}
		}
		StringBuilder sb = new StringBuilder();
		for (Named n : sources) sb.append(sb.length() == 0 ? "" : ", ").append(n.name);
		TraceScoutClient.LOGGER.info("Trace Scout: mouse sources: {}", sb.length() == 0 ? "none" : sb);
	}

	/**
	 * True while the left button is held. A source counts once it has been seen saying "held" (so one that is stuck at
	 * "not held", like MouseHandler.isLeftPressed inside screens, does not hide a working one); the input library's own
	 * answer wins when it has ever worked.
	 */
	public static boolean leftDown(Minecraft mc) {
		if (!probed) probe(mc);
		boolean any = false;
		for (Named n : sources) {
			int v;
			try {
				v = n.src.read(mc);
			} catch (Throwable t) {
				v = -1;
			}
			boolean nativeSrc = n.name.startsWith("SDL") || n.name.startsWith("glfw");
			if (v == 1) {
				if (seenDown.add(n.name)) TraceScoutClient.LOGGER.info("Trace Scout: mouse button read from {}", n.name);
				// isLeftPressed can be stale inside screens (left true when a screen opened); never trust it alone
				// once a better source is known to work, not even to keep the answer "held"
				if (!n.name.endsWith("isLeftPressed") || seenDown.size() <= 1) {
					any = true;
					return true;
				}
			} else if (v == 0 && (nativeSrc || (seenDown.contains(n.name) && !n.name.endsWith("isLeftPressed")))) {
				return false; // native input or a source known to work says "not held"
			}
		}
		return any;
	}

	/** Whether any source exists at all (if none, the screens rely on their arrow buttons). */
	public static boolean available(Minecraft mc) {
		if (!probed) probe(mc);
		return !sources.isEmpty();
	}

	/** Lines for the debug readout: each source's live value, then MouseHandler's fields. */
	public static List<String> report(Minecraft mc) {
		if (!probed) probe(mc);
		List<String> out = new ArrayList<>();
		out.add("§eMouse debug (/tracescout mouse to hide) - hold the left button and see what changes");
		if (sources.isEmpty()) out.add("§cno button source found");
		for (Named n : sources) {
			int v;
			try {
				v = n.src.read(mc);
			} catch (Throwable t) {
				v = -1;
			}
			out.add((v == 1 ? "§a" : v == 0 ? "§7" : "§c") + n.name + " = " + (v == 1 ? "held" : v == 0 ? "up" : "error"));
		}
		Object mh = mouseHandler(mc);
		if (mh == null) {
			out.add("§cMinecraft.mouseHandler not found");
			return out;
		}
		out.add("§e" + mh.getClass().getName() + " fields:");
		for (Class<?> c = mh.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
			for (Field f : c.getDeclaredFields()) {
				if (Modifier.isStatic(f.getModifiers())) continue;
				String val;
				try {
					f.setAccessible(true);
					Object v = f.get(mh);
					val = v == null ? "null" : v instanceof Number || v instanceof Boolean || v instanceof Enum<?> || v instanceof CharSequence
						? String.valueOf(v) : v.getClass().getSimpleName() + " " + shortString(v);
				} catch (Throwable t) {
					val = "?";
				}
				out.add("§7" + f.getType().getSimpleName() + " " + f.getName() + " = §f" + val);
			}
		}
		return out;
	}

	private static String shortString(Object v) {
		String s;
		try {
			s = String.valueOf(v);
		} catch (Throwable t) {
			return "";
		}
		return s.length() > 40 ? s.substring(0, 40) + "..." : s;
	}

	private static Field mouseHandlerField;
	private static boolean mouseHandlerProbed;

	private static Object mouseHandler(Minecraft mc) {
		try {
			if (!mouseHandlerProbed) { // looked up at most once: this runs on every frame
				mouseHandlerProbed = true;
				mouseHandlerField = field(mc.getClass(), "mouseHandler");
			}
			Field f = mouseHandlerField;
			if (f != null) return f.get(mc);
		} catch (Throwable ignored) {
			// fall through
		}
		return null;
	}

	private static long windowHandle(Minecraft mc) {
		try {
			Object w = mc.getClass().getMethod("getWindow").invoke(mc);
			for (String n : new String[] {"handle", "getWindow"}) {
				try {
					Object h = w.getClass().getMethod(n).invoke(w);
					if (h instanceof Long l) return l;
				} catch (NoSuchMethodException ignored) {
					// try the next name
				}
			}
		} catch (Throwable ignored) {
			// no window
		}
		return 0;
	}

	private static Field field(Class<?> start, String name) {
		for (Class<?> c = start; c != null; c = c.getSuperclass()) {
			try {
				Field f = c.getDeclaredField(name);
				f.setAccessible(true);
				return f;
			} catch (NoSuchFieldException e) {
				// try the parent class
			} catch (RuntimeException e) {
				return null;
			}
		}
		return null;
	}
}
