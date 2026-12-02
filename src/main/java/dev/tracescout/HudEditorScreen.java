package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * Drag the HUD boxes where you want them. Hold the left mouse button on a box to move it, scroll the mouse wheel over
 * it to resize it. The buttons at the bottom do the same thing for anyone who prefers clicking, and they also work if
 * dragging is not available on this Minecraft version. Everything saves as you go.
 */
public final class HudEditorScreen extends Screen {
	private static final int ACCENT = 0xFF55FFFF;
	private static int selected = Hud.INFO;

	private final Screen previous;
	private int dragging = -1, grabDX, grabDY;
	private boolean wasDown, ignoreUntilRelease = true;
	private int bottom;
	private final int[] selX = new int[Hud.COUNT], selY = new int[Hud.COUNT], selW = new int[Hud.COUNT];
	private int guideX = -1, guideY = -1;

	public HudEditorScreen(Screen previous) {
		super(Component.literal("HUD editor"));
		this.previous = previous;
	}

	@Override
	public void onClose() {
		Config.INSTANCE.save();
		Hud.editorUntil = 0;
		Minecraft.getInstance().setScreenAndShow(previous);
	}

	// ---- buttons -----------------------------------------------------------------------------------------------

	private void btn(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			Config.INSTANCE.save();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	/** Pick which box to edit: re-render without saving. */
	private void tab(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}

	private void note(int x, int y, int w, String label) {
		Button b = Button.builder(Component.literal(label), x0 -> {}).bounds(x, y, w, 20).build();
		b.active = false;
		this.addRenderableWidget(b);
	}

	/** A slider mapped from a 0..1 fraction; {@code set} snaps and clamps, and it saves once on release. */
	private void sliderCtl(int x, int y, int w, double lo, double hi, double cur, DoubleConsumer set, DoubleFunction<String> fmt) {
		double span = hi - lo;
		double frac = span <= 0 ? 0 : Math.min(1, Math.max(0, (cur - lo) / span));
		TraceSlider s = new TraceSlider(x, y, w, 20, frac,
			f -> set.accept(lo + f * span),
			f -> fmt.apply(lo + f * span),
			() -> {
				Config.INSTANCE.save();
				this.rebuildWidgets();
			});
		this.addRenderableWidget(s);
	}

	private static double round1(double v) {
		return Math.round(v * 10.0) / 10.0;
	}

	private static String onOff(boolean b) {
		return b ? "§aON" : "§cOFF";
	}

	private void nudge(int dx, int dy) {
		int[] bo = Hud.bounds(selected, this.width, this.height);
		Hud.setPosition(selected, bo[0] + dx, bo[1] + dy, this.width, this.height);
	}

	@Override
	protected void init() {
		Config.HudBox box = Hud.box(selected);
		int gap = 4, rowH = 22;
		int y1 = this.height - rowH * 3 - 4;
		bottom = y1;

		// row 1: pick a box, show/hide, background
		int[] ws = {40, 48, 70, 56};
		int total = ws[0] + ws[1] + ws[2] + ws[3] + 70 + 104 + gap * 5 + 8;
		int x = Math.max(4, (this.width - total) / 2);
		for (int id = 0; id < Hud.COUNT; id++) {
			final int target = id;
			selX[id] = x;
			selY[id] = y1;
			selW[id] = ws[id];
			tab(x, y1, ws[id], Hud.name(id), () -> selected = target);
			x += ws[id] + gap;
		}
		x += 8;
		btn(x, y1, 70, "Shown: " + onOff(box.enabled), () -> box.enabled = !box.enabled);
		x += 70 + gap;
		btn(x, y1, 104, "Background: " + onOff(box.background), () -> box.background = !box.background);

		// row 2: size, opacity, nudge arrows
		int y2 = y1 + rowH;
		int sw = 120;
		int total2 = sw + gap + sw + gap + 8 + gap + 4 * 20 + 3 * gap;
		x = Math.max(4, (this.width - total2) / 2);
		sliderCtl(x, y2, sw, 0.5, 3.0, box.scale,
			v -> box.scale = Math.max(0.5, Math.min(3.0, round1(v))),
			v -> "Size " + Math.round(Math.max(0.5, Math.min(3.0, round1(v))) * 100) + "%");
		x += sw + gap;
		sliderCtl(x, y2, sw, 0, 100, box.opacity,
			v -> box.opacity = (int) Math.max(0, Math.min(100, Math.round(v))),
			v -> "Opacity " + Math.max(0, Math.min(100, Math.round(v))) + "%");
		x += sw + gap + 8 + gap;
		btn(x, y2, 20, "<", () -> nudge(-4, 0));
		btn(x + 20 + gap, y2, 20, ">", () -> nudge(4, 0));
		btn(x + (20 + gap) * 2, y2, 20, "^", () -> nudge(0, -4));
		btn(x + (20 + gap) * 3, y2, 20, "v", () -> nudge(0, 4));

		// row 3: resets and done
		int y3 = y2 + rowH;
		int total3 = 100 + 90 + 90 + gap * 2;
		x = Math.max(4, (this.width - total3) / 2);
		btn(x, y3, 100, "Reset position", () -> {
			box.x = -1;
			box.y = -1;
		});
		btn(x + 100 + gap, y3, 90, "Reset size", () -> {
			box.scale = 1.0;
			box.opacity = selected == Hud.COMPASS ? 44 : selected == Hud.MAP ? 50 : 56;
		});
		this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> this.onClose()).bounds(x + 100 + 90 + gap * 2, y3, 90, 20).build());
	}

	// ---- mouse wheel resizes the box under the cursor (or the selected one) ------------------------------------

	private int hitTest(int mx, int my) {
		for (int id = Hud.COUNT - 1; id >= 0; id--) {
			if (!Hud.box(id).enabled) continue;
			int[] bo = Hud.bounds(id, this.width, this.height);
			if (mx >= bo[0] && mx < bo[0] + bo[2] && my >= bo[1] && my < bo[1] + bo[3]) return id;
		}
		return -1;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
		int hit = hitTest((int) mouseX, (int) mouseY);
		int target = hit >= 0 ? hit : selected;
		Config.HudBox b = Hud.box(target);
		b.scale = Math.max(0.5, Math.min(3.0, round1(b.scale + (scrollY > 0 ? 0.1 : -0.1))));
		selected = target;
		Config.INSTANCE.save();
		this.rebuildWidgets();
		return true;
	}

	// ---- drawing and dragging ----------------------------------------------------------------------------------

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		try {
			overlay(g, mouseX, mouseY);
		} catch (RuntimeException e) {
			Perf.error("hud-editor", e);
		}
	}

	private static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		g.fill(x - 1, y - 1, x + w + 1, y, color);
		g.fill(x - 1, y + h, x + w + 1, y + h + 1, color);
		g.fill(x - 1, y, x, y + h, color);
		g.fill(x + w, y, x + w + 1, y + h, color);
	}

	private static int snap(int v, int[] targets) {
		for (int t : targets) if (Math.abs(v - t) <= 5) return t;
		return v;
	}

	private void overlay(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		Hud.editorUntil = System.nanoTime() + 300_000_000L;
		Gfx.probe(g);
		Hud.refresh(mc, false);

		// drag handling first so boxes render at their updated position on the same frame
		boolean down = Labels.leftMouseDown(mc);
		boolean rebuild = false;
		guideX = -1;
		guideY = -1;
		if (ignoreUntilRelease) { // the click that opened this screen
			if (!down) ignoreUntilRelease = false;
			wasDown = down;
		} else {
			if (down && !wasDown && mouseY < bottom - 2) {
				int hit = hitTest(mouseX, mouseY);
				if (hit >= 0) {
					int[] bo = Hud.bounds(hit, this.width, this.height);
					dragging = hit;
					grabDX = mouseX - bo[0];
					grabDY = mouseY - bo[1];
					if (selected != hit) {
						selected = hit;
						rebuild = true;
					}
				}
			}
			if (down && dragging >= 0) {
				int[] bo = Hud.bounds(dragging, this.width, this.height);
				int nx = mouseX - grabDX, ny = mouseY - grabDY;
				int sx = snap(nx, new int[] {0, (this.width - bo[2]) / 2, this.width - bo[2]});
				int sy = snap(ny, new int[] {0, (this.height - bo[3]) / 2, this.height - bo[3]});
				if (sx == (this.width - bo[2]) / 2) guideX = this.width / 2;
				if (sy == (this.height - bo[3]) / 2) guideY = this.height / 2;
				Hud.setPosition(dragging, sx, sy, this.width, this.height);
			}
			if (!down && wasDown && dragging >= 0) {
				dragging = -1;
				Config.INSTANCE.save();
			}
			wasDown = down;
		}

		// the boxes themselves
		for (int id = 0; id < Hud.COUNT; id++) {
			if (Hud.box(id).enabled) Hud.drawBox(g, mc, id);
		}

		if (guideX >= 0) g.fill(guideX, 0, guideX + 1, this.height, 0x8055FFFF);
		if (guideY >= 0) g.fill(0, guideY, this.width, guideY + 1, 0x8055FFFF);

		// outlines and name tags
		for (int id = 0; id < Hud.COUNT; id++) {
			if (!Hud.box(id).enabled) continue;
			int[] bo = Hud.bounds(id, this.width, this.height);
			boolean sel = id == selected;
			outline(g, bo[0], bo[1], bo[2], bo[3], sel ? ACCENT : 0x80FFFFFF);
			String tag = (sel ? "§b" : "§7") + Hud.name(id);
			int ty = bo[1] >= 11 ? bo[1] - 10 : bo[1] + bo[3] + 2;
			g.text(font, tag, bo[0], ty, 0xFFFFFFFF, true);
		}

		// help text
		String title = "§bHUD editor";
		g.text(font, title, this.width / 2 - font.width(title) / 2, 6, 0xFFFFFFFF, true);
		String hint = Labels.mouseReadsInScreens()
			? "§7Drag a box to move it. Scroll over it to resize. Esc or Done to finish."
			: "§7Use the arrow buttons to move. Scroll over a box to resize. Esc or Done to finish.";
		g.text(font, hint, this.width / 2 - font.width(hint) / 2, 18, 0xFFFFFFFF, false);
		if (!Gfx.scalable()) {
			String warn = "§eResizing is not available on this Minecraft version (boxes stay at 100%).";
			g.text(font, warn, this.width / 2 - font.width(warn) / 2, 30, 0xFFFFFFFF, false);
		}
		if (!Hud.box(selected).enabled) {
			String off = "§7" + Hud.name(selected) + " is hidden. Turn Shown on to place it.";
			g.text(font, off, this.width / 2 - font.width(off) / 2, bottom - 14, 0xFFFFFFFF, false);
		}

		// highlight on the selected box's button
		g.fill(selX[selected], selY[selected], selX[selected] + selW[selected], selY[selected] + 20, 0x4055FFFF);

		if (rebuild) this.rebuildWidgets();
	}
}
