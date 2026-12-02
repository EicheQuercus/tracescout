package dev.tracescout;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * The full settings screen: a sidebar with a search box and the categories, and one long scrolling list of every
 * setting, each category opened by a centered title (the sidebar jumps to it and highlights the one on screen).
 * Values sit on wide buttons on the right; a line above the bottom bar explains whatever you point at.
 * Every change saves immediately.
 *
 * Layout and drawing live in this one class. The only Minecraft rendering calls it makes are
 * {@code extractRenderState}, {@code fill} and {@code text}, the same ones the HUD already uses.
 */
public final class TraceScoutMenu extends Screen {
	// ---- categories --------------------------------------------------------------------------------------------
	private enum Cat {
		OVERVIEW("Overview", "Status at a glance and the switches you use most."),
		TOOLS("Tools", "Switch each tool on or off. A tool that is off costs nothing to run."),
		DETECTION("Detection", "What Trace Scout looks for, and how far."),
		MINING("Mining", "Which heights count as strip mining, and tunnel shapes."),
		SCORING("Scoring", "How signals turn into a confidence percentage."),
		DISPLAY("Display", "The HUD, messages, alerts and logs."),
		LIBRARY("Library", "Remembered areas, friends, muted spots and quiet zones."),
		PERFORMANCE("Performance", "What the mod costs your machine, and how to lower it."),
		SYSTEM("System", "Profiles, logs, help and the panic button.");

		final String title, blurb;

		Cat(String title, String blurb) {
			this.title = title;
			this.blurb = blurb;
		}
	}

	// ---- rows --------------------------------------------------------------------------------------------------
	private static final int HEADER = 0, NOTE = 1, TOGGLE = 2, STEPPER = 3, BUTTON = 4, LIVE = 5, SECTION = 6, SLIDER = 7;

	/** An untouched copy of the settings, so rows can tell which ones the player changed and reset them. */
	private static final Config DEFAULT_CONFIG = new Config();
	/** Categories folded away; a search always overrides the folded state. */
	private static final java.util.Set<Cat> collapsed = java.util.EnumSet.noneOf(Cat.class);

	private static final class Row {
		final int kind;
		final String label, desc;
		Supplier<String> value = () -> "";
		Runnable minus, plus, click;
		boolean persist = true;
		boolean rebuild = true;
		Cat cat;
		// sliders
		DoubleSupplier dget;
		DoubleConsumer dset;
		double lo, hi, snap;
		DoubleFunction<String> fmt;
		// modified vs default, and how to put it back
		Supplier<Boolean> modified;
		Runnable reset;

		Row(int kind, String label, String desc) {
			this.kind = kind;
			this.label = label;
			this.desc = desc;
		}
	}

	private static Row header(String text) {
		return new Row(HEADER, text, "");
	}

	private static Row note(String text) {
		return new Row(NOTE, text, "");
	}

	private static Row live(String label, String desc, Supplier<String> value) {
		Row r = new Row(LIVE, label, desc);
		r.value = value;
		return r;
	}

	private static String onOff(boolean b) {
		return b ? "§aON" : "§cOFF";
	}

	private static Row toggle(String label, String desc, BooleanSupplier get, Consumer<Boolean> set, boolean def) {
		Row r = new Row(TOGGLE, label, desc);
		r.value = () -> onOff(get.getAsBoolean());
		r.click = () -> set.accept(!get.getAsBoolean());
		r.modified = () -> get.getAsBoolean() != def;
		r.reset = () -> set.accept(def);
		return r;
	}

	/** A button that shows a changing value and does something when pressed (cycle a choice, run an action). */
	private static Row button(String label, String desc, Supplier<String> value, Runnable click) {
		Row r = new Row(BUTTON, label, desc);
		r.value = value;
		r.click = click;
		return r;
	}

	private static Row action(String label, String desc, String buttonText, Runnable click) {
		return button(label, desc, () -> buttonText, click);
	}

	private static Row link(String label, String desc, Supplier<Screen> next) {
		Row r = button(label, desc, () -> "Open  >", () -> Minecraft.getInstance().setScreenAndShow(next.get()));
		r.persist = false;
		r.rebuild = false;
		return r;
	}

	private static Row intStep(String label, String desc, IntSupplier get, IntConsumer set, int step, int lo, int hi, String unit, int def) {
		Row r = new Row(STEPPER, label, desc);
		r.value = () -> get.getAsInt() + unit;
		r.minus = () -> set.accept(Math.max(lo, get.getAsInt() - step));
		r.plus = () -> set.accept(Math.min(hi, get.getAsInt() + step));
		r.modified = () -> get.getAsInt() != def;
		r.reset = () -> set.accept(def);
		return r;
	}

	private static double prevPreset(double cur, double[] p) {
		for (int i = p.length - 1; i >= 0; i--) if (p[i] < cur - 1e-9) return p[i];
		return Math.min(cur, p[0]);
	}

	private static double nextPreset(double cur, double[] p) {
		for (double v : p) if (v > cur + 1e-9) return v;
		return Math.max(cur, p[p.length - 1]);
	}

	private static Row presetD(String label, String desc, DoubleSupplier get, DoubleConsumer set, double[] p, java.util.function.DoubleFunction<String> fmt, double def) {
		Row r = new Row(STEPPER, label, desc);
		r.value = () -> fmt.apply(get.getAsDouble());
		r.minus = () -> set.accept(prevPreset(get.getAsDouble(), p));
		r.plus = () -> set.accept(nextPreset(get.getAsDouble(), p));
		r.modified = () -> Math.abs(get.getAsDouble() - def) > 1e-9;
		r.reset = () -> set.accept(def);
		return r;
	}

	private static Row presetI(String label, String desc, IntSupplier get, IntConsumer set, int[] p, String unit, int def) {
		double[] d = new double[p.length];
		for (int i = 0; i < p.length; i++) d[i] = p[i];
		return presetD(label, desc, get::getAsInt, v -> set.accept((int) Math.round(v)), d, v -> (long) v + unit, def);
	}

	/** A row with a drag slider; the value is snapped and clamped as it moves. */
	private static Row slider(String label, String desc, DoubleSupplier get, DoubleConsumer set,
			double lo, double hi, double snap, DoubleFunction<String> fmt, double def) {
		Row r = new Row(SLIDER, label, desc);
		r.dget = get;
		r.dset = set;
		r.lo = lo;
		r.hi = hi;
		r.snap = snap;
		r.fmt = fmt;
		r.value = () -> fmt.apply(get.getAsDouble());
		r.modified = () -> Math.abs(get.getAsDouble() - def) > 1e-9;
		r.reset = () -> set.accept(def);
		return r;
	}

	private static String num(double v) {
		return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
	}

	// ---- remembered between openings ---------------------------------------------------------------------------
	/** Index of the first row shown. All categories form one list; the sidebar jumps to a category's title. */
	private static int scroll = 0;
	/** Category to jump to on the next layout (set by {@link #openAt}). */
	private static Cat jumpTo = null;
	private static String query = "";
	/** The open menu, so "Open" rows can hand it to the next screen as its Back target. */
	private static TraceScoutMenu current;

	// ---- layout (recomputed in init) ---------------------------------------------------------------------------
	private static final int ROW = 24, SECTION_H = 34, SUB_H = 26, NOTE_H = 16, FOOTER_H = 34, SEARCH_H = 30, DESC_H = 24, CAT_STEP = 22;
	private int sideW, px, pw, labelX, ctrlW, ctrlX, listTop, listBottom, maxScroll, catStep = CAT_STEP, catTop = SEARCH_H + 8;
	private List<Row> rows = new ArrayList<>();
	/** The rows on screen and where each one starts. */
	private final List<Row> shown = new ArrayList<>();
	private final List<Integer> shownY = new ArrayList<>();
	private net.minecraft.client.gui.components.EditBox search;
	private boolean searchFocused;
	private Button panicBtn, doneBtn;

	public TraceScoutMenu() {
		super(Component.literal("Trace Scout"));
	}

	/** Opens the menu at a category by name (for example "tools"). */
	public static TraceScoutMenu openAt(String category) {
		for (Cat c : Cat.values()) if (c.name().equalsIgnoreCase(category)) {
			jumpTo = c;
			collapsed.remove(c);
		}
		query = "";
		return new TraceScoutMenu();
	}

	private static int height(Row r) {
		return switch (r.kind) {
			case SECTION -> SECTION_H;
			case HEADER -> SUB_H;
			case NOTE -> NOTE_H;
			default -> ROW;
		};
	}

