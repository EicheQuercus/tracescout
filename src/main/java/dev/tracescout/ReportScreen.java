package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Locale;

/**
 * The one-page summary: the best leads right now, recent activity (trail, world events, placements, players seen)
 * and what this session has found. Each lead can be pointed at with the arrow, copied, or sent to JourneyMap.
 */
public final class ReportScreen extends BaseMenu {
	private static final String[] TABS = {"Leads", "Activity", "Session"};
	private static int tab = 0; // remembered while the game is open
	private static final int ROWS = 7, BTN = 36;

	public ReportScreen(Screen previous) {
		super("Trace Scout summary", previous);
	}

	private static String ago(long ms) {
		long s = Math.max(0, ms / 1000L);
		if (s < 60) return s + "s ago";
		if (s < 3600) return (s / 60) + "m ago";
		return (s / 3600) + "h " + (s % 3600) / 60 + "m ago";
	}

	private static String where(LocalPlayer p, BlockPos pos) {
		double dx = pos.getX() + 0.5 - p.getX(), dz = pos.getZ() + 0.5 - p.getZ();
		return Util.distance(p, pos) + "m " + Util.compass(dx, dz) + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")";
	}

	@Override
	protected void init() {
		Minecraft mc = Minecraft.getInstance();
		AreaMemory.INSTANCE.ensureLoaded(mc);
		LocalPlayer p = mc.player;
		int l = left(), full = CELL_W * 2 + GAP;
		int y = top(ROWS + 3);

		int tw = (full - GAP * 2) / 3;
		for (int i = 0; i < TABS.length; i++) {
			final int t = i;
			nav(l + i * (tw + GAP), y, tw, (tab == i ? "> " : "") + TABS[i] + (tab == i ? " <" : ""), () -> tab = t);
		}
		y += ROW_H;

		if (p == null || mc.level == null) {
			info(l, y, full, "Join a world to see the summary");
		} else {
			switch (tab) {
				case 0 -> y = leads(p, l, y, full);
				case 1 -> y = activity(p, l, y, full);
				default -> y = session(p, l, y, full);
			}
		}

		int fy = top(ROWS + 3) + (ROWS + 2) * ROW_H;
		int third = (full - GAP * 2) / 3;
		btn(l, fy, third, "All leads to JourneyMap", () -> {
			if (p == null) return;
			if (!JourneyMapBridge.installed()) {
				Message.force("JourneyMap is not installed");
				return;
			}
			int n = 0;
			for (Tracker.Lead ld : Tracker.INSTANCE.rankedLeads(p, 8)) {
				JourneyMapBridge.send(ld.pos(), Tracker.INSTANCE.dimension(), ld.label() + " " + ld.confidence() + "%", JourneyMapBridge.CYAN, true);
				n++;
			}
			Message.force(n == 0 ? "No leads yet" : JourneyMapBridge.direct() ? n + " leads added to JourneyMap (group Trace Scout)"
				: n + " leads are in your chat: click one to make a JourneyMap waypoint");
		});
		btn(l + third + GAP, fy, third / 2 - 1, "Copy all", () -> {
			if (p == null) return;
			StringBuilder sb = new StringBuilder();
			for (Tracker.Lead ld : Tracker.INSTANCE.rankedLeads(p, 20)) {
				sb.append(ld.pos().getX()).append(' ').append(ld.pos().getY()).append(' ').append(ld.pos().getZ()).append(" | ")
					.append(ld.label()).append(" | ").append(ld.confidence()).append("%").append(ld.remembered() ? " | remembered" : "").append('\n');
			}
			Message.force(sb.length() == 0 ? "No leads yet" : Util.copyToClipboard(mc, sb.toString()) ? "Copied the leads" : "Could not copy to the clipboard");
		});
		btn(l + third + GAP + third / 2 + 1, fy, third - third / 2 - 1, "Clear JM", () -> Message.force(JourneyMapBridge.clear()
			? "Removed Trace Scout's JourneyMap waypoints" : "Only possible when the JourneyMap plugin is active"));
		backButton(l + 2 * (third + GAP), fy, third);
	}

