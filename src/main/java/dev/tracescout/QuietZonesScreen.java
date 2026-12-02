package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Add and remove quiet zones (the HUD hides inside them) without commands. */
public final class QuietZonesScreen extends Screen {
	private static final int[] RADIUS_PRESETS = {16, 32, 48, 64, 96, 128, 192, 256};
	private static final int MAX_LISTED = 7;
	private final Screen previous;

	public QuietZonesScreen(Screen previous) {
		super(Component.literal("Quiet zones"));
		this.previous = previous;
	}

	private static double sq(double v) {
		return v * v;
	}

	private static int stepRadius(int cur, int dir) {
		if (dir < 0) {
			for (int i = RADIUS_PRESETS.length - 1; i >= 0; i--) if (RADIUS_PRESETS[i] < cur - 1e-9) return RADIUS_PRESETS[i];
			return Math.min(cur, RADIUS_PRESETS[0]);
		}
		for (int v : RADIUS_PRESETS) if (v > cur + 1e-9) return v;
		return Math.max(cur, RADIUS_PRESETS[RADIUS_PRESETS.length - 1]);
	}

	private static String nextName(Config cfg) {
		int n = cfg.quietZones.size() + 1;
		while (true) {
			String name = "zone" + n;
			boolean taken = false;
			for (Config.QuietZone z : cfg.quietZones) {
				if (z.name.equalsIgnoreCase(name)) taken = true;
			}
			if (!taken) return name;
			n++;
		}
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		int cellW = 156, gap = 6, rowH = 22;
		int left = this.width / 2 - (cellW * 2 + gap) / 2;
		int right = left + cellW + gap;
		int listed = Math.min(MAX_LISTED, cfg.quietZones.size());
		int rows = 2 + Math.max(1, listed) + (cfg.quietZones.size() > MAX_LISTED ? 1 : 0) + 1;
		int y = Math.max(6, this.height / 2 - (rows * rowH) / 2);

		add(left, y, cellW, "Add zone here (" + cfg.quietZones.size() + " set)", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null || mc.level == null) return;
			Config.QuietZone z = new Config.QuietZone();
			z.name = nextName(cfg);
			z.dimension = Util.dimKey(mc.level);
			z.x = (int) Math.round(mc.player.getX());
			z.z = (int) Math.round(mc.player.getZ());
			z.radius = cfg.newZoneRadius;
			cfg.quietZones.add(z);
		});
		add(right, y, cellW, "Remove zone here", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null || mc.level == null) return;
			String dim = Util.dimKey(mc.level);
			double px = mc.player.getX(), pz = mc.player.getZ();
			cfg.quietZones.removeIf(z -> z.dimension.equals(dim) && sq(px - z.x) + sq(pz - z.z) <= sq(z.radius));
		});
		y += rowH;

		stepper(left, y, cellW, "New zone radius: " + cfg.newZoneRadius,
			() -> cfg.newZoneRadius = stepRadius(cfg.newZoneRadius, -1),
			() -> cfg.newZoneRadius = stepRadius(cfg.newZoneRadius, 1));
		add(right, y, cellW, "Clear all zones", () -> cfg.quietZones.clear());
		y += rowH;

		int fullW = cellW * 2 + gap;
		if (cfg.quietZones.isEmpty()) {
			label(left, y, fullW, "No quiet zones yet. Stand where you want one and press Add.");
			y += rowH;
		}
		for (int i = 0; i < listed; i++) {
			Config.QuietZone z = cfg.quietZones.get(i);
			label(left, y, fullW, z.name + "  " + z.dimension.replace("minecraft:", "") + "  (" + z.x + ", " + z.z + ")  r=" + z.radius);
			y += rowH;
		}
		if (cfg.quietZones.size() > MAX_LISTED) {
			label(left, y, fullW, "... and " + (cfg.quietZones.size() - MAX_LISTED) + " more");
			y += rowH;
		}

		this.addRenderableWidget(Button.builder(Component.literal("Back"),
			b -> Minecraft.getInstance().setScreenAndShow(previous)).bounds(right, y, cellW, 20).build());
	}

	/** [-] label [+]. The label in the middle does nothing when clicked. */
	private void stepper(int x, int y, int w, String label, Runnable minus, Runnable plus) {
		add(x, y, 20, "-", minus);
		label(x + 22, y, w - 44, label);
		add(x + w - 20, y, 20, "+", plus);
	}

	private void add(int x, int y, int w, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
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