	/** Normalizes search/label text: lower-case and collapses hyphens/underscores/extra spaces. */
	private static String norm(String s) {
		if (s == null) return "";
		StringBuilder sb = new StringBuilder(s.length());
		boolean prevSpace = true;
		for (int i = 0; i < s.length(); i++) {
			char ch = Character.toLowerCase(s.charAt(i));
			if (Character.isLetterOrDigit(ch)) {
				sb.append(ch);
				prevSpace = false;
			} else if (!prevSpace) {
				sb.append(' ');
				prevSpace = true;
			}
		}
		if (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') sb.setLength(sb.length() - 1);
		return sb.toString();
	}

	/**
	 * Ranks how well a setting row matches a search query: 0 = exact label match, 1 = label starts with query,
	 * 2 = label contains query (or all query words), 3 = category + label + description contains all query words,
	 * -1 = no match.
	 */
	static int searchRank(String label, String desc, String catTitle, String query) {
		String q = norm(query);
		if (q.isEmpty()) return 0;
		String l = norm(label);
		String qFlat = q.replace(" ", "");
		String lFlat = l.replace(" ", "");
		if (l.equals(q) || lFlat.equals(qFlat)) return 0;
		if (l.startsWith(q) || lFlat.startsWith(qFlat)) return 1;
		if (l.contains(q) || lFlat.contains(qFlat)) return 2;
		String[] words = q.split(" ");
		boolean allInLabel = true;
		for (String w : words) {
			if (!l.contains(w)) {
				allInLabel = false;
				break;
			}
		}
		if (allInLabel) return 2;
		String combined = norm(catTitle) + " " + l + " " + norm(desc);
		String combinedFlat = combined.replace(" ", "");
		if (combinedFlat.contains(qFlat)) return 3;
		for (String w : words) {
			if (!combined.contains(w)) return -1;
		}
		return 3;
	}

	/** Every category's rows in one list, each category opened by a centered title; filtered and ranked by search text. */
	private static List<Row> allRows(String q) {
		List<Row> out = new ArrayList<>();
		String needle = q == null ? "" : q.trim();
		if (needle.isEmpty()) {
			for (Cat c : Cat.values()) {
				Row title = new Row(SECTION, c.title, c.blurb);
				title.cat = c;
				List<Row> page = pageRows(c);
				for (Row r : page) r.cat = c;
				out.add(title);
				if (!collapsed.contains(c)) out.addAll(page);
			}
			return out;
		}
		List<Row> exact = new ArrayList<>();
		List<Row> labelHits = new ArrayList<>();
		List<Row> descHits = new ArrayList<>();
		for (Cat c : Cat.values()) {
			List<Row> page = pageRows(c);
			for (Row r : page) {
				r.cat = c;
				if (r.kind == HEADER || r.kind == NOTE) continue;
				int rank = searchRank(r.label, r.desc, c.title, needle);
				if (rank == 0) exact.add(r);
				else if (rank == 1 || rank == 2) labelHits.add(r);
				else if (rank == 3) descHits.add(r);
			}
		}
		// Order label hits: starts-with (rank 1) before mid-label (rank 2), preserving menu order within each tier
		labelHits.sort((a, b) -> Integer.compare(
			searchRank(a.label, a.desc, a.cat.title, needle),
			searchRank(b.label, b.desc, b.cat.title, needle)));
		out.addAll(exact);
		out.addAll(labelHits);
		if (!descHits.isEmpty()) {
			if (!exact.isEmpty() || !labelHits.isEmpty()) {
				out.add(header("Also in descriptions"));
			}
			out.addAll(descHits);
		}
		if (out.isEmpty()) out.add(note("No settings match \"" + needle + "\"."));
		return out;
	}

	@Override
	protected void init() {
		current = this;
		Font font = Minecraft.getInstance().font;
		sideW = Math.max(100, Math.min(170, this.width / 4));
		px = sideW;
		pw = this.width - sideW;
		int pad = Math.max(12, pw / 12);
		ctrlW = Math.max(100, Math.min(190, pw * 3 / 10));
		ctrlX = px + pw - pad - ctrlW;
		labelX = px + pad;
		listTop = 6;
		listBottom = this.height - FOOTER_H - DESC_H;

		rows = allRows(query);

		// the furthest scroll: the end of the list fits, and every category title can still reach the top
		int room = listBottom - listTop, used = 0, fit = Math.max(0, rows.size() - 1);
		for (int i = rows.size() - 1; i >= 0; i--) {
			used += height(rows.get(i));
			if (used > room) break;
			fit = i;
		}
		maxScroll = fit;
		for (int i = 0; i < rows.size(); i++) if (rows.get(i).kind == SECTION) maxScroll = Math.max(maxScroll, Math.min(i, rows.size() - 1));
		if (jumpTo != null) {
			for (int i = 0; i < rows.size(); i++) if (rows.get(i).kind == SECTION && rows.get(i).cat == jumpTo) scroll = i;
			jumpTo = null;
		}
		scroll = Math.max(0, Math.min(scroll, maxScroll));

		// search box (kept across rebuilds so typing is not interrupted)
		if (search == null) {
			search = new net.minecraft.client.gui.components.EditBox(font, 8, 7, sideW - 16, 16, Component.literal("Search"));
			search.setMaxLength(40);
			search.setHint(Component.literal("Search..."));
			search.setResponder(s -> {
				if (s.equals(query)) return;
				query = s;
				scroll = 0;
				searchFocused = true;
				this.rebuildWidgets();
			});
			search.setValue(query);
		} else {
			search.setWidth(sideW - 16);
			if (!search.getValue().equals(query)) search.setValue(query);
		}
		this.addRenderableWidget(search);
		if (searchFocused) {
			this.setFocused(search);
			search.setFocused(true);
		}

		// categories: invisible buttons, the labels are drawn in the overlay (compressed on short windows so they never overlap the footer)
		int sideBottom = this.height - FOOTER_H;
		catStep = Math.max(12, Math.min(CAT_STEP, (sideBottom - (SEARCH_H + 4)) / Cat.values().length));
		catTop = SEARCH_H + (catStep < 18 ? 4 : 8);
		int y = catTop;
		for (Cat c : Cat.values()) {
			final Cat target = c;
			int by0 = y - (catStep < 18 ? 2 : 4);
			int bh = Math.min(catStep - 2, sideBottom - by0);
			if (bh >= 8) {
				Button b = Button.builder(Component.empty(), btn -> {
					query = "";
					search.setValue("");
					searchFocused = false;
					jumpTo = target;
					collapsed.remove(target);
					this.rebuildWidgets();
				}).bounds(0, by0, sideW, bh).build();
				b.setAlpha(0f);
				this.addRenderableWidget(b);
			}
			y += catStep;
		}

		// rows on screen
		shown.clear();
		shownY.clear();
		int ry = listTop;
		for (int i = scroll; i < rows.size(); i++) {
			Row r = rows.get(i);
			int h = height(r);
			if (ry + h > listBottom) break;
			shown.add(r);
			shownY.add(ry);
			int by = ry + (h - 20) / 2;
			switch (r.kind) {
				case TOGGLE, BUTTON -> this.addRenderableWidget(Button.builder(Component.literal(r.value.get()), b -> press(r, r.click))
					.bounds(ctrlX, by, ctrlW, 20).build());
				case STEPPER -> {
					this.addRenderableWidget(Button.builder(Component.literal("<"), b -> press(r, r.minus)).bounds(ctrlX, by, 20, 20).build());
					this.addRenderableWidget(Button.builder(Component.literal(">"), b -> press(r, r.plus)).bounds(ctrlX + ctrlW - 20, by, 20, 20).build());
				}
				case SLIDER -> {
					double span = r.hi - r.lo;
					double cur = r.dget.getAsDouble();
					double frac = span <= 0 ? 0 : Math.min(1, Math.max(0, (cur - r.lo) / span));
					DoubleFunction<Double> snapVal = f -> {
						double v = r.lo + f * span;
						v = Math.round(v / r.snap) * r.snap;
						return Math.min(r.hi, Math.max(r.lo, v));
					};
					TraceSlider s = new TraceSlider(ctrlX, by, ctrlW, 20, frac,
						f -> r.dset.accept(snapVal.apply(f)),
						f -> r.fmt.apply(snapVal.apply(f)),
						() -> {
							searchFocused = false;
							Config.INSTANCE.changed();
							Config.INSTANCE.save();
							this.rebuildWidgets();
						});
					this.addRenderableWidget(s);
				}
				case SECTION -> {
					if (query == null || query.trim().isEmpty()) {
						final Cat target = r.cat;
						Button fold = Button.builder(Component.empty(), btn -> {
							if (collapsed.contains(target)) collapsed.remove(target); else collapsed.add(target);
							this.rebuildWidgets();
						}).bounds(px, ry, pw, h).build();
						fold.setAlpha(0f);
						this.addRenderableWidget(fold);
					}
				}
				default -> {
				}
			}
			if (r.modified != null && r.modified.get()) {
				this.addRenderableWidget(Button.builder(Component.literal("↺"), b -> press(r, r.reset))
					.bounds(ctrlX - 18, ry + (h - 16) / 2, 16, 16).build());
			}
			ry += h;
		}

		// bottom bar
		int fy = this.height - FOOTER_H + 7;
		int bw = Math.min(150, (this.width - 32) / 3);
		panicBtn = Button.builder(Component.literal("§cPanic: hide all"), b -> {
			Minecraft mc = Minecraft.getInstance();
			if (!TraceScoutClient.panicKeyBound()) {
				Message.force("Bind the Panic key in Controls first so you can un-hide");
				return;
			}
			TraceScoutClient.enterPanic(mc);
		}).bounds(16, fy, bw, 20).build();
		doneBtn = Button.builder(Component.literal("§aDone"), b -> this.onClose()).bounds(this.width - 16 - bw, fy, bw, 20).build();
		this.addRenderableWidget(panicBtn);
		this.addRenderableWidget(doneBtn);
	}

	@Override
	protected void setInitialFocus() {
		if (searchFocused && search != null) {
			this.setFocused(search);
			search.setFocused(true);
			return;
		}
		super.setInitialFocus();
	}

	private void press(Row r, Runnable action) {
		if (action == null) return;
		action.run();
		searchFocused = false;
		if (r.persist) {
			Config.INSTANCE.changed();
			Config.INSTANCE.save();
		}
		if (r.rebuild) this.rebuildWidgets();
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY == 0) return false;
		if (mouseX > sideW && mouseY < listBottom) {
			int next = Math.max(0, Math.min(maxScroll, scroll + (scrollY > 0 ? -1 : 1)));
			if (next != scroll) {
				scroll = next;
				searchFocused = search != null && search.isFocused();
				this.rebuildWidgets();
			}
			return true;
		}
		return false;
	}

	/** The category whose part of the list is at the top of the screen, highlighted in the sidebar. */
	private Cat activeCat() {
		if (!shown.isEmpty() && shown.get(0).cat != null) return shown.get(0).cat;
		return Cat.OVERVIEW;
	}