	/** One lead per row: text, then Arrow / Copy / JM buttons. */
	private void leadRow(LocalPlayer p, int x, int y, int full, BlockPos pos, String text, String name) {
		leadRow(p, x, y, full, pos, text, name, Tracker.INSTANCE.dimension(), true);
	}

	/** One lead per row in a given dimension: text, then Arrow / Copy / JM buttons (Arrow disabled for other-dim spots). */
	private void leadRow(LocalPlayer p, int x, int y, int full, BlockPos pos, String text, String name, String dim, boolean allowArrow) {
		info(x, y, full - 3 * (BTN + 2), clip(text, 52));
		int bx = x + full - 3 * (BTN + 2) + 2;
		if (allowArrow) {
			btn(bx, y, BTN, "Arrow", () -> {
				boolean locked = Tracker.INSTANCE.toggleLockOn(pos);
				Message.force(locked ? "Arrow locked on " + name + " (investigation mode; press it again to unlock)" : "Investigation unlocked");
			});
		}
		btn(bx + BTN + 2, y, BTN, "Copy", () -> {
			String c = pos.getX() + " " + pos.getY() + " " + pos.getZ();
			Message.force(Util.copyToClipboard(Minecraft.getInstance(), c) ? "Copied " + c : "Could not copy to the clipboard");
		});
		btn(bx + 2 * (BTN + 2), y, BTN, "JM", () -> {
			if (!JourneyMapBridge.installed()) Message.force("JourneyMap is not installed");
			else {
				int st = JourneyMapBridge.sendStatus(pos, dim, name, JourneyMapBridge.CYAN, true);
				if (st == 1) Message.force("Added to JourneyMap: " + name);
				else if (st == 2) Message.force("In your chat: click it to make a JourneyMap waypoint");
				else Message.force("Could not write to the chat window on this version");
			}
		});
	}

	private int leads(LocalPlayer p, int l, int y, int full) {
		List<Tracker.Lead> leads = Tracker.INSTANCE.rankedLeads(p, ROWS);
		if (leads.isEmpty()) {
			info(l, y, full, "No leads yet: fly around, they show up as areas are found");
			return y + ROW_H;
		}
		for (Tracker.Lead ld : leads) {
			String text = ld.confidence() + "% " + ld.label() + "  " + where(p, ld.pos()) + (ld.remembered() ? " [saved]" : "") + (ld.visited() ? " [visited]" : "");
			leadRow(p, l, y, full, ld.pos(), text, ld.label());
			y += ROW_H;
		}
		return y;
	}

