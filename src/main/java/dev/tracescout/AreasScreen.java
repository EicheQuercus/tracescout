package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Browse remembered areas: click one to copy its coordinates, star it, tag it, toggle visited, or delete it.
 * Sort and filter, and build a visiting route through the ones you have not been to.
 */
public final class AreasScreen extends Screen {
	private static final int PER_PAGE = 6;
	private static final String[] SORTS = {"Nearest", "Strongest", "Newest"};
	private static final String[] FILTERS = {"All", "Not visited", "Starred"};
	private static int sort = 0, filter = 0; // remembered while the game is open
	private final Screen previous;
	private int page = 0;

	public AreasScreen(Screen previous) {
		super(Component.literal("Remembered areas"));
		this.previous = previous;
	}

	private static String clip(String s, int n) {
		return s.length() > n ? s.substring(0, n - 3) + "..." : s;
	}

	private static String tagShort(String tag) {
		return tag == null || tag.isEmpty() ? "tag" : clip(tag, 7);
	}

	private static String nextTag(String tag) {
		String[] t = AreaMemory.TAGS;
		int idx = 0;
		for (int i = 0; i < t.length; i++) if (t[i].equals(tag == null ? "" : tag)) idx = i;
		return t[(idx + 1) % t.length];
	}

	@Override
	protected void init() {
		Minecraft mc = Minecraft.getInstance();
		AreaMemory.INSTANCE.ensureLoaded(mc);
		LocalPlayer player = mc.player;
		String dim = Tracker.INSTANCE.dimension();
		long nowMs = System.currentTimeMillis();
		List<AreaMemory.Area> list = new ArrayList<>();
		for (AreaMemory.Area a : AreaMemory.INSTANCE.all()) {
			if (filter == 1 && a.visited) continue;
			if (filter == 2 && !a.starred) continue;
			list.add(a);
		}
		Comparator<AreaMemory.Area> byDist = Comparator.comparingDouble(a -> player == null ? 0 : sq(a.x - player.getX()) + sq(a.z - player.getZ()));
		Comparator<AreaMemory.Area> order = switch (sort) {
			case 1 -> Comparator.comparingInt((AreaMemory.Area a) -> -a.confidence).thenComparing(byDist);
			case 2 -> Comparator.comparingLong((AreaMemory.Area a) -> -a.firstSeen).thenComparing(byDist);
			default -> byDist;
		};
		list.sort(Comparator
			.comparing((AreaMemory.Area a) -> a.visited)
			.thenComparing(a -> !a.dim.equals(dim))
			.thenComparing(a -> !a.starred)
			.thenComparing(order));

		int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.max(0, Math.min(page, pages - 1));

		int rowH = 22, w = 390;
		int x = this.width / 2 - w / 2;
		int top = Math.max(6, this.height / 2 - ((PER_PAGE + 5) * rowH) / 2);
		int y = top;

		int third = (w - 4) / 3;
		button(x, y, third, "Sort: " + SORTS[sort], () -> {
			sort = (sort + 1) % SORTS.length;
			page = 0;
		}, false);
		button(x + third + 2, y, third, "Show: " + FILTERS[filter], () -> {
			filter = (filter + 1) % FILTERS.length;
			page = 0;
		}, false);
		button(x + 2 * (third + 2), y, third, "Copy route", () -> {
			if (player == null) return;
			List<AreaMemory.Area> route = AreaMemory.INSTANCE.route(player, dim, filter == 2);
			if (route.isEmpty()) {
				Message.force("No unvisited areas to route through");
				return;
			}
			StringBuilder sb = new StringBuilder();
			int n = 1;
			for (AreaMemory.Area a : route) sb.append(n++).append(") ").append(a.x).append(' ').append(a.y).append(' ').append(a.z).append(" | ").append(a.label).append('\n');
			boolean ok = Util.copyToClipboard(mc, sb.toString());
			Message.force((ok ? "Copied a route of " : "Route of ") + route.size() + " stops, about " + Math.round(AreaMemory.routeLength(player, route)) + " blocks");
		}, false);
		y += rowH;

		if (list.isEmpty()) {
			button(x, y, w, "Nothing to show here. Strong areas are saved automatically.", () -> {}, false);
			y += rowH;
		}
		int end = Math.min(list.size(), (page + 1) * PER_PAGE);
		for (int i = page * PER_PAGE; i < end; i++) {
			AreaMemory.Area a = list.get(i);
			BlockPos pos = new BlockPos(a.x, a.y, a.z);
			String where = a.dim.equals(dim) && player != null
				? Util.distance(player, pos) + "m " + Util.vertical(player, pos)
				: a.dim.replace("minecraft:", "");
			boolean growing = a.grewAt > 0 && nowMs - a.grewAt < 600_000L;
			boolean watched = a.watch != null || a.watchPending;
			String text = (a.visited ? "[x] " : "[ ] ") + (growing ? "^ " : "") + (watched ? "W " : "") + clip(a.label, 22) + " " + a.confidence + "% " + where;
			button(x, y, w - 174, text, () -> {
				String coords = a.x + " " + a.y + " " + a.z;
				String other = Util.crossDim(a.dim, a.x, a.z);
				boolean ok = Util.copyToClipboard(Minecraft.getInstance(), coords);
				Message.force((ok ? "Copied " : "") + coords + (other.isEmpty() ? "" : "  (" + other + ")"));
			}, false);
			button(x + w - 172, y, 22, a.starred ? "*" : "-", () -> a.starred = !a.starred);
			button(x + w - 148, y, 44, tagShort(a.tag), () -> a.tag = nextTag(a.tag));
			button(x + w - 102, y, 50, a.visited ? "Done" : "New", () -> a.visited = !a.visited);
			button(x + w - 50, y, 22, watched ? "W✓" : "W", () -> {
				if (watched) {
					a.watch = null;
					a.watchAt = 0;
					a.watchPending = false;
					Message.force("No longer watching " + (a.label == null || a.label.isEmpty() ? "this area" : a.label));
				} else {
					a.watch = null;
					a.watchAt = 0;
					a.watchPending = true;
					Message.force("Watching for changes in " + (a.label == null || a.label.isEmpty() ? "this area" : a.label)
						+ " (starts as soon as its chunks are loaded)");
				}
			});
			button(x + w - 26, y, 26, "X", () -> AreaMemory.INSTANCE.all().remove(a));
			y += rowH;
		}
		y = top + (PER_PAGE + 1) * rowH;

		button(x, y, 80, "< Prev", () -> page--, false);
		button(x + 82, y, w - 164, "Page " + (page + 1) + "/" + pages + "  (" + list.size() + " areas)", () -> {}, false);
		button(x + w - 80, y, 80, "Next >", () -> page++, false);
		y += rowH;

		button(x, y, w / 2 - 2, "Export to file", () -> {
			java.nio.file.Path out = AreaMemory.INSTANCE.export(Minecraft.getInstance());
			Message.force(out == null ? "Export failed (see the game log)" : "Saved " + out);
		}, false);
		button(x + w / 2 + 2, y, w / 2 - 2, "Copy list", () -> {
			boolean ok = Util.copyToClipboard(Minecraft.getInstance(), AreaMemory.INSTANCE.asText());
			Message.force(ok ? "Copied " + AreaMemory.INSTANCE.all().size() + " areas" : "Could not copy");
		}, false);
		y += rowH;

		button(x, y, w / 2 - 2, "Delete visited", () -> AreaMemory.INSTANCE.all().removeIf(a -> a.visited));
		this.addRenderableWidget(Button.builder(Component.literal("Back"),
			b -> Minecraft.getInstance().setScreenAndShow(previous)).bounds(x + w / 2 + 2, y, w / 2 - 2, 20).build());
	}

	private static double sq(double v) {
		return v * v;
	}

	private void button(int x, int y, int w, String label, Runnable action) {
		button(x, y, w, label, action, true);
	}

	/** {@code save} says whether the action changed the remembered areas (so they get written to disk). */
	private void button(int x, int y, int w, String label, Runnable action, boolean save) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			action.run();
			if (save) AreaMemory.INSTANCE.markDirty();
			AreaMemory.INSTANCE.save();
			this.rebuildWidgets();
		}).bounds(x, y, w, 20).build());
	}
}
