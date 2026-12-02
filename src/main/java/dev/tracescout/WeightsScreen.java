package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Edit how many points each signal type adds to an area's score, without using commands. */
public final class WeightsScreen extends Screen {
	private static final int PER_PAGE = 7;
	private static final double[] STEPS = {0.01, 0.05, 0.1, 0.5, 1.0, 5.0};
	private static int stepIndex = 3; // remembered while the game is open
	private static final String[] FILTERS = {"All", "Blocks", "Detections", "Changed"};
	private static int filter = 0;
	private final Screen previous;
	private int page = 0;

	public WeightsScreen(Screen previous) {
		super(Component.literal("Trace Scout points"));
		this.previous = previous;
	}

	private void change(String key, double delta) {
		Config cfg = Config.INSTANCE;
		double v = cfg.weights.getOrDefault(key, 0.0) + delta;
		v = Math.max(0.0, Math.min(100.0, Math.round(v * 100.0) / 100.0));
		cfg.weights.put(key, v);
		dirty = true;
	}

	private boolean dirty;

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		List<String> keys = new ArrayList<>();
		java.util.Map<String, Double> defaults = Config.defaultWeights();
		for (java.util.Map.Entry<String, Double> e : cfg.weights.entrySet()) {
			String k = e.getKey();
			boolean keep = switch (filter) {
				case 1 -> k.startsWith("minecraft:");
				case 2 -> k.startsWith("tracescout:");
				case 3 -> Math.abs(e.getValue() - defaults.getOrDefault(k, -1.0)) > 0.0001;
				default -> true;
			};
			if (keep) keys.add(k);
		}
		int pages = Math.max(1, (keys.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		double step = STEPS[stepIndex];

		int rowH = 22, w = 260;
		int x = this.width / 2 - w / 2;
		int top = Math.max(6, this.height / 2 - ((PER_PAGE + 4) * rowH) / 2);
		int y = top;

		int end = Math.min(keys.size(), (page + 1) * PER_PAGE);
		for (int i = page * PER_PAGE; i < end; i++) {
			String key = keys.get(i);
			double v = cfg.weights.getOrDefault(key, 0.0);
			String label = Util.pretty(key) + ": " + (v <= 0 ? "off" : String.format(Locale.ROOT, "%.2f", v));
			button(x, y, 20, "-", () -> change(key, -step));
			label(x + 22, y, w - 44, label);
			button(x + w - 20, y, 20, "+", () -> change(key, step));
			y += rowH;
		}
		y = top + PER_PAGE * rowH;

		nav(x, y, 80, "< Prev", () -> page--);
		label(x + 82, y, w - 164, "Page " + (page + 1) + "/" + pages);
		nav(x + w - 80, y, 80, "Next >", () -> page++);
		y += rowH;

		nav(x, y, w / 2 - 2, "Step: " + String.format(Locale.ROOT, "%.2f", step), () -> stepIndex = (stepIndex + 1) % STEPS.length);
		nav(x + w / 2 + 2, y, w / 2 - 2, "Show: " + FILTERS[filter] + " (" + keys.size() + ")", () -> {
			filter = (filter + 1) % FILTERS.length;
			page = 0;
		});
		y += rowH;

		button(x, y, w / 2 - 2, "Reset to defaults", () -> {
			cfg.weights = Config.defaultWeights();
			dirty = true;
		});
		this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> this.onClose()).bounds(x + w / 2 + 2, y, w / 2 - 2, 20).build());
		y += rowH;

		nav(x, y, w / 2 - 2, "Copy pack", () -> {
			String pack = ConfigShare.export(Config.INSTANCE);
			if (pack != null && Util.copyToClipboard(Minecraft.getInstance(), pack))
				Message.force("Settings pack copied to the clipboard");
			else
				Message.force("Could not reach the clipboard");
		});
		nav(x + w / 2 + 2, y, w / 2 - 2, "Import pack", () -> {
			String clip = Util.fromClipboard(Minecraft.getInstance());
			if (clip == null) {
				Message.force("Could not read the clipboard");
				return;
			}
			if (ConfigShare.importInto(Config.INSTANCE, clip)) {
				dirty = true;
				Config.INSTANCE.changed();
				Config.INSTANCE.save();
				Tracker.INSTANCE.rescanAll();
				Message.force("Settings pack imported");
			} else {
				Message.force("That clipboard text is not a settings pack");
			}
		});
	}

	@Override
	public void onClose() {
		if (dirty) Tracker.INSTANCE.rescanAll();
		Minecraft.getInstance().setScreenAndShow(previous);
	}

	private void button(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	/** Pagination and filter: re-render without saving the settings. */
	private void nav(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	/** A non-interactive label; disabled so it never saves. */
	private void label(int x, int y, int w, String label) {
		Button b = Button.builder(Component.literal(label), x0 -> {}).bounds(x, y, w, 20).build();
		b.active = false;
		this.addRenderableWidget(b);
	}
}
