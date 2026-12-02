package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/**
 * Quick settings (default key: X): the switches and numbers you change most, in a small two-column window.
 * "All settings" opens the full sidebar menu for everything else.
 */
public final class QuickMenuScreen extends Screen {
	private static final int[] RESCAN_PRESETS = {2, 5, 10, 15, 30, 60, 120, 300};
	private static final double[] BUDGET_PRESETS = {0.5, 1, 2, 4, 8, 16};
	private static final int[] RADIUS_PRESETS = {2, 4, 6, 8, 12, 16, 24, 32, 48, 64};

	public QuickMenuScreen() {
		super(Component.literal("Trace Scout"));
	}

	private static String onOff(boolean b) {
		return b ? "ON" : "OFF";
	}

	private static int stepInt(int cur, int[] presets, int dir) {
		if (dir < 0) {
			for (int i = presets.length - 1; i >= 0; i--) if (presets[i] < cur - 1e-9) return presets[i];
			return Math.min(cur, presets[0]);
		}
		for (int v : presets) if (v > cur + 1e-9) return v;
		return Math.max(cur, presets[presets.length - 1]);
	}

	private static double stepDouble(double cur, double[] presets, int dir) {
		if (dir < 0) {
			for (int i = presets.length - 1; i >= 0; i--) if (presets[i] < cur - 1e-9) return presets[i];
			return Math.min(cur, presets[0]);
		}
		for (double v : presets) if (v > cur + 1e-9) return v;
		return Math.max(cur, presets[presets.length - 1]);
	}

	private int btnH = 20;

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		int cellW = 156, gap = 6, rows = 12;
		// Compress row height slightly on short screens (e.g. 240px height at 720p scale 3) so Panic & Done stay visible
		int rowH = Math.max(18, Math.min(22, (this.height - 8) / rows));
		btnH = Math.min(20, rowH - 1);
		int left = this.width / 2 - (cellW * 2 + gap) / 2;
		int right = left + cellW + gap;
		int y = Math.max(4, (this.height - rows * rowH) / 2);

		add(left, y, cellW, "Detection: " + onOff(cfg.detectionEnabled), () -> cfg.detectionEnabled = !cfg.detectionEnabled);
		add(right, y, cellW, "HUD: " + onOff(cfg.hudVisible), () -> cfg.hudVisible = !cfg.hudVisible);
		y += rowH;

		add(left, y, cellW, "Compass bar: " + onOff(cfg.hudCompass.enabled), () -> cfg.hudCompass.enabled = !cfg.hudCompass.enabled);
		add(right, y, cellW, "Arrow: " + cfg.arrowDefault.mode.label(), () -> cfg.arrowDefault.mode = cfg.arrowDefault.mode.next());
		y += rowH;

		add(left, y, cellW, "Investigation: " + onOff(cfg.investigationMode), () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player != null) Tracker.INSTANCE.toggleInvestigation(mc.player);
		});
		add(right, y, cellW, "Portal line: " + onOff(cfg.showPortalLine), () -> cfg.showPortalLine = !cfg.showPortalLine);
		y += rowH;

		stepper(left, y, cellW, "Radius: " + cfg.radiusChunks + " ch",
			() -> cfg.radiusChunks = stepInt(cfg.radiusChunks, RADIUS_PRESETS, -1),
			() -> cfg.radiusChunks = stepInt(cfg.radiusChunks, RADIUS_PRESETS, 1));
		stepper(right, y, cellW, "Confidence: " + cfg.confidenceThreshold + "%",
			() -> cfg.confidenceThreshold = Math.max(0, cfg.confidenceThreshold - 5),
			() -> cfg.confidenceThreshold = Math.min(100, cfg.confidenceThreshold + 5));
		y += rowH;

		stepper(left, y, cellW, "Rescan every: " + cfg.rescanSeconds + "s",
			() -> cfg.rescanSeconds = stepInt(cfg.rescanSeconds, RESCAN_PRESETS, -1),
			() -> cfg.rescanSeconds = stepInt(cfg.rescanSeconds, RESCAN_PRESETS, 1));
		stepper(right, y, cellW, "Scan budget: " + cfg.scanBudgetMs + " ms",
			() -> cfg.scanBudgetMs = stepDouble(cfg.scanBudgetMs, BUDGET_PRESETS, -1),
			() -> cfg.scanBudgetMs = stepDouble(cfg.scanBudgetMs, BUDGET_PRESETS, 1));
		y += rowH;

		add(left, y, cellW, "New placements: " + onOff(cfg.trackPlacements), () -> cfg.trackPlacements = !cfg.trackPlacements);
		add(right, y, cellW, "JourneyMap: " + onOff(cfg.journeyMapLinks) + (JourneyMapBridge.installed() ? "" : " (not installed)"),
			() -> cfg.journeyMapLinks = !cfg.journeyMapLinks);
		y += rowH;

		open(left, y, cellW, "Edit points...", () -> new WeightsScreen(this));
		open(right, y, cellW, "Remembered areas...", () -> new AreasScreen(this));
		y += rowH;

		open(left, y, cellW, "Tools on/off... (" + Tools.countOn() + "/" + Tools.all().size() + ")", () -> TraceScoutMenu.openAt("tools"));
		nav(right, y, cellW, "Low-cost mode: " + onOff(Tools.isLowCost()), Tools::toggleLowCost);
		y += rowH;

		open(left, y, cellW, "Summary...", () -> new ReportScreen(this));
		add(right, y, cellW, "Chunk tracing: " + onOff(cfg.detectNewChunks), () -> cfg.detectNewChunks = !cfg.detectNewChunks);
		y += rowH;

		open(left, y, cellW, "Chunk map...", () -> new WorldMapScreen(this));
		add(right, y, cellW, "HUD chunk map: " + onOff(cfg.hudMap.enabled), () -> cfg.hudMap.enabled = !cfg.hudMap.enabled);
		y += rowH;

		open(left, y, cellW, "All settings...", () -> new TraceScoutMenu());
		open(right, y, cellW, "Move and resize HUD...", () -> new HudEditorScreen(this));
		y += rowH;

		this.addRenderableWidget(Button.builder(Component.literal("Panic: hide everything"), b -> {
			Minecraft mc = Minecraft.getInstance();
			if (!TraceScoutClient.panicKeyBound()) {
				Message.force("Bind the Panic key in Controls first so you can un-hide");
				return;
			}
			TraceScoutClient.enterPanic(mc);
		}).bounds(left, y, cellW, btnH).build());
		this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> this.onClose()).bounds(right, y, cellW, btnH).build());
	}

	/** [-] label [+]. The label in the middle does nothing when clicked. */
	private void stepper(int x, int y, int w, String label, Runnable minus, Runnable plus) {
		add(x, y, 20, "-", minus);
		Button b = Button.builder(Component.literal(label), x0 -> {}).bounds(x + 22, y, w - 44, btnH).build();
		b.active = false;
		this.addRenderableWidget(b);
		add(x + w - 20, y, 20, "+", plus);
	}

	private void open(int x, int y, int w, String label, Supplier<Screen> next) {
		this.addRenderableWidget(Button.builder(Component.literal(label),
			b -> Minecraft.getInstance().setScreenAndShow(next.get())).bounds(x, y, w, btnH).build());
	}

	private void add(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
			this.rebuildWidgets();
		}).bounds(x, y, w, btnH).build());
	}

	/** Re-render the screen without saving the settings. */
	private void nav(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			this.rebuildWidgets();
		}).bounds(x, y, w, btnH).build());
	}
}
