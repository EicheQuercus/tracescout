package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/** Recent placements and joins/leaves for this session, and where the log files are. */
public final class LogScreen extends BaseMenu {
	public LogScreen(Screen previous) {
		super("Logs", previous);
	}

	@Override
	protected void init() {
		Minecraft mc = Minecraft.getInstance();
		int l = left(), r = right(), w = CELL_W;
		int full = w * 2 + GAP;
		List<Tracker.Placement> pl = Tracker.INSTANCE.recentPlacements();
		List<Tracker.Sound> sd = Tracker.INSTANCE.recentSounds();
		List<PlayerLog.Event> ev = PlayerLog.INSTANCE.events();
		int perList = (this.height - 12) / ROW_H >= 13 ? 2 : 1;
		int plRows = Math.max(1, Math.min(perList, pl.size()));
		int sdRows = Math.max(1, Math.min(perList, sd.size()));
		int evRows = Math.max(1, Math.min(perList, ev.size()));
		int totalRows = 7 + plRows + sdRows + evRows;
		int step = totalRows * ROW_H + 12 <= this.height ? ROW_H : Math.max(20, (this.height - 12) / totalRows);
		int y = Math.max(6, this.height / 2 - (totalRows * step) / 2);

		info(l, y, full, "This session: " + Perf.sessionAreas + " areas, " + Perf.sessionPlacements + " placements, "
			+ Perf.sessionPlayers + " players seen");
		y += step;

		info(l, y, full, "Recent placements");
		y += step;
		if (pl.isEmpty()) {
			info(l, y, full, "none in the last " + Config.INSTANCE.placementTtlSeconds + "s");
			y += step;
		}
		for (int i = 0; i < Math.min(perList, pl.size()); i++) {
			Tracker.Placement p = pl.get(i);
			long age = (System.currentTimeMillis() - p.time()) / 1000L;
			info(l, y, full, (p.removed() ? "- " : "+ ") + Util.pretty(p.type()) + (p.removed() && !p.exact() ? " near " : " by ") + clip(p.placer(), 14) + "  "
				+ p.pos().getX() + ", " + p.pos().getY() + ", " + p.pos().getZ() + "  " + age + "s");
			y += step;
		}

		info(l, y, full, "Recent sounds");
		y += step;
		if (sd.isEmpty()) {
			info(l, y, full, "none in the last 10s");
			y += step;
		}
		for (int i = 0; i < Math.min(perList, sd.size()); i++) {
			Tracker.Sound s = sd.get(i);
			long age = (System.currentTimeMillis() - s.time()) / 1000L;
			info(l, y, full, clip(s.name(), 24) + "  " + s.source() + "  "
				+ s.pos().getX() + ", " + s.pos().getY() + ", " + s.pos().getZ() + "  " + age + "s");
			y += step;
		}

		info(l, y, full, "Recent joins and leaves");
		y += step;
		if (ev.isEmpty()) {
			info(l, y, full, "none yet");
			y += step;
		}
		for (int i = ev.size() - 1, shown = 0; i >= 0 && shown < perList; i--, shown++) {
			PlayerLog.Event e = ev.get(i);
			long age = (System.currentTimeMillis() - e.time()) / 1000L;
			info(l, y, full, (e.joined() ? "+ " : "- ") + e.name() + (e.joined() ? " joined  " : " left  ") + age + "s ago");
			y += step;
		}

		info(l, y, full, "Files: " + clip(LogFiles.dir().toString(), 44));
		y += step;

		btn(l, y, w, "Copy folder path", () -> {
			boolean ok = Util.copyToClipboard(mc, LogFiles.dir().toString());
			Message.force(ok ? "Copied log folder path" : "Could not copy the path");
		});
		btn(r, y, w, "Write logs now", () -> { LogFiles.flush(); Message.force("Logs written to disk"); });
		y += step;

		backButton(r, y, w);
	}
}
