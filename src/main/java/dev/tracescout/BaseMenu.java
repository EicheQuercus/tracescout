package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Shared layout helpers for the two-column settings menus. Every change is saved straight away. */
public abstract class BaseMenu extends Screen {
	protected final Screen previous;
	protected static final int CELL_W = 156, GAP = 6, ROW_H = 22;

	protected BaseMenu(String title, Screen previous) {
		super(Component.literal(title));
		this.previous = previous;
	}

	protected int left() {
		return this.width / 2 - (CELL_W * 2 + GAP) / 2;
	}

	protected int right() {
		return left() + CELL_W + GAP;
	}

	protected int top(int rows) {
		return Math.max(6, this.height / 2 - (rows * ROW_H) / 2);
	}

	protected static String onOff(boolean b) {
		return b ? "ON" : "OFF";
	}

	protected void add(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	/** Pagination/tabs: re-render the screen but never saves the settings. */
	protected void nav(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	/** Close and screen-switching buttons: run the action only. */
	protected void btn(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
		}).bounds(x, y, w, 20).build());
	}

	/** [-] label [+]. The label in the middle does nothing when clicked. */
	protected void stepper(int x, int y, int w, String label, Runnable minus, Runnable plus) {
		add(x, y, 20, "-", minus);
		info(x + 22, y, w - 44, label);
		add(x + w - 20, y, 20, "+", plus);
	}

	/** Stepper over a whole number that moves by a fixed step inside [lo, hi]. */
	protected void intStepper(int x, int y, int w, String label, IntSupplier get, IntConsumer set, int step, int lo, int hi) {
		stepper(x, y, w, label + ": " + get.getAsInt(),
			() -> set.accept(Math.max(lo, get.getAsInt() - step)),
			() -> set.accept(Math.min(hi, get.getAsInt() + step)));
	}

	/** Stepper that walks through a fixed list of values. */
	protected void presetStepper(int x, int y, int w, String label, String shown, double current, double[] presets, java.util.function.DoubleConsumer set) {
		stepper(x, y, w, label + ": " + shown,
			() -> set.accept(prevPreset(current, presets)),
			() -> set.accept(nextPreset(current, presets)));
	}

	protected static double prevPreset(double cur, double[] p) {
		for (int i = p.length - 1; i >= 0; i--) if (p[i] < cur - 1e-9) return p[i];
		return Math.min(cur, p[0]);
	}

	protected static double nextPreset(double cur, double[] p) {
		for (double v : p) if (v > cur + 1e-9) return v;
		return Math.max(cur, p[p.length - 1]);
	}

	/** A greyed-out line of text (cannot be clicked). */
	protected void info(int x, int y, int w, String text) {
		Button b = Button.builder(Component.literal(text), x0 -> {}).bounds(x, y, w, 20).build();
		b.active = false;
		this.addRenderableWidget(b);
	}

	protected static String clip(String s, int n) {
		return s.length() > n ? s.substring(0, Math.max(0, n - 3)) + "..." : s;
	}

	protected void open(int x, int y, int w, String label, Supplier<Screen> next) {
		btn(x, y, w, label, () -> Minecraft.getInstance().setScreenAndShow(next.get()));
	}

	protected void backButton(int x, int y, int w) {
		btn(x, y, w, "Back", () -> Minecraft.getInstance().setScreenAndShow(previous));
	}
}
