package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.ArrayList;
import java.util.List;

/** Spots Trace Scout should ignore (your own base, a friend's base) and the spawn-decoration filter. */
public final class MutesScreen extends BaseMenu {
	private static final double[] RADIUS = {16, 24, 40, 64, 96, 128, 192};
	private static final double[] DWELL = {60, 120, 180, 300, 600, 1200};
	private static final double[] SPAWN = {32, 64, 96, 128, 192, 256};
	private static final int ROWS = 5;
	private int page = 0;

	public MutesScreen(Screen previous) {
		super("Muted spots", previous);
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		Minecraft mc = Minecraft.getInstance();
		Mutes mutes = Mutes.INSTANCE;
		if (mc.level != null) mutes.ensureLoaded(mc);
		int l = left(), r = right(), w = CELL_W;
		int y = top(11);

		nav(l, y, w, "Mute here (r=" + cfg.muteRadius + ")", () -> {
			if (mc.player == null) return;
			String dim = Tracker.INSTANCE.dimension();
			if (dim.isEmpty() && mc.level != null) dim = Util.dimKey(mc.level);
			mutes.add(dim, mc.player.getBlockX(), mc.player.getBlockY(), mc.player.getBlockZ(), cfg.muteRadius, "My spot", false);
		});
		nav(r, y, w, "Mute area I'm looking at", () -> {
			if (mc.player == null) return;
			Tracker.Cluster c = Tracker.INSTANCE.clusterInView(mc.player);
			if (c == null) Message.force("No detected area in front of you to mute");
			else {
				String dim = Tracker.INSTANCE.dimension();
				if (dim.isEmpty() && mc.level != null) dim = Util.dimKey(mc.level);
				mutes.add(dim, (int) Math.round(c.x), (int) Math.round(c.y), (int) Math.round(c.z), cfg.muteRadius, c.label, false);
			}
		});
		y += ROW_H;

		presetStepper(l, y, w, "Mute radius", String.valueOf(cfg.muteRadius), cfg.muteRadius, RADIUS, v -> cfg.muteRadius = (int) v);
		add(r, y, w, "Auto-mute: " + onOff(cfg.autoMute), () -> cfg.autoMute = !cfg.autoMute);
		y += ROW_H;

		presetStepper(l, y, w, "Mute after", cfg.autoMuteSeconds + "s", cfg.autoMuteSeconds, DWELL, v -> cfg.autoMuteSeconds = (int) v);
		add(r, y, w, "Ignore spawn decor: " + onOff(cfg.ignoreNearSpawn), () -> cfg.ignoreNearSpawn = !cfg.ignoreNearSpawn);
		y += ROW_H;

		presetStepper(l, y, w, "Spawn radius", String.valueOf(cfg.spawnIgnoreRadius), cfg.spawnIgnoreRadius, SPAWN, v -> cfg.spawnIgnoreRadius = (int) v);
		info(r, y, w, "Needs the server's world spawn");
		y += ROW_H;

		List<Mutes.Spot> spots = new ArrayList<>(mutes.all());
		int pages = Math.max(1, (spots.size() + ROWS - 1) / ROWS);
		page = Math.max(0, Math.min(page, pages - 1));
		int full = CELL_W * 2 + GAP;
		if (spots.isEmpty()) info(l, y, full, "Nothing muted yet");
		for (int i = 0; i < ROWS; i++) {
			int idx = page * ROWS + i;
			if (idx < spots.size()) {
				Mutes.Spot s = spots.get(idx);
				info(l, y, full - 26, (s.auto ? "[auto] " : "") + clip(s.label, 22) + "  " + s.dim.replace("minecraft:", "") + "  "
					+ s.x + ", " + s.z + "  r=" + s.radius);
				nav(l + full - 24, y, 24, "X", () -> mutes.remove(s));
			}
			y += ROW_H;
		}

		nav(l, y, 60, "< Prev", () -> page--);
		btn(l + 62, y, full - 124, "Page " + (page + 1) + "/" + pages + "  (" + spots.size() + " muted)", () -> {});
		nav(r + w - 60, y, 60, "Next >", () -> page++);
		y += ROW_H;

		nav(l, y, w, "Un-mute everything", () -> mutes.clear());
		backButton(r, y, w);
	}
}
