package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Friends are ignored everywhere (no sightings, no placement alerts, their name on a sign does not count).
 * Watch-listed players trigger a notice when they join or come into view.
 */
public final class FriendsScreen extends BaseMenu {
	private static final int ROWS = 6;
	private boolean watchMode = false;
	private int page = 0;

	public FriendsScreen(Screen previous) {
		super("Friends and watch list", previous);
	}

	private static void addName(boolean watch, String name) {
		Config cfg = Config.INSTANCE;
		String lower = name.toLowerCase(Locale.ROOT).trim();
		if (lower.isEmpty()) return;
		if (watch) {
			cfg.friends.remove(lower);
			if (!cfg.watchList.contains(lower)) cfg.watchList.add(lower);
		} else {
			cfg.watchList.remove(lower);
			if (!cfg.friends.contains(lower)) cfg.friends.add(lower);
		}
		Message.force("Added " + name + " to " + (watch ? "the watch list" : "friends"));
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		Minecraft mc = Minecraft.getInstance();
		int l = left(), r = right(), w = CELL_W;
		int y = top(10);

		nav(l, y, w, "Editing: " + (watchMode ? "Watch list" : "Friends"), () -> {
			watchMode = !watchMode;
			page = 0;
		});
		add(r, y, w, "Add player I'm looking at", () -> {
			Player p = Util.lookedAtPlayer(mc);
			if (p == null) Message.force("No player in the middle of your view");
			else addName(watchMode, p.getName().getString());
		});
		y += ROW_H;

		List<String> mine = watchMode ? cfg.watchList : cfg.friends;
		String self = mc.player == null ? "" : mc.player.getName().getString().toLowerCase(Locale.ROOT);
		TreeSet<String> onlineSet = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (String n : Labels.onlineNamesExact(mc)) {
			String lower = n.toLowerCase(Locale.ROOT);
			if (lower.equals(self) || cfg.friends.contains(lower) || cfg.watchList.contains(lower)) continue;
			onlineSet.add(n);
		}
		List<String> online = new ArrayList<>(onlineSet);

		int pages = Math.max(1, (Math.max(mine.size(), online.size()) + ROWS - 1) / ROWS);
		page = Math.max(0, Math.min(page, pages - 1));

		info(l, y, w, (watchMode ? "Watch list" : "Friends") + " (" + mine.size() + ")  click = remove");
		info(r, y, w, "On the server  click = add");
		y += ROW_H;

		for (int i = 0; i < ROWS; i++) {
			int idx = page * ROWS + i;
			if (idx < mine.size()) {
				String name = mine.get(idx);
				add(l, y, w, "X  " + clip(name, 22), () -> mine.remove(name));
			}
			if (idx < online.size()) {
				String name = online.get(idx);
				add(r, y, w, "+  " + clip(name, 22), () -> addName(watchMode, name));
			}
			y += ROW_H;
		}

		nav(l, y, 60, "< Prev", () -> page--);
		btn(l + 62, y, CELL_W * 2 + GAP - 124, "Page " + (page + 1) + "/" + pages, () -> {});
		nav(r + w - 60, y, 60, "Next >", () -> page++);
		y += ROW_H;

		add(l, y, w, "Clear this list", () -> mine.clear());
		backButton(r, y, w);
	}
}