	private int activity(LocalPlayer p, int l, int y, int full) {
		Tracker t = Tracker.INSTANCE;
		int used = 0;
		ChunkAges.Trail tr = t.oldChunkTrail(p);
		if (tr != null) {
			BlockPos end = new BlockPos(tr.targetX() * 16 + 8, p.getBlockY(), tr.targetZ() * 16 + 8);
			String what = (tr.line() ? "Old-chunk trail, " : "Old patch, ") + tr.size() + " chunks, end";
			leadRow(p, l, y, full, end, what + " " + where(p, end), tr.line() ? "Old-chunk trail end" : "Old patch");
			y += ROW_H;
			used++;
		} else {
			String age = t.chunkAgeSummary(p);
			info(l, y, full, age != null ? clip(age, 70) : "No old-chunk trail near you");
			y += ROW_H;
			used++;
		}
		long now = System.currentTimeMillis();
		List<Tracker.WorldEvent> ev = t.worldEvents();
		for (int i = ev.size() - 1; i >= 0 && used < 4; i--) {
			Tracker.WorldEvent e = ev.get(i);
			if (e.maybeHidden()) {
				info(l, y, full, e.what() + " (position hidden by the server) " + ago(now - e.time()));
			} else {
				String dimTag = (e.dim() == null || e.dim().equals(t.dimension())) ? "" : e.dim() + " ";
				leadRow(p, l, y, full, e.pos(), e.what() + " (" + e.pos().getX() + ", " + e.pos().getY() + ", " + e.pos().getZ() + ") "
					+ dimTag + ago(now - e.time()), e.what(), e.dim() != null ? e.dim() : t.dimension(), e.dim() == null || e.dim().equals(t.dimension()));
			}
			y += ROW_H;
			used++;
		}
		for (Tracker.Placement pl : t.recentPlacements()) {
			if (used >= ROWS - 2) break; // leave room for activity and a sighting
			String text = (pl.removed() ? "- " : "+ ") + Util.pretty(pl.type()) + (pl.removed() ? (pl.exact() ? " removed by " : " removed near ") : " by ") + pl.placer()
				+ "  " + where(p, pl.pos()) + " " + ago(now - pl.time());
			leadRow(p, l, y, full, pl.pos(), text, Util.pretty(pl.type()));
			y += ROW_H;
			used++;
		}
		for (Tracker.Activity a : t.recentActivity()) {
			if (used >= ROWS - 1) break;
			String text = "* " + a.what() + (a.who() != null ? " by " + a.who() : " (nobody in sight)") + "  " + where(p, a.pos()) + " " + ago(now - a.time());
			leadRow(p, l, y, full, a.pos(), text, a.what());
			y += ROW_H;
			used++;
		}
		for (Tracker.BaseWatch w : t.recentBaseWatches()) {
			if (used >= ROWS - 1) break;
			String text = "! " + w.label() + " changed: " + w.what() + "  " + where(p, w.pos()) + " " + ago(now - w.time());
			leadRow(p, l, y, full, w.pos(), text, w.label());
			y += ROW_H;
			used++;
		}
		for (Sightings.Sighting s : Sightings.INSTANCE.all(t.dimension())) {
			if (used >= ROWS) break;
			leadRow(p, l, y, full, s.pos(), "Seen " + s.name() + "  " + where(p, s.pos()) + " " + ago(now - s.time()), s.name());
			y += ROW_H;
			used++;
		}
		if (used == 1) {
			info(l, y, full, "No world events, placements, activity or players seen yet");
			y += ROW_H;
		}
		return y;
	}

	private int session(LocalPlayer p, int l, int y, int full) {
		Tracker t = Tracker.INSTANCE;
		int half = CELL_W, r = l + CELL_W + GAP;
		long mins = (System.currentTimeMillis() - Perf.sessionStart) / 60000L;
		info(l, y, half, "Playing for " + (mins >= 60 ? mins / 60 + "h " + mins % 60 + "m" : mins + "m"));
		info(r, y, half, "Areas found: " + Perf.sessionAreas + " (now " + t.clusters.size() + ")");
		y += ROW_H;
		info(l, y, half, "Placements seen: " + Perf.sessionPlacements);
		info(r, y, half, "Players seen: " + Perf.sessionPlayers);
		y += ROW_H;
		int[] c = t.ages.counts(p.getBlockX() >> 4, p.getBlockZ() >> 4, Math.max(8, Math.min(48, Config.INSTANCE.radiusChunks * 2)));
		info(l, y, half, "Chunks near: " + c[0] + " old / " + c[1] + " new");
		info(r, y, half, "Chunk ages saved: " + t.ages.size());
		y += ROW_H;
		info(l, y, half, "World events: " + t.worldEvents().size());
		info(r, y, half, "Marks learned: " + t.learning.marks());
		y += ROW_H;
		info(l, y, half, "Tools on: " + Tools.countOn() + "/" + Tools.all().size());
		info(r, y, half, "Remembered areas: " + AreaMemory.INSTANCE.all().size());
		y += ROW_H;
		info(l, y, half, "Block hook: " + (BlockEvents.working() ? "working" : "not seen yet"));
		info(r, y, half, "Palette: " + (!Config.INSTANCE.newChunkPalette ? "off" : !PaletteReader.available() ? "not readable"
			: !t.ages.paletteTrusted() ? "switched off" : "on"));
		y += ROW_H;
		info(l, y, half, String.format(Locale.ROOT, "Scan %.2f ms/tick, %d fps", Perf.msPerTick, Perf.fps));
		info(r, y, half, "Errors: " + Perf.errors);
		return y + ROW_H;
	}
}
