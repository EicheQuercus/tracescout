package dev.tracescout;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Settings > World seed: type or paste the seed of the server you are on (or of a single-player world), the
 * same as {@code /tracescout seed}. The mod only ever uses a seed you give it; it never works one out.
 *
 * <p>The text box is Minecraft's own, made by reflection so a change in its constructor cannot break the build. If it
 * cannot be made on this version, the screen still works with "Paste from clipboard".
 */
public final class SeedScreen extends BaseMenu {
	private static final int MAX_SEED_LEN = 256;
	private Object box;
	/** What was typed, kept while the buttons rebuild the screen. */
	private String draft;
	private String note = "";

	public SeedScreen(Screen previous) {
		super("World seed", previous);
	}

	private static String serverKey() {
		return AreaMemory.serverKey(Minecraft.getInstance());
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		String saved = Config.seedFor(serverKey());
		if (draft == null) draft = saved == null ? "" : saved;
		int l = left(), r = right(), w = CELL_W, full = CELL_W * 2 + GAP;
		int y = top(9);

		info(l, y, full, clip("For: " + serverKey() + (saved == null ? "  (no seed given)" : "  (saved: " + saved + ")"), 60));
		y += ROW_H;
		box = makeBox(l, y, full, draft);
		if (box == null) info(l, y, full, "Typing is not available here: copy the seed, then Paste");
		y += ROW_H;

		act(l, y, w, "Save", () -> save(readBox()));
		act(r, y, w, "Paste from clipboard", () -> {
			String clip = readClipboard();
			if (clip == null || clip.isBlank()) {
				note = "The clipboard is empty";
				return;
			}
			String trimmed = clip.trim();
			draft = trimmed.length() > MAX_SEED_LEN ? trimmed.substring(0, MAX_SEED_LEN) : trimmed;
			save(draft);
		});
		y += ROW_H;
		act(l, y, w, "Clear", () -> {
			if (Minecraft.getInstance().level == null) {
				note = "Join a world or server first";
				return;
			}
			Config.setSeedFor(serverKey(), null);
			draft = "";
			note = "Seed forgotten for this server or world";
		});
		act(r, y, w, "Use this world's seed", () -> {
			Long sp = SeedMode.singleplayerSeed(Minecraft.getInstance());
			if (sp == null) {
				note = "Only in your own single-player world";
				return;
			}
			draft = String.valueOf(sp);
			save(draft);
		});
		y += ROW_H;
		act(l, y, w, "Seed mode: " + onOff(cfg.seedMode), () -> {
			cfg.seedMode = !cfg.seedMode;
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
		});
		act(r, y, w, "From single player: " + onOff(cfg.seedFromSingleplayer), () -> {
			cfg.seedFromSingleplayer = !cfg.seedFromSingleplayer;
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
		});
		y += ROW_H;
		Minecraft mc0 = Minecraft.getInstance();
		if (mc0.level != null) SeedMode.INSTANCE.refresh(mc0);
		info(l, y, full, clip(note.isEmpty() ? "Status: " + SeedMode.INSTANCE.status() : note, 60));
		y += ROW_H;
		info(l, y, full, "Only a seed you already have. Never worked out by the mod.");
		y += ROW_H;
		backButton(r, y, w);
	}

	/** A button that keeps what was typed before the screen is rebuilt. */
	private void act(int x, int y, int w, String label, Runnable action) {
		nav(x, y, w, label, () -> {
			String typed = readBox();
			if (typed != null) draft = typed;
			note = "";
			action.run();
		});
	}

	private void save(String text) {
		if (Minecraft.getInstance().level == null) {
			note = "Join a world or server first";
			return;
		}
		if (text == null) {
			note = "Could not read the box: copy the seed, then Paste";
			return;
		}
		String t = text.trim();
		if (SeedStructures.parseSeed(t) == null) {
			note = "Type the seed as /seed shows it, e.g. -4172144997902289642";
			return;
		}
		Config.setSeedFor(serverKey(), t);
		note = "Saved. Structures near you are placed from it; if it is wrong it turns itself off.";
	}

	// ---- Minecraft's text box and the clipboard, by reflection --------------------------------------------------

	private Object makeBox(int x, int y, int w, String value) {
		try {
			Class<?> c = Class.forName("net.minecraft.client.gui.components.EditBox", true, Screen.class.getClassLoader());
			Object font = Minecraft.class.getField("font").get(Minecraft.getInstance());
			Component msg = Component.literal("Seed");
			for (Constructor<?> k : c.getConstructors()) {
				Class<?>[] p = k.getParameterTypes();
				if (p.length == 6 && p[0].isInstance(font) && p[1] == int.class && p[2] == int.class && p[3] == int.class
					&& p[4] == int.class && p[5].isInstance(msg)) {
					Object b = k.newInstance(font, x, y, w, 20, msg);
					invoke(b, "setMaxLength", int.class, MAX_SEED_LEN);
					invoke(b, "setValue", String.class, value);
					java.util.function.Consumer<String> onEdit = s -> { if (s != null) draft = s; };
					invoke(b, "setResponder", java.util.function.Consumer.class, onEdit);
					Method add = null;
					for (Method m : Screen.class.getDeclaredMethods()) {
						if (m.getName().equals("addRenderableWidget") && m.getParameterCount() == 1) add = m;
					}
					if (add == null) return null;
					add.setAccessible(true);
					add.invoke(this, b);
					return b;
				}
			}
		} catch (Throwable t) {
			TraceScoutClient.LOGGER.warn("Trace Scout: no text box for the seed ({}); Paste still works", t.toString());
		}
		return null;
	}

	private static void invoke(Object o, String name, Class<?> type, Object arg) {
		try {
			o.getClass().getMethod(name, type).invoke(o, arg);
		} catch (ReflectiveOperationException | RuntimeException ignored) {
			// optional
		}
	}

	private String readBox() {
		if (box == null) return null;
		try {
			Object v = box.getClass().getMethod("getValue").invoke(box);
			return v == null ? null : v.toString();
		} catch (ReflectiveOperationException | RuntimeException e) {
			return null;
		}
	}

	private static String readClipboard() {
		return Util.fromClipboard(Minecraft.getInstance());
	}
}