	// ---- drawing -----------------------------------------------------------------------------------------------
	private static final int SIDE_BG = 0x99000000, SEARCH_BG = 0x66000000, BAR_BG = 0xA0000000, LINE = 0x40FFFFFF;

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		try {
			overlay(g, mouseX, mouseY);
		} catch (RuntimeException e) {
			Perf.error("menu", e);
		}
	}

	private static String fit(Font font, String s, int w) {
		if (font.width(s) <= w) return s;
		String t = s;
		while (t.length() > 1 && font.width(t + "...") > w) t = t.substring(0, t.length() - 1);
		return t + "...";
	}

	/** Fills a band, leaving holes where widgets sit (the overlay is drawn after the widgets, so it must not cover them). */
	private static void fillAround(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int color, int[]... holes) {
		if (holes.length == 0) {
			g.fill(x0, y0, x1, y1, color);
			return;
		}
		int hy0 = holes[0][1], hy1 = holes[0][3];
		g.fill(x0, y0, x1, hy0, color);
		g.fill(x0, hy1, x1, y1, color);
		int x = x0;
		for (int[] h : holes) {
			g.fill(x, hy0, h[0], hy1, color);
			x = h[2];
		}
		g.fill(x, hy0, x1, hy1, color);
	}

	private static int[] rect(net.minecraft.client.gui.components.AbstractWidget w) {
		return new int[]{w.getX(), w.getY(), w.getX() + w.getWidth(), w.getY() + w.getHeight()};
	}

	private void overlay(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		Config cfg = Config.INSTANCE;
		Tracker t = Tracker.INSTANCE;
		int sideBottom = this.height - FOOTER_H;

		// sidebar: a darker search strip on top, then the categories
		fillAround(g, 0, 0, sideW, SEARCH_H, SEARCH_BG, rect(search));
		g.fill(0, SEARCH_H, sideW, sideBottom, SIDE_BG);
		Cat active = query.isEmpty() ? activeCat() : null;
		int padTop = catStep < 18 ? 2 : 4;
		int cy = catTop;
		for (Cat c : Cat.values()) {
			if (cy + 8 > sideBottom) break;
			boolean hover = mouseX >= 0 && mouseX < sideW && mouseY >= cy - padTop && mouseY < Math.min(sideBottom, cy - padTop + catStep - 2);
			if (c == active) g.fill(6, cy - (padTop - 1), 8, Math.min(sideBottom, cy + Math.min(11, catStep - 3)), 0xFFFFFFFF);
			int color = c == active ? 0xFFFFFFFF : hover ? 0xFFE8E8E8 : 0xFFA8A8A8;
			g.text(font, fit(font, c.title, sideW - 26), 16, cy, color, true);
			cy += catStep;
		}

		// rows
		Row hovered = null;
		int labelW = ctrlX - labelX - 10;
		for (int i = 0; i < shown.size(); i++) {
			Row r = shown.get(i);
			int y = shownY.get(i), h = height(r);
			boolean isHover = mouseX >= px && mouseY >= y && mouseY < y + h && mouseY < listBottom;
			if (isHover) hovered = r;
			switch (r.kind) {
				case SECTION -> {
					boolean folded = (query == null || query.trim().isEmpty()) && collapsed.contains(r.cat);
					String s = "§l" + (folded ? "▸ " : "▾ ") + r.label;
					g.text(font, s, px + pw / 2 - font.width(s) / 2, y + 16, 0xFFFFFFFF, true);
				}
				case HEADER -> g.text(font, r.label, px + pw / 2 - font.width(r.label) / 2, y + 11, 0xFFE0E0E0, true);
				case NOTE -> g.text(font, "§7" + fit(font, r.label, pw - 2 * (labelX - px)), labelX, y + 4, 0xFFFFFFFF, false);
				default -> {
					boolean modified = r.modified != null && r.modified.get();
					if (isHover) g.fill(labelX - 6, y + 1, modified ? ctrlX - 20 : ctrlX - 4, y + h - 1, 0x22FFFFFF);
					g.text(font, fit(font, r.label, modified ? labelW - 18 : labelW), labelX, y + (h - 8) / 2, modified ? 0xFFE8C55A : 0xFFFFFFFF, true);
					if (r.kind == LIVE) {
						String v = fit(font, r.value.get(), ctrlW);
						g.text(font, v, ctrlX + ctrlW / 2 - font.width(v) / 2, y + (h - 8) / 2, 0xFFD0D0D0, true);
					} else if (r.kind == STEPPER) {
						int by = y + (h - 20) / 2;
						g.fill(ctrlX + 21, by, ctrlX + ctrlW - 21, by + 20, 0xFF000000);
						g.fill(ctrlX + 22, by + 1, ctrlX + ctrlW - 22, by + 19, 0xFF3A3A3A);
						g.fill(ctrlX + 22, by + 18, ctrlX + ctrlW - 22, by + 19, 0xFF252525);
						String v = fit(font, r.value.get(), ctrlW - 48);
						g.text(font, v, ctrlX + ctrlW / 2 - font.width(v) / 2, by + 6, 0xFFFFFFFF, true);
					}
				}
			}
		}

		// scrollbar at the right edge
		if (maxScroll > 0) {
			int trackX = this.width - 5, trackH = listBottom - listTop;
			g.fill(trackX, listTop, trackX + 4, listBottom, 0x40000000);
			int thumbH = Math.max(16, trackH * Math.max(1, shown.size()) / Math.max(1, rows.size()));
			int thumbY = listTop + (trackH - thumbH) * scroll / maxScroll;
			g.fill(trackX, thumbY, trackX + 4, thumbY + thumbH, 0xFFC0C0C0);
			g.fill(trackX + 3, thumbY, trackX + 4, thumbY + thumbH, 0xFF808080);
		}

		// description of whatever the mouse is over, just above the bottom bar
		String desc = "";
		int descLines = 2;
		if (hovered != null) {
			desc = hovered.desc;
			// a long live number (the slow-tick breakdown) is cut off in its column: show all of it here instead
			String v = hovered.kind == LIVE && hovered.value != null ? hovered.value.get() : null;
			if (v != null && font.width(v) > pw / 3) {
				desc = v;
				descLines = 3;
			}
		} else if (mouseX < sideW && mouseY >= catTop - padTop && mouseY < Math.min(sideBottom, catTop - padTop + Cat.values().length * catStep)) {
			desc = Cat.values()[Math.min(Cat.values().length - 1, (mouseY - (catTop - padTop)) / catStep)].blurb;
		}
		if (!desc.isEmpty()) {
			List<String> lines = wrap(font, desc, pw - 2 * (labelX - px), descLines);
			int ty = listBottom + (lines.size() > 2 ? -3 : lines.size() > 1 ? 2 : 8);
			for (String s : lines) {
				g.text(font, "§7" + s, labelX, ty, 0xFFFFFFFF, true);
				ty += 10;
			}
		}

		// bottom bar: buttons at the ends, status in the middle
		int by0 = this.height - FOOTER_H;
		g.fill(0, by0, this.width, by0 + 1, LINE);
		fillAround(g, 0, by0 + 1, this.width, this.height, BAR_BG, rect(panicBtn), rect(doneBtn));
		String status = (cfg.detectionEnabled ? "§aDetecting" : "§cDetection off")
			+ "§7  ·  §f" + t.clusters.size() + "§7 areas  ·  §f" + Tools.countOn() + "/" + Tools.all().size() + "§7 tools  ·  §f" + Perf.fps + "§7 fps";
		int gap = doneBtn.getX() - (panicBtn.getX() + panicBtn.getWidth());
		if (font.width(status) < gap - 12) g.text(font, status, this.width / 2 - font.width(status) / 2, by0 + 13, 0xFFFFFFFF, true);
	}


	/** Word-wraps text to a pixel width, at most {@code maxLines} lines (the last one is shortened with...). */
	private static List<String> wrap(Font font, String text, int width, int maxLines) {
		List<String> out = new ArrayList<>();
		StringBuilder cur = new StringBuilder();
		for (String word : text.split(" ")) {
			String trial = cur.length() == 0 ? word : cur + " " + word;
			if (font.width(trial) <= width) {
				cur = new StringBuilder(trial);
			} else {
				if (cur.length() > 0) out.add(cur.toString());
				cur = new StringBuilder(word);
			}
		}
		if (cur.length() > 0) out.add(cur.toString());
		if (out.size() > maxLines) {
			List<String> cut = new ArrayList<>(out.subList(0, maxLines));
			cut.set(maxLines - 1, fit(font, cut.get(maxLines - 1) + " " + out.get(maxLines), width));
			return cut;
		}
		return out;
	}


	// ---- the pages ---------------------------------------------------------------------------------------------
	private static final double[] POINTS100 = {10, 20, 30, 40, 50, 60, 80, 100, 150, 200, 300, 500, 1000};
	private static final double[] TYPECAP = {5, 10, 15, 25, 40, 60, 100, 200};
	private static final double[] STRENGTH = {0.0, 0.1, 0.2, 0.35, 0.5, 0.75, 1.0};
	private static final int[] MARKERS = {1, 2, 4, 6, 8, 12, 16};
	private static final int[] TRAILPTS = {3, 4, 5, 6, 8, 12};
	private static final int[] RADIUS = {16, 32, 48, 64, 96, 128};
	private static final int[] PCT = {40, 50, 60, 70, 80, 90, 100};
	private static final int[] RESCAN = {2, 5, 10, 15, 30, 60, 120, 300};
	private static final double[] PRIME = {1.0, 1.25, 1.5, 2.0, 3.0};
	private static final double[] LENGTHS = {6, 8, 10, 12, 14, 16};
	private static final double[] BUILT = {6, 8, 12, 16, 24, 32, 48};
	private static final double[] BUILT_Y = {0, 40, 55, 60, 64, 80};
	private static final double[] LIGHT_Y = {0, 10, 20, 30, 40, 50, 64};
	private static final double[] END_MULT = {0.25, 0.4, 0.6, 0.8, 1.0};
	private static final double[] END_RADIUS = {64, 100, 160, 250, 400, 800};
	private static final double[] DEEP = {30, 60, 120, 240, 480, 900};
	private static final double[] BUILT_CAP = {2, 5, 10, 15, 25};
	private static final double[] LIT_CAP = {2, 5, 12, 20, 25};
	private static final double[] NEW_MULT = {0.0, 0.1, 0.25, 0.5, 0.75, 1.0};
	private static final double[] OLD_BONUS = {1.0, 1.1, 1.25, 1.5, 2.0};
	private static final int[] TRAIL_CHUNKS = {20, 30, 50, 80, 120};
	private static final double[] LINK_BONUS = {1.0, 1.1, 1.2, 1.5, 2.0};
	private static final int[] OBSIDIAN_Y = {-64, 0, 20, 40, 60};
	private static final int[] MAP_RADIUS = {8, 12, 16, 24, 32};
	private static final int[] MAP_CELL = {2, 3, 4, 5, 6};
	private static final int[] MERGE = {24, 32, 40, 48, 64, 96};
	private static final int[] EVENT_SECONDS = {60, 120, 300, 600, 1800};

	private static List<Row> pageRows(Cat c) {
		Config cfg = Config.INSTANCE;
		List<Row> o = new ArrayList<>();
		switch (c) {
			case OVERVIEW -> overview(o, cfg);
			case TOOLS -> tools(o);
			case DETECTION -> detection(o, cfg);
			case MINING -> mining(o, cfg);
			case SCORING -> scoring(o, cfg);
			case DISPLAY -> display(o, cfg);
			case LIBRARY -> library(o, cfg);
			case PERFORMANCE -> performance(o, cfg);
			case SYSTEM -> system(o, cfg);
		}
		return o;
	}

	private static void overview(List<Row> o, Config cfg) {
		Tracker t = Tracker.INSTANCE;
		o.add(header("Right now"));
		o.add(live("Areas found", "How many suspicious areas are currently detected near you.", () -> String.valueOf(t.clusters.size())));
		o.add(live("Strongest area", "The highest-confidence area at the moment.", () -> {
			Tracker.Cluster top = t.strongestCluster();
			if (top == null) return "none";
			return top.label + " " + top.confidence + "%";
		}));
		o.add(live("Chunks tracked", "Loaded chunks Trace Scout is keeping an eye on.", () -> String.valueOf(t.loadedChunkCount())));
		o.add(link("Summary", "Best leads, recent activity and what this session found, on one page.", () -> new ReportScreen(current)));
		o.add(link("Chunk map", "Full-screen map of every chunk judged in this world (old orange, new blue) with everything found. Key M by default.",
			() -> new WorldMapScreen(current)));
		o.add(header("Quick controls"));
		o.add(toggle("Detection", "Master switch. Off means no scanning at all.", () -> cfg.detectionEnabled, v -> cfg.detectionEnabled = v, DEFAULT_CONFIG.detectionEnabled));
		o.add(toggle("HUD", "Show or hide the on-screen text, compass and marker.", () -> cfg.hudVisible, v -> cfg.hudVisible = v, DEFAULT_CONFIG.hudVisible));
		Row arrow = button("Arrow points to", "What the direction arrow follows. Click to cycle through the options.",
			() -> cfg.arrowDefault.mode.label(), () -> cfg.arrowDefault.mode = cfg.arrowDefault.mode.next());
		arrow.modified = () -> cfg.arrowDefault.mode != DEFAULT_CONFIG.arrowDefault.mode;
		arrow.reset = () -> cfg.arrowDefault.mode = DEFAULT_CONFIG.arrowDefault.mode;
		o.add(arrow);
		o.add(button("Investigation mode", "Locks the arrow onto the current target so it stays put while you look around. Press again to stop.",
			() -> onOff(cfg.investigationMode), () -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.player != null) Tracker.INSTANCE.toggleInvestigation(mc.player);
			}));
		o.add(toggle("Portal line", "A HUD line pointing to the nearest portal you have not visited.", () -> cfg.showPortalLine, v -> cfg.showPortalLine = v, DEFAULT_CONFIG.showPortalLine));
		Row rescanRow = action("Rescan everything", "Throw away cached results and scan all loaded chunks again.", "Rescan", () -> Tracker.INSTANCE.rescanAll());
		rescanRow.persist = false;
		o.add(rescanRow);
		o.add(header("Teach it"));
		o.add(action("Mark: real base", "The area in front of you is a real base: it is starred in your remembered areas, and its kinds of signal count a little more on this server.", "Real",
			() -> markFromMenu(true)));
		o.add(action("Mark: false alarm", "The area in front of you is nothing: it is muted, and its kinds of signal count a little less on this server.", "False",
			() -> markFromMenu(false)));
		o.add(header("Baritone"));
		o.add(button("Follow old-chunk trails", BaritoneBridge.available()
				? "Walk along an old-chunk trail and stop at the first strong area. Botting: fine on anarchy servers, bannable on most others. Off again every session."
				: "Needs Baritone, which is not installed.",
			() -> onOff(cfg.followTrail) + (BaritoneBridge.available() ? "" : " §7(n/a)"), () -> {
				Tools.Tool f = Tools.byId("follow");
				f.set(!f.on());
			}));
		Row walkRow = action("Walk to the arrow target", "Send Baritone to whatever the arrow points at.", "Go", () -> Message.force(TraceScoutClient.walkToTarget(Minecraft.getInstance())));
		walkRow.persist = false;
		o.add(walkRow);
		Row stopRow = action("Stop Baritone", "Stop following and cancel Baritone's current path.", "Stop", () -> {
			TrailFollower.stop(null);
			TraceScoutClient.stopWalk();
			BaritoneBridge.cancel();
		});
		stopRow.persist = false;
		o.add(stopRow);
	}

	private static void tools(List<Row> o) {
		o.add(header("All at once"));
		o.add(live("Tools on", "How many of the switches below are on.", () -> Tools.countOn() + " / " + Tools.all().size()));
		Row lowCostRow = button("Low-cost mode", "Switches off the tools that cost the most to run (most of the deep scan, mob groups, the trail). Turning it off puts those back.",
			() -> onOff(Tools.isLowCost()), Tools::toggleLowCost);
		lowCostRow.persist = false;
		o.add(lowCostRow);
		Row allOn = action("All detection on", "Every scanning, mining, mob and player tool on.", "All on", () -> Tools.setAll(true));
		allOn.persist = false;
		o.add(allOn);
		Row allOff = action("All detection off", "Every scanning, mining, mob and player tool off. The HUD and your lists stay.", "All off", () -> Tools.setAll(false));
		allOff.persist = false;
		o.add(allOff);
		Row defaultsRow = action("Default tools", "Put every switch on this page back to its default.", "Defaults", Tools::defaults);
		defaultsRow.persist = false;
		o.add(defaultsRow);
		for (String g : Tools.groups()) {
			o.add(header(g));
			for (Tools.Tool t : Tools.all()) {
				if (!t.group().equals(g)) continue;
				Row toolRow = toggle(t.name(), t.desc() + (t.lowCost() ? "" : " (Costs more to run.)"), t::on, t::set, t.getter().test(DEFAULT_CONFIG));
				toolRow.persist = false;
				o.add(toolRow);
			}
		}
	}

	private static void markFromMenu(boolean real) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) Message.force(Tracker.INSTANCE.markArea(mc.player, real));
	}

	private static void detection(List<Row> o, Config cfg) {
		o.add(header("Range and timing"));
		o.add(slider("Scan radius", "How many chunks around you are scanned. Bigger finds more but costs more.", () -> cfg.radiusChunks, v -> cfg.radiusChunks = (int) v, 1, 64, 1, v -> (long) v + " ch", DEFAULT_CONFIG.radiusChunks));
		o.add(slider("Confidence needed", "Areas below this percentage are hidden.", () -> cfg.confidenceThreshold, v -> cfg.confidenceThreshold = (int) v, 0, 100, 1, v -> (long) v + "%", DEFAULT_CONFIG.confidenceThreshold));
		o.add(presetI("Rescan every", "How often the quick scan repeats for chunks that are already known. Only used while the block-update hook is not working.", () -> cfg.rescanSeconds, v -> cfg.rescanSeconds = v, RESCAN, " s", DEFAULT_CONFIG.rescanSeconds));
		o.add(header("Player activity"));
		o.add(toggle("New placements", "Report blocks that appear while you are nearby.", () -> cfg.trackPlacements, v -> cfg.trackPlacements = v, DEFAULT_CONFIG.trackPlacements));
		o.add(toggle("Removals", "Also report blocks that disappear.", () -> cfg.trackRemovals, v -> cfg.trackRemovals = v, DEFAULT_CONFIG.trackRemovals));
		o.add(toggle("Storage and workstations in use", "Another player opening a chest, barrel, ender chest or shulker box, or using an anvil, grindstone, smithing table, lectern or jukebox near you. Read from what your game already receives to show it; your own use is ignored.",
			() -> cfg.detectInUse, v -> cfg.detectInUse = v, DEFAULT_CONFIG.detectInUse));
		o.add(toggle("Who is mining", "Name the player breaking a block from the crack your game shows, so removals are credited exactly. Only players already in view are named.",
			() -> cfg.detectBreaking, v -> cfg.detectBreaking = v, DEFAULT_CONFIG.detectBreaking));
		o.add(toggle("Player sightings", "Remember where other players were seen.", () -> cfg.trackSightings, v -> cfg.trackSightings = v, DEFAULT_CONFIG.trackSightings));
		o.add(slider("Sighting min distance", "Hide players on the HUD when they are closer than this (0 = show everyone).",
			() -> cfg.sightingMinDistance, v -> cfg.sightingMinDistance = (int) v, 0, 256, 1, v -> (long) v + " blocks", DEFAULT_CONFIG.sightingMinDistance));
		o.add(toggle("3D sighting distance", "Measure the min distance in 3D (height included), so a player hidden directly above or below you is not treated as right next to you. Only matters when the min distance is above 0.",
			() -> cfg.sighting3dDistance, v -> cfg.sighting3dDistance = v, DEFAULT_CONFIG.sighting3dDistance));
		o.add(presetI("Report radius", "How far away new placements are still reported.", () -> cfg.placementReportRadius, v -> cfg.placementReportRadius = v, RADIUS, "", DEFAULT_CONFIG.placementReportRadius));
		o.add(header("Signs"));
		o.add(toggle("Signs", "Count signs as a signal.", () -> cfg.detectSigns, v -> cfg.detectSigns = v, DEFAULT_CONFIG.detectSigns));
		o.add(toggle("Keyword signs", "Signs containing your keywords count for extra.", () -> cfg.signKeywordsEnabled, v -> cfg.signKeywordsEnabled = v, DEFAULT_CONFIG.signKeywordsEnabled));
		o.add(toggle("Names on signs", "Signs that contain an online player's name count for extra.", () -> cfg.signPlayerNames, v -> cfg.signPlayerNames = v, DEFAULT_CONFIG.signPlayerNames));
		o.add(link("Edit keywords", "The words that make a sign interesting.", () -> new KeywordsScreen(current)));
		o.add(header("Mobs and objects"));
		o.add(toggle("Heads, banners, maps", "Decorations that players place in bases.", () -> cfg.detectDecor, v -> cfg.detectDecor = v, DEFAULT_CONFIG.detectDecor));
		o.add(toggle("Villagers and golems", "Trading halls and iron farms.", () -> cfg.detectVillagers, v -> cfg.detectVillagers = v, DEFAULT_CONFIG.detectVillagers));
		o.add(toggle("Livestock pens", "Groups of penned farm animals.", () -> cfg.detectPens, v -> cfg.detectPens = v, DEFAULT_CONFIG.detectPens));
		o.add(toggle("Pets and leashed mobs", "Tamed or leashed animals.", () -> cfg.detectPets, v -> cfg.detectPets = v, DEFAULT_CONFIG.detectPets));
		o.add(toggle("Named mobs and stands", "Mobs with name tags and armor stands.", () -> cfg.detectNamed, v -> cfg.detectNamed = v, DEFAULT_CONFIG.detectNamed));
		o.add(toggle("Boats and minecarts", "Parked vehicles.", () -> cfg.detectVehicles, v -> cfg.detectVehicles = v, DEFAULT_CONFIG.detectVehicles));
		o.add(header("Terrain"));
		o.add(toggle("Lit areas", "Torches and lights in places that are normally dark.", () -> cfg.detectLit, v -> cfg.detectLit = v, DEFAULT_CONFIG.detectLit));
		o.add(toggle("Built blocks", "Clusters of building blocks that do not occur naturally.", () -> cfg.detectBuilt, v -> cfg.detectBuilt = v, DEFAULT_CONFIG.detectBuilt));
		o.add(toggle("Nether roof", "Anything built above the Nether ceiling.", () -> cfg.detectNetherRoof, v -> cfg.detectNetherRoof = v, DEFAULT_CONFIG.detectNetherRoof));
		o.add(toggle("Portals", "Lit nether portals, and the portal finder.", () -> cfg.detectPortals, v -> cfg.detectPortals = v, DEFAULT_CONFIG.detectPortals));
		o.add(toggle("Ice highways", "Long straight runs of blue or packed ice.", () -> cfg.detectIce, v -> cfg.detectIce = v, DEFAULT_CONFIG.detectIce));
		Row forgetPortals = action("Forget visited portals", "Mark every portal as undiscovered again.", "Forget", () -> Tracker.INSTANCE.resetPortalMemory());
		forgetPortals.persist = false;
		o.add(forgetPortals);
		o.add(header("Chunk tracing"));
		o.add(toggle("New-chunk detection", "Tells chunks generated just now from ones loaded before, from liquid starting to flow. Finds old-chunk trails.",
			() -> cfg.detectNewChunks, v -> cfg.detectNewChunks = v, DEFAULT_CONFIG.detectNewChunks));
		o.add(toggle("Palette method", "Also judge chunks by the order of their block lists, so chunks without liquid get an answer. Turns itself off if it keeps disagreeing with the liquid method.",
			() -> cfg.newChunkPalette, v -> cfg.newChunkPalette = v, DEFAULT_CONFIG.newChunkPalette));
		o.add(live("Palette check", "How often the palette agreed with the liquid method on chunks where both gave an answer.", () -> {
			int[] pc = Tracker.INSTANCE.ages.paletteChecks();
			String state = !cfg.newChunkPalette ? "§7off" : !PaletteReader.available() ? "§cnot readable here"
				: !Tracker.INSTANCE.ages.paletteTrusted() ? "§cswitched off (disagreed)" : "§aon";
			return state + " §7(" + pc[0] + " agree / " + pc[1] + " disagree)";
		}));
		o.add(toggle("Guess from block updates", "Also mark a chunk probably new after a burst of block updates. Weaker; keep moving for good results.",
			() -> cfg.newChunkBlockGuess, v -> cfg.newChunkBlockGuess = v, DEFAULT_CONFIG.newChunkBlockGuess));
		o.add(presetD("Areas in new chunks", "Score kept for an area inside a chunk generated just now (nothing player-made can be there).",
			() -> cfg.newChunkMult, v -> cfg.newChunkMult = v, NEW_MULT, v -> Math.round(v * 100) + "%", DEFAULT_CONFIG.newChunkMult));
		o.add(presetD("Old chunk in new land", "Score multiplier for an area in an old chunk surrounded by new ones.",
			() -> cfg.oldChunkBonus, v -> cfg.oldChunkBonus = v, OLD_BONUS, v -> "x" + num(v), DEFAULT_CONFIG.oldChunkBonus));
		o.add(toggle("Remember chunk ages", "Save new and old chunks per server and dimension, so trails build up across sessions. A chunk keeps its first verdict.",
			() -> cfg.rememberChunkAges, v -> cfg.rememberChunkAges = v, DEFAULT_CONFIG.rememberChunkAges));
		Row forgetAges = action("Forget saved chunk ages", "Delete what is saved for this server and dimension and start over.", "Forget", () -> Tracker.INSTANCE.forgetAges());
		forgetAges.persist = false;
		o.add(forgetAges);
		o.add(presetI("Trail size", "Old chunks a trail needs, counting only where the land is densely old (a traveller loads a solid band as wide as their view distance; single chunks misjudged as old are ignored). Higher: only big, clear trails.", () -> cfg.trailMinChunks, v -> cfg.trailMinChunks = v, TRAIL_CHUNKS, "", DEFAULT_CONFIG.trailMinChunks));
		o.add(live("Around you", "Old / new chunks seen within twice your scan radius.", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null) return "-";
			int[] c = Tracker.INSTANCE.ages.counts(mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4, Math.max(8, Math.min(48, cfg.radiusChunks * 2)));
			return c[0] + " old / " + c[1] + " new";
		}));
		o.add(header("Natural structures"));
		o.add(toggle("Natural structure filter", "Finds whole natural structures (mineshafts, trial chambers, villages...) and turns down everything in them except what players make: beds, furnaces, ender chests, beacons and the like.",
			() -> cfg.suppressStructures, v -> cfg.suppressStructures = v, DEFAULT_CONFIG.suppressStructures));
		Row natural = button("Natural areas", "Label: show them greyed out on the HUD with \"(might be a mineshaft)\", never remembered or pointed at. Hide: leave them out.",
			() -> cfg.labelNatural ? "Label" : "Hide", () -> cfg.labelNatural = !cfg.labelNatural);
		natural.modified = () -> cfg.labelNatural != DEFAULT_CONFIG.labelNatural;
		natural.reset = () -> cfg.labelNatural = DEFAULT_CONFIG.labelNatural;
		o.add(natural);
		o.add(toggle("Merge nearby areas", "Areas close together (within the merge distance) are joined into one, inside a structure and outside, so the HUD is not cluttered.",
			() -> cfg.mergeAreas, v -> cfg.mergeAreas = v, DEFAULT_CONFIG.mergeAreas));
		o.add(presetI("Merge distance", "Areas whose centres are this close are joined.", () -> cfg.areaMergeRadius, v -> cfg.areaMergeRadius = v, MERGE, " blocks", DEFAULT_CONFIG.areaMergeRadius));
		o.add(live("Structures found", "Natural structures recognised among the loaded chunks.", () -> String.valueOf(Tracker.INSTANCE.zones.provenCount())));
		o.add(live("Kept out of structures", "Chunks next to a structure that are made of the same everyday blocks (planks, fences, rails) but where players have built, so they are judged as player-made, not as part of the structure.",
			() -> String.valueOf(Tracker.INSTANCE.zones.stoppedBuckets())));
		o.add(toggle("Structure shapes", "Recognise natural structure pieces (village houses, camp tents, trial chamber rooms, bastions, ruins...) "
				+ "by their exact shape, from Minecraft " + McCompat.MC_TAG + "'s own templates. Inside a piece, its own beds and chests are ignored, anything added "
				+ "counts in full, and its beds or chests that are gone count as a visit. Structures it cannot recognise are judged by their blocks as before.",
			() -> cfg.templateMatching, v -> cfg.templateMatching = v, DEFAULT_CONFIG.templateMatching));
		o.add(live("Pieces recognised", "Structure pieces matched by shape around you, and the time spent on it.",
			() -> Tracker.INSTANCE.templates.count() + " (" + String.format(java.util.Locale.ROOT, "%.1f", Perf.templateMsPerSecond) + " ms/s)"));
		o.add(link("World seed", "Type or paste the seed of the server you are on (as /seed shows it), or use your single-player world's. "
				+ "Same as /tracescout seed. Only a seed you already have: the mod never works one out.", () -> new SeedScreen(current)));
		o.add(toggle("Seed mode", "With a world seed you already have (World seed above, or /tracescout seed <seed>, or your own single-player world's), "
				+ "natural structures around the loaded chunks are placed exactly instead of guessed from their blocks. The mod never works a seed out. "
				+ "If the seed does not match the world, this switches itself off.",
			() -> cfg.seedMode, v -> cfg.seedMode = v, DEFAULT_CONFIG.seedMode));
		o.add(toggle("Seed from single player", "In your own single-player world, use its seed without typing it.",
			() -> cfg.seedFromSingleplayer, v -> cfg.seedFromSingleplayer = v, DEFAULT_CONFIG.seedFromSingleplayer));
		o.add(live("Seed", "Whether a seed is known for this server or world, and whether the structures seen so far match it.",
			() -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.level != null) SeedMode.INSTANCE.refresh(mc);
				return SeedMode.INSTANCE.status();
			}));
		o.add(presetD("Natural signals kept", "How much of a structure's own signals still count inside it. 0% hides them completely.",
			() -> cfg.suppressionStrength, v -> cfg.suppressionStrength = v, STRENGTH, v -> Math.round(v * 100) + "%", DEFAULT_CONFIG.suppressionStrength));
		o.add(presetI("Evidence needed", "Evidence needed to call an area part of a structure. A vault or spawner alone is enough; cobwebs and sculk add 1 each.",
			() -> cfg.suppressionMinMarkers, v -> cfg.suppressionMinMarkers = v, MARKERS, "", DEFAULT_CONFIG.suppressionMinMarkers));
		o.add(live("Natural areas now", "Areas recognised as part of a natural structure (greyed out with Label, left out with Hide).",
			() -> String.valueOf(Tracker.INSTANCE.hiddenStructures)));
		o.add(toggle("Dimension scoring", "Weigh signals differently in the Nether and End.", () -> cfg.dimensionScoring, v -> cfg.dimensionScoring = v, DEFAULT_CONFIG.dimensionScoring));
	}

	private static void mining(List<Row> o, Config cfg) {
		o.add(header("Overworld"));
		o.add(intStep("Strip mine from Y", "Lowest height that counts as strip mining.", () -> cfg.stripOwMin, v -> cfg.stripOwMin = Math.min(v, cfg.stripOwMax), 8, -64, 320, "", DEFAULT_CONFIG.stripOwMin));
		o.add(intStep("Strip mine to Y", "Highest height that counts as strip mining.", () -> cfg.stripOwMax, v -> cfg.stripOwMax = Math.max(v, cfg.stripOwMin), 8, -64, 320, "", DEFAULT_CONFIG.stripOwMax));
		o.add(intStep("Diamond band from Y", "Bottom of the extra-points band for diamond mining.", () -> cfg.stripOwPrimeMin, v -> cfg.stripOwPrimeMin = Math.min(v, cfg.stripOwPrimeMax), 8, -64, 320, "", DEFAULT_CONFIG.stripOwPrimeMin));
		o.add(intStep("Diamond band to Y", "Top of the diamond band.", () -> cfg.stripOwPrimeMax, v -> cfg.stripOwPrimeMax = Math.max(v, cfg.stripOwPrimeMin), 8, -64, 320, "", DEFAULT_CONFIG.stripOwPrimeMax));
		o.add(header("Nether"));
		o.add(intStep("Strip mine from Y", "Lowest Nether height that counts.", () -> cfg.stripNeMin, v -> cfg.stripNeMin = Math.min(v, cfg.stripNeMax), 4, 0, 255, "", DEFAULT_CONFIG.stripNeMin));
		o.add(intStep("Strip mine to Y", "Highest Nether height that counts.", () -> cfg.stripNeMax, v -> cfg.stripNeMax = Math.max(v, cfg.stripNeMin), 4, 0, 255, "", DEFAULT_CONFIG.stripNeMax));
		o.add(intStep("Debris band from Y", "Bottom of the ancient debris band.", () -> cfg.stripNePrimeMin, v -> cfg.stripNePrimeMin = Math.min(v, cfg.stripNePrimeMax), 2, 0, 255, "", DEFAULT_CONFIG.stripNePrimeMin));
		o.add(intStep("Debris band to Y", "Top of the ancient debris band.", () -> cfg.stripNePrimeMax, v -> cfg.stripNePrimeMax = Math.max(v, cfg.stripNePrimeMin), 2, 0, 255, "", DEFAULT_CONFIG.stripNePrimeMax));
		o.add(header("End"));
		o.add(intStep("Strip mine from Y", "Lowest End height that counts.", () -> cfg.stripEnMin, v -> cfg.stripEnMin = Math.min(v, cfg.stripEnMax), 8, 0, 255, "", DEFAULT_CONFIG.stripEnMin));
		o.add(intStep("Strip mine to Y", "Highest End height that counts.", () -> cfg.stripEnMax, v -> cfg.stripEnMax = Math.max(v, cfg.stripEnMin), 8, 0, 255, "", DEFAULT_CONFIG.stripEnMax));
		o.add(header("Bonus and shapes"));
		o.add(presetD("Band bonus", "Score multiplier inside the diamond or debris band.", () -> cfg.stripPrimeMult, v -> cfg.stripPrimeMult = v, PRIME, v -> "x" + num(v), DEFAULT_CONFIG.stripPrimeMult));
		o.add(presetD("Minimum tunnel length", "Shorter tunnels are ignored.", () -> cfg.stripMineMinLength, v -> cfg.stripMineMinLength = (int) v, LENGTHS, v -> String.valueOf((long) v), DEFAULT_CONFIG.stripMineMinLength));
		o.add(toggle("Strip mines", "1x2 tunnels dug for ores.", () -> cfg.detectStrips, v -> cfg.detectStrips = v, DEFAULT_CONFIG.detectStrips));
		o.add(toggle("Stair mines", "Diagonal staircases dug downward, 2 or 3 blocks tall.", () -> cfg.detectStairs, v -> cfg.detectStairs = v, DEFAULT_CONFIG.detectStairs));
		o.add(intStep("Stair steps", "How many steps in a row make a staircase.", () -> cfg.stairMinSteps, v -> cfg.stairMinSteps = v, 2, 4, 16, "", DEFAULT_CONFIG.stairMinSteps));
		o.add(toggle("Shafts", "Vertical 1x1 and 2x2 shafts.", () -> cfg.detectShafts, v -> cfg.detectShafts = v, DEFAULT_CONFIG.detectShafts));
		o.add(intStep("Shaft height", "Minimum depth of a shaft.", () -> cfg.shaftMinHeight, v -> cfg.shaftMinHeight = v, 2, 5, 60, "", DEFAULT_CONFIG.shaftMinHeight));
		o.add(toggle("Wide tunnels", "Straight 3x3 tunnels with flat walls, floor and ceiling.", () -> cfg.detectWide, v -> cfg.detectWide = v, DEFAULT_CONFIG.detectWide));
		o.add(intStep("Wide length", "Minimum length of a wide tunnel.", () -> cfg.wideMinLength, v -> cfg.wideMinLength = v, 2, 6, 16, "", DEFAULT_CONFIG.wideMinLength));
		o.add(toggle("Live activity", "Another player's bobbers, pearls, fireworks, primed TNT and arrows nearby, right now.", () -> cfg.detectLive, v -> cfg.detectLive = v, DEFAULT_CONFIG.detectLive));
		o.add(action("Reset mining settings", "Put every setting on this page back to its default.", "Reset", () -> {
			Config d = new Config();
			cfg.stripOwMin = d.stripOwMin;
			cfg.stripOwMax = d.stripOwMax;
			cfg.stripOwPrimeMin = d.stripOwPrimeMin;
			cfg.stripOwPrimeMax = d.stripOwPrimeMax;
			cfg.stripNeMin = d.stripNeMin;
			cfg.stripNeMax = d.stripNeMax;
			cfg.stripNePrimeMin = d.stripNePrimeMin;
			cfg.stripNePrimeMax = d.stripNePrimeMax;
			cfg.stripEnMin = d.stripEnMin;
			cfg.stripEnMax = d.stripEnMax;
			cfg.stripPrimeMult = d.stripPrimeMult;
			cfg.stripMineMinLength = d.stripMineMinLength;
			cfg.detectStrips = d.detectStrips;
			cfg.stairMinSteps = d.stairMinSteps;
			cfg.shaftMinHeight = d.shaftMinHeight;
			cfg.wideMinLength = d.wideMinLength;
			cfg.detectStairs = d.detectStairs;
			cfg.detectShafts = d.detectShafts;
			cfg.detectWide = d.detectWide;
			cfg.detectLive = d.detectLive;
		}));
	}

	private static void scoring(List<Row> o, Config cfg) {
		o.add(header("Points"));
		o.add(link("Edit points per signal", "How many points each block or detection adds to an area.", () -> new WeightsScreen(current)));
		o.add(presetD("100% at", "An area with this many points shows as 100%.", () -> cfg.pointsFor100, v -> cfg.pointsFor100 = v, POINTS100, TraceScoutMenu::num, DEFAULT_CONFIG.pointsFor100));
		o.add(presetD("Max per signal type", "No single signal type can add more than this many points.", () -> cfg.typeCap, v -> cfg.typeCap = v, TYPECAP, TraceScoutMenu::num, DEFAULT_CONFIG.typeCap));
		o.add(presetD("Built blocks max", "Building blocks alone can never add more than this.", () -> cfg.builtCap, v -> cfg.builtCap = v, BUILT_CAP, TraceScoutMenu::num, DEFAULT_CONFIG.builtCap));
		o.add(presetD("Lit areas max", "Lights alone can never add more than this.", () -> cfg.litCap, v -> cfg.litCap = v, LIT_CAP, TraceScoutMenu::num, DEFAULT_CONFIG.litCap));
		o.add(header("Learning"));
		o.add(toggle("Learn from your marks", "Real base / false alarm marks adjust the points of each signal type on this server.",
			() -> cfg.learnFromMarks, v -> cfg.learnFromMarks = v, DEFAULT_CONFIG.learnFromMarks));
		o.add(live("Learned", "Marks on this server, and how many kinds of signal they changed. /tracescout learn list shows them.",
			() -> Tracker.INSTANCE.learning.marks() + " marks, " + Tracker.INSTANCE.learning.changedTypes() + " types adjusted"));
		Row forgetLearned = action("Forget what it learned", "Put every learned adjustment on this server back to normal.", "Reset", () -> Tracker.INSTANCE.resetLearning());
		forgetLearned.persist = false;
		o.add(forgetLearned);
		o.add(header("Links and labels"));
		o.add(toggle("Nether links", "Remembered Nether areas point to Overworld spots (x8) and back (/8); areas near them score higher.",
			() -> cfg.netherLinks, v -> cfg.netherLinks = v, DEFAULT_CONFIG.netherLinks));
		o.add(presetD("Link bonus", "Score multiplier for an area near a linked spot.", () -> cfg.linkBonus, v -> cfg.linkBonus = v, LINK_BONUS, v -> "x" + num(v), DEFAULT_CONFIG.linkBonus));
		o.add(toggle("Stash label", "Label areas that are almost all storage \"Possible stash\".", () -> cfg.stashLabel, v -> cfg.stashLabel = v, DEFAULT_CONFIG.stashLabel));
		o.add(presetI("Obsidian from Y", "Overworld obsidian below this is usually natural (lava meeting water), so it does not count.",
			() -> cfg.obsidianMinY, v -> cfg.obsidianMinY = v, OBSIDIAN_Y, "", DEFAULT_CONFIG.obsidianMinY));
		o.add(header("Thresholds"));
		o.add(intStep("Pen animals", "Animals needed before a group counts as a pen.", () -> cfg.penMinAnimals, v -> cfg.penMinAnimals = v, 1, 4, 16, "", DEFAULT_CONFIG.penMinAnimals));
		o.add(intStep("Hall villagers", "Villagers needed before a group counts as a hall.", () -> cfg.hallMinVillagers, v -> cfg.hallMinVillagers = v, 1, 2, 10, "", DEFAULT_CONFIG.hallMinVillagers));
		o.add(intStep("Lit light level", "Light at or above this in a dark place counts as lit.", () -> cfg.litCaveLight, v -> cfg.litCaveLight = v, 1, 6, 15, "", DEFAULT_CONFIG.litCaveLight));
		o.add(presetD("Blocks per cell", "Building blocks needed in one cell to count as built.", () -> cfg.builtMinPerCell, v -> cfg.builtMinPerCell = (int) v, BUILT, v -> String.valueOf((long) v), DEFAULT_CONFIG.builtMinPerCell));
		o.add(presetD("Built from Y", "Building blocks below this height are ignored.", () -> cfg.builtMinY, v -> cfg.builtMinY = (int) v, BUILT_Y, v -> String.valueOf((long) v), DEFAULT_CONFIG.builtMinY));
		o.add(presetD("Torches up to Y", "Lights only count underground below this height.", () -> cfg.undergroundLightMaxY, v -> cfg.undergroundLightMaxY = (int) v, LIGHT_Y, v -> String.valueOf((long) v), DEFAULT_CONFIG.undergroundLightMaxY));
		o.add(header("The End"));
		o.add(presetD("Main island score", "Multiplier for activity on the main End island, where everyone builds.", () -> cfg.dimEndMainMult, v -> cfg.dimEndMainMult = v, END_MULT, v -> "x" + num(v), DEFAULT_CONFIG.dimEndMainMult));
		o.add(presetD("Main island radius", "How far from the center counts as the main island.", () -> cfg.dimEndMainRadius, v -> cfg.dimEndMainRadius = (int) v, END_RADIUS, v -> String.valueOf((long) v), DEFAULT_CONFIG.dimEndMainRadius));
		o.add(header("Trail"));
		o.add(toggle("Trail", "A line of fresh drops and XP leading somewhere (someone travelling or fleeing).", () -> cfg.trailEnabled, v -> cfg.trailEnabled = v, DEFAULT_CONFIG.trailEnabled));
		o.add(presetI("Trail points", "Well-spaced drop or XP points needed in a line to call it a trail.", () -> cfg.trailMinPoints, v -> cfg.trailMinPoints = v, TRAILPTS, "", DEFAULT_CONFIG.trailMinPoints));
	}

	private static void display(List<Row> o, Config cfg) {
		o.add(header("HUD"));
		o.add(toggle("HUD", "Master switch for everything below.", () -> cfg.hudVisible, v -> cfg.hudVisible = v, DEFAULT_CONFIG.hudVisible));
		o.add(link("Move and resize the HUD", "Opens the HUD editor: drag the boxes where you want them and resize them.", () -> new HudEditorScreen(current)));
		o.add(toggle("Info box", "The main text box with areas, arrow target and recent activity.", () -> cfg.hudInfo.enabled, v -> cfg.hudInfo.enabled = v, DEFAULT_CONFIG.hudInfo.enabled));
		o.add(toggle("Compass bar", "A thin bar that shows where the target is.", () -> cfg.hudCompass.enabled, v -> cfg.hudCompass.enabled = v, DEFAULT_CONFIG.hudCompass.enabled));
		o.add(toggle("Performance box", "A small box with FPS, scan time and what the mod is doing. Off by default.", () -> cfg.hudPerf.enabled, v -> cfg.hudPerf.enabled = v, DEFAULT_CONFIG.hudPerf.enabled));
		o.add(toggle("Chunk map", "A small map of new (blue) and old (orange) chunks, areas (yellow) and the target (cyan). Move it in the HUD editor.",
			() -> cfg.hudMap.enabled, v -> cfg.hudMap.enabled = v, DEFAULT_CONFIG.hudMap.enabled));
		o.add(presetI("Map size", "Chunks shown in each direction.", () -> cfg.mapRadius, v -> cfg.mapRadius = v, MAP_RADIUS, " ch", DEFAULT_CONFIG.mapRadius));
		o.add(presetI("Map cell", "Pixels per chunk.", () -> cfg.mapCell, v -> cfg.mapCell = v, MAP_CELL, " px", DEFAULT_CONFIG.mapCell));
		o.add(toggle("Map: gaps between chunks", "A thin dark line between chunks, so single chunks are easy to count. Needs cells of 3 px or more.",
			() -> cfg.mapGaps, v -> cfg.mapGaps = v, DEFAULT_CONFIG.mapGaps));
		o.add(toggle("Map: round", "A round map instead of a square one.", () -> cfg.mapRound, v -> cfg.mapRound = v, DEFAULT_CONFIG.mapRound));
		o.add(toggle("Map: pattern where unknown", "A faint checker on chunks whose age is not known yet, so 'not judged' looks different from 'nothing there'.",
			() -> cfg.mapUnknownPattern, v -> cfg.mapUnknownPattern = v, DEFAULT_CONFIG.mapUnknownPattern));
		o.add(toggle("Map: trail line", "Draw the old-chunk trail as a magenta line (a box around an old patch), with its end outlined.",
			() -> cfg.mapTrailLine, v -> cfg.mapTrailLine = v, DEFAULT_CONFIG.mapTrailLine));
		o.add(link("Full-screen chunk map", "Every chunk judged in this world, with areas, remembered spots, map banners, events and players. Key M by default.",
			() -> new WorldMapScreen(current)));
		o.add(toggle("Compact", "Shorter text: one area line instead of several.", () -> cfg.hudCompact, v -> cfg.hudCompact = v, DEFAULT_CONFIG.hudCompact));
		o.add(toggle("Confidence badge", "A small colored bar (green to red) at the start of each area line, showing how sure the mod is.",
			() -> cfg.hudConfidenceBadge, v -> cfg.hudConfidenceBadge = v, DEFAULT_CONFIG.hudConfidenceBadge));
		o.add(toggle("Screen marker", "A marker on the screen over the target when you look toward it.", () -> cfg.screenMarker, v -> cfg.screenMarker = v, DEFAULT_CONFIG.screenMarker));
		o.add(intStep("Info lines", "Most lines of text the info box may use.", () -> cfg.maxHudLines, v -> cfg.maxHudLines = v, 1, 2, 12, "", DEFAULT_CONFIG.maxHudLines));
		o.add(intStep("Placement lines", "Most recent-placement lines shown.", () -> cfg.maxPlacementLines, v -> cfg.maxPlacementLines = v, 1, 1, 8, "", DEFAULT_CONFIG.maxPlacementLines));
		o.add(header("Extra info"));
		o.add(toggle("Join and leave lines", "Show when players enter or leave nearby.", () -> cfg.showJoinLeave, v -> cfg.showJoinLeave = v, DEFAULT_CONFIG.showJoinLeave));
		o.add(toggle("Gear on sightings", "Show what a sighted player is holding and wearing.", () -> cfg.showGear, v -> cfg.showGear = v, DEFAULT_CONFIG.showGear));
		o.add(toggle("Other-dimension coords", "Also show the matching coordinates in the other dimension.", () -> cfg.showCrossDim, v -> cfg.showCrossDim = v, DEFAULT_CONFIG.showCrossDim));
		o.add(slider("Presence radius", "How far around you counts as your area for presence notices.", () -> cfg.presenceRadius, v -> cfg.presenceRadius = (int) v, 8, 128, 1, v -> (long) v + " blocks", DEFAULT_CONFIG.presenceRadius));
		o.add(header("Alerts"));
		o.add(toggle("Quiet messages", "Hide action-bar text and pings.", () -> cfg.quietMessages, v -> cfg.quietMessages = v, DEFAULT_CONFIG.quietMessages));
		o.add(toggle("New-area ping", "A message when a new area is found.", () -> cfg.pingEnabled, v -> cfg.pingEnabled = v, DEFAULT_CONFIG.pingEnabled));
		o.add(toggle("Ping sound", "Play a sound with the ping.", () -> cfg.pingSound, v -> cfg.pingSound = v, DEFAULT_CONFIG.pingSound));
		o.add(toggle("World events", "Wither spawns, End portals opening and dragon kills the server announces to everyone, with where they happened.",
			() -> cfg.worldEvents, v -> cfg.worldEvents = v, DEFAULT_CONFIG.worldEvents));
		o.add(toggle("Map banners", "Banners players marked on maps in item frames near you (or in your hand) become remembered areas, worked out from the map's own frame marker. Maps without one are skipped, not guessed.",
			() -> cfg.detectMapBanners, v -> cfg.detectMapBanners = v, DEFAULT_CONFIG.detectMapBanners));
		o.add(live("Map banners found", "Banner markers read off maps this session, and maps that had banners but nothing to anchor them.",
			() -> !MapReader.working() ? "§cnot readable on this version" : Tracker.INSTANCE.mapBanners().size() + "  §7(" + Tracker.INSTANCE.mapsUnanchored + " maps skipped)"));
		o.add(presetI("Event shown for", "How long a world event stays on the HUD.", () -> cfg.worldEventSeconds, v -> cfg.worldEventSeconds = v, EVENT_SECONDS, " s", DEFAULT_CONFIG.worldEventSeconds));
		o.add(presetI("Ping at", "Minimum confidence before a ping happens.", () -> cfg.pingConfidence, v -> cfg.pingConfidence = v, PCT, "%", DEFAULT_CONFIG.pingConfidence));
		Row xaero = button("Xaero's map", XaeroBridge.available() ? "Send detected areas to Xaero's map as waypoints." : "Xaero's map is not installed.",
			() -> onOff(cfg.xaeroEnabled) + (XaeroBridge.available() ? "" : " §7(n/a)"), () -> {
				cfg.xaeroEnabled = !cfg.xaeroEnabled;
				XaeroBridge.resetSession();
			});
		xaero.modified = () -> cfg.xaeroEnabled != DEFAULT_CONFIG.xaeroEnabled;
		xaero.reset = () -> {
			cfg.xaeroEnabled = DEFAULT_CONFIG.xaeroEnabled;
			XaeroBridge.resetSession();
		};
		o.add(xaero);
		o.add(toggle("JourneyMap waypoints", JourneyMapBridge.installed()
				? "New strong areas (yellow, stashes orange) and world events (red) become JourneyMap waypoints in a Trace Scout group. They are not saved; leads you send from the summary are."
				: "JourneyMap is not installed.",
			() -> cfg.journeyMapLinks, v -> cfg.journeyMapLinks = v, DEFAULT_CONFIG.journeyMapLinks));
		o.add(live("JourneyMap", "Direct: the plugin is running and adds waypoints itself. Chat links: the plugin did not start, so locations go to your chat to click.",
			() -> !JourneyMapBridge.installed() ? "§7not installed" : JourneyMapBridge.direct() ? "§adirect" : "§echat links"));
		Row removeWp = action("Remove Trace Scout waypoints", "Delete every JourneyMap waypoint Trace Scout added.", "Remove",
			() -> Message.force(JourneyMapBridge.clear() ? "Removed Trace Scout's JourneyMap waypoints" : "Only possible when the JourneyMap plugin is active"));
		removeWp.persist = false;
		o.add(removeWp);
		o.add(header("Logging"));
		o.add(toggle("Log placements", "Write placements to a log file.", () -> cfg.logPlacements, v -> cfg.logPlacements = v, DEFAULT_CONFIG.logPlacements));
		o.add(toggle("Log joins and leaves", "Write player joins and leaves to a log file.", () -> cfg.logPlayers, v -> cfg.logPlayers = v, DEFAULT_CONFIG.logPlayers));
	}

	private static void library(List<Row> o, Config cfg) {
		o.add(header("Remembered areas"));
		o.add(toggle("Remember areas", "Keep areas you have found, even after you leave.", () -> cfg.memoryEnabled, v -> cfg.memoryEnabled = v, DEFAULT_CONFIG.memoryEnabled));
		o.add(presetI("Remember at", "Minimum confidence before an area is remembered.", () -> cfg.memoryMinConfidence, v -> cfg.memoryMinConfidence = v, PCT, "%", DEFAULT_CONFIG.memoryMinConfidence));
		o.add(link("Browse remembered areas", "Sort, star, tag, export and route through the areas you have saved.", () -> new AreasScreen(current)));
		o.add(header("Filters"));
		o.add(link("Quiet zones", "Places where Trace Scout stays silent (your own base, for example).", () -> new QuietZonesScreen(current)));
		o.add(link("Muted spots and spawn", "Areas you muted, and the spawn region to ignore.", () -> new MutesScreen(current)));
		o.add(link("Friends and watch list", "Players to ignore, and players to watch for.", () -> new FriendsScreen(current)));
		o.add(action("Mute the area I'm looking at", "Mute the detected area in front of you so it stops showing up.", "Mute", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.player == null) return;
			Tracker.Cluster cl = Tracker.INSTANCE.clusterInView(mc.player);
			if (cl == null) {
				Message.force("No detected area in front of you to mute");
			} else {
				if (mc.level != null) Mutes.INSTANCE.ensureLoaded(mc);
				Mutes.INSTANCE.add(Tracker.INSTANCE.dimension(), (int) Math.round(cl.x), (int) Math.round(cl.y), (int) Math.round(cl.z),
					Config.INSTANCE.muteRadius, cl.label, false);
				Message.force("Muted " + cl.label);
			}
		}));
	}

	private static void performance(List<Row> o, Config cfg) {
		Tracker t = Tracker.INSTANCE;
		o.add(header("Live numbers"));
		o.add(live("Frames per second", "Your current frame rate.", () -> Perf.fps + "  (budget x" + String.format(Locale.ROOT, "%.2f", Perf.factor) + ")"));
		o.add(live("Scan time", "Time Trace Scout spends scanning each tick.", () -> String.format(Locale.ROOT, "%.2f ms", Perf.msPerTick)));
		o.add(live("One chunk", "Average time for one quick scan and one deep scan of a chunk.",
			() -> String.format(Locale.ROOT, "%.2f / %.2f ms", t.fastScanMs(), t.deepScanMs())));
		o.add(live("Chunks per second", "How many chunks are being scanned (deep scans in brackets).", () -> Perf.chunksPerSecond + "  (deep " + Perf.deepPerSecond + ")"));
		o.add(live("Tracked and waiting", "Chunks being watched, and chunks queued for scanning.", () -> t.loadedChunkCount() + " / " + t.pendingScans()));
		o.add(live("Signals", "Block and mob signals currently counted.", () -> t.signalCount() + "  (mobs " + t.entitySignalCount() + ")"));
		o.add(live("Grouped as", "Above 6000 signals, signals of one kind in one small cube are combined before grouping so it stays fast. Their points are kept in full. Anything left out is counted here (normally 0).",
			() -> t.condenseCell <= 0 ? "§7not needed" : t.groupedPoints + " points §7(" + (long) t.condenseCell + "-block cubes)"
				+ (t.droppedSignals > 0 ? " §c" + t.droppedSignals + " weakest left out" : "")));
		o.add(live("Natural areas now", "Areas recognised as part of a natural structure.", () -> String.valueOf(t.hiddenStructures)));
		o.add(live("Activity hooks", "Whether the chest-lid and block-crack hooks work on this version. If a packet changed, only that feature turns off.",
			BlockEvents::activityStatus));
		o.add(live("Block-update hook", "Whether the hook that sees the server's block changes works on this version. If not, nearby chunks are rescanned instead.",
			() -> BlockEvents.working() ? "§aworking §7(" + BlockEvents.blockEvents + " blocks, " + BlockEvents.chunkEvents + " chunks)" : "§7not seen yet"));
		o.add(live("Fast section reads", "Whether section scans read the packed storage directly instead of one lookup per block.",
			() -> !cfg.fastSectionReads ? "off" : SectionReader.working() ? "§aworking" : "§7not seen yet"));
		o.add(live("Slow ticks", "Ticks (or HUD frames) where Trace Scout took 5 ms or more, and what took the time in the last one. "
				+ "Also written to the game log every 10 seconds at most.",
			() -> Perf.spikes == 0 ? "none" : Perf.spikes + ", last " + Perf.lastSpike));
		o.add(live("Zone rebuilds", "How often the structure zones had to be worked out again, and what had changed. Shown so a "
				+ "stutter can be traced; rebuilds are normal while you move or chunks are scanned.", Perf::zoneRebuilds));
		o.add(live("Worst slow tick", "The slowest tick this session and what took the time. Parts in [brackets] are steps of the "
				+ "area rebuild. Please quote this line when reporting a stutter.", () -> Perf.worstSpike));
		o.add(live("Errors", "Problems caught inside the mod. Zero is good.", () -> String.valueOf(Perf.errors)));
		if (!Perf.lastError.isEmpty()) o.add(note("Last error: " + Perf.lastError));
		o.add(toggle("Performance box on screen", "Show these numbers in a small box on your HUD. Move it with the HUD editor.", () -> cfg.hudPerf.enabled, v -> cfg.hudPerf.enabled = v, DEFAULT_CONFIG.hudPerf.enabled));
		o.add(header("Limits"));
		o.add(toggle("Adaptive budget", "Automatically scan less when your FPS drops.", () -> cfg.adaptiveBudget, v -> cfg.adaptiveBudget = v, DEFAULT_CONFIG.adaptiveBudget));
		o.add(slider("Keep FPS above", "The adaptive budget backs off below this frame rate.", () -> cfg.fpsFloor, v -> cfg.fpsFloor = (int) v, 20, 120, 1, v -> (long) v + " fps", DEFAULT_CONFIG.fpsFloor));
		o.add(slider("Scan budget", "Most time per tick the scanner may use.", () -> cfg.scanBudgetMs, v -> cfg.scanBudgetMs = v, 0.5, 16, 0.5, v -> num(v) + " ms", DEFAULT_CONFIG.scanBudgetMs));
		o.add(presetD("Deep scan every", "Heavy checks (shapes, lights, built blocks) repeat this often.", () -> cfg.deepScanSeconds, v -> cfg.deepScanSeconds = (int) v, DEEP, v -> (long) v + " s", DEFAULT_CONFIG.deepScanSeconds));
		o.add(presetI("Safety rescan", "How often a chunk is rescanned even when nothing changed in it. Only used while the block-update hook is working; 0 = only when the server resends a chunk.", () -> cfg.rescanMinutes, v -> cfg.rescanMinutes = v, new int[] {0, 5, 15, 30, 60}, " min", DEFAULT_CONFIG.rescanMinutes));
		o.add(toggle("Pause when paused", "Stop scanning while the game is paused or a menu is open in single-player.", () -> cfg.pauseScanWhenPaused, v -> cfg.pauseScanWhenPaused = v, DEFAULT_CONFIG.pauseScanWhenPaused));
		o.add(toggle("Fast section reads", "Read a section's blocks straight from its packed storage instead of one lookup per block, so full-section scans are faster. If it does not work on your version the scans fall back to the normal lookups.", () -> cfg.fastSectionReads, v -> cfg.fastSectionReads = v, DEFAULT_CONFIG.fastSectionReads));
		o.add(toggle("Off-thread deep scans", "Run the heavy deep scan on a background thread and fold the result back in on the next tick, so it does not take time from the render thread. Turning it off scans deep on the render thread as before.", () -> cfg.offThreadDeepScan, v -> cfg.offThreadDeepScan = v, DEFAULT_CONFIG.offThreadDeepScan));
		o.add(toggle("Scan ahead when fast", "When flying or riding, scan the chunks in front of you first and skip deep scans of chunks behind you.",
			() -> cfg.scanAhead, v -> cfg.scanAhead = v, DEFAULT_CONFIG.scanAhead));
		o.add(live("Speed", "Your speed. Above about 12 blocks a second, scanning looks ahead.", () -> String.format(Locale.ROOT, "%.1f blocks/s", t.speed())));
		o.add(toggle("Slower watch when alone", "Check nearby chunks for new placements a quarter as often when no other player is around.",
			() -> cfg.slowWatchWhenAlone, v -> cfg.slowWatchWhenAlone = v, DEFAULT_CONFIG.slowWatchWhenAlone));
		Row switchRow = button("Switch tools off", "Every tool that is off costs nothing. Low-cost mode turns off the expensive ones.", () -> "Tools  >", () -> {
			jumpTo = Cat.TOOLS;
			collapsed.remove(Cat.TOOLS);
			query = "";
		});
		switchRow.persist = false;
		o.add(switchRow);
		Row clearErr = action("Clear error count", "Reset the error counter.", "Clear", () -> {
			Perf.errors = 0;
			Perf.lastError = "";
		});
		clearErr.persist = false;
		o.add(clearErr);
	}

	private static void system(List<Row> o, Config cfg) {
		o.add(header("Profiles and logs"));
		o.add(link("Presets and profiles", "Save, load and switch settings per server.", () -> new ProfilesScreen(current)));
		o.add(link("Logs", "Open or clear the placement and player logs.", () -> new LogScreen(current)));
		o.add(link("Help and rules", "How the mod works, what it can and cannot see, and server rules.", () -> new HelpScreen(current, false)));
		o.add(link("Open full guide", "Read the full user guide in a scrollable in-game reader with a table of contents.", () -> new GuideScreen(current)));
		Row guideRow = action("Save full guide", "Extracts the full GUIDE.md from the mod jar to config/tracescout/GUIDE.md.", "Save",
			() -> Message.force(HelpScreen.exportGuide()));
		guideRow.persist = false;
		guideRow.rebuild = false;
		o.add(guideRow);
		o.add(header("Safety"));
		Row panicRow = action("Panic: hide everything", "Hides the HUD, silences messages and closes menus immediately. Use the panic key to bring it back.", "Panic", () -> {
			Minecraft mc = Minecraft.getInstance();
			if (!TraceScoutClient.panicKeyBound()) {
				Message.force("Bind the Panic key in Controls first so you can un-hide");
				return;
			}
			TraceScoutClient.enterPanic(mc);
		});
		panicRow.persist = false; // the screen closes; never save state or rebuild on a dead screen
		panicRow.rebuild = false;
		o.add(panicRow);
		o.add(note("Settings save the moment you change them."));
	}
}
