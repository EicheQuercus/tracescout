package dev.tracescout;

import net.minecraft.client.gui.screens.Screen;

import java.util.List;
import java.util.Locale;

/** Pick which words on a sign count as a hint ("base", "farm",...). Words you typed into the config file are kept. */
public final class KeywordsScreen extends BaseMenu {
	private static final List<String> PRESETS = List.of(
		"base", "home", "house", "spawn", "farm", "storage", "shop", "mine", "stash", "portal", "trap", "private",
		"keep out", "warp", "vault", "claim", "hideout", "bunker", "hq", "grinder", "sorter", "do not enter", "tunnel", "mob");
	private static final int PER_PAGE = 12; // 2 columns x 6 rows
	private int page = 0;

	public KeywordsScreen(Screen previous) {
		super("Sign keywords", previous);
	}

	private static boolean has(Config cfg, String word) {
		for (String k : cfg.signKeywords) if (k != null && k.trim().equalsIgnoreCase(word)) return true;
		return false;
	}

	private static void toggle(Config cfg, String word) {
		if (has(cfg, word)) cfg.signKeywords.removeIf(k -> k != null && k.trim().equalsIgnoreCase(word));
		else cfg.signKeywords.add(word.toLowerCase(Locale.ROOT));
	}

	@Override
	protected void init() {
		Config cfg = Config.INSTANCE;
		int pages = Math.max(1, (PRESETS.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		int l = left(), r = right(), w = CELL_W;
		int y = top(9);

		int start = page * PER_PAGE;
		for (int i = 0; i < PER_PAGE; i++) {
			int idx = start + i;
			if (idx >= PRESETS.size()) break;
			String word = PRESETS.get(idx);
			int x = (i % 2 == 0) ? l : r;
			add(x, y + (i / 2) * ROW_H, w, (has(cfg, word) ? "[x] " : "[ ] ") + word, () -> toggle(cfg, word));
		}
		y += 6 * ROW_H;

		nav(l, y, 70, "< Prev", () -> page--);
		btn(l + 72, y, CELL_W * 2 + GAP - 144, "Page " + (page + 1) + "/" + pages + "   (" + cfg.signKeywords.size() + " active)", () -> {});
		nav(r + w - 70, y, 70, "Next >", () -> page++);
		y += ROW_H;

		add(l, y, w, "Clear all", () -> cfg.signKeywords.clear());
		backButton(r, y, w);
	}
}
