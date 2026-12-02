package dev.tracescout;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The full-screen chunk map: every chunk whose age Trace Scout has judged in this world and dimension (old orange, new
 * blue), with what it found drawn on top. Drag to move, scroll to zoom, hover for details, click to select a spot and
 * point the arrow at it, copy it or send it to JourneyMap. Layers are switched on the left.
 *
 * <p>Only drawing calls the mod already uses elsewhere (fills and text) are used, and the mouse button is polled like
 * in the HUD editor, so this keeps working when Minecraft changes its mouse-event methods. Without mouse polling, the
 * arrow buttons pan the map and "Select centre" selects the middle.
 */
public final class WorldMapScreen extends Screen {
	private static final int PANEL_W = 156, BAR_H = 26, ROW = 19, LEGEND_ROW = 12;
	private static final int BG = 0xFF0E1216, GRID = 0x22FFFFFF;
	private static final int SIDE_BG = 0xFF0C1014, BAR_BG = 0xFF0C1014, BORDER = 0xFF28313B, SUB_LINE = 0xFF1A2028;
	private static final int ACCENT = 0xFF4FB3D9, LABEL_DIM = 0xFF7D8C9C, LEGEND_TEXT = 0xFFD2DBE4;
	private static final int TRACK_BG = 0xFF1D242C, SCROLL_TRACK = 0x44000000, SCROLL_THUMB = 0xFF8C9AA8;
	private static final int C_OLD = 0xE0E09030, C_NEW = 0xD05090F0, C_GUESS = 0x905080C0;
	private static final int C_BANNER = 0xFFFF8800, C_EVENT = 0xFFFF4444, C_PLAYER = 0xFF55AAFF, C_LINK = 0xFFB060FF,
		C_TRAIL = 0xFFFF55FF, C_TARGET = 0xFF55FFFF, C_REMEMBERED = 0xFFFFFFFF, C_STARRED = 0xFFFFD700, C_KEPT_OUT = 0xFFFF3030;
	private static final int C_PLACEMENT = 0xFF70E070, C_LOGOUT = 0xFFE09050, C_ARROW = 0x5555AAFF;

	private record LegendItem(int colour, String label, int shape) {}
	private static final int SHAPE_SQ = 0, SHAPE_FRAMED = 1, SHAPE_GRADIENT = 2, SHAPE_OUTLINE = 3, SHAPE_DIAMOND = 4, SHAPE_X = 5, SHAPE_DOT = 6;
	private static final LegendItem[] LEGEND_ITEMS = {
		new LegendItem(C_OLD, "Old chunk (visited)", SHAPE_SQ),
		new LegendItem(C_NEW, "New chunk (fresh)", SHAPE_SQ),
		new LegendItem(C_GUESS, "Probably new", SHAPE_SQ),
		new LegendItem(BG | 0xFF000000, "Not judged yet", SHAPE_FRAMED),
		new LegendItem(strengthColour(100), "Area (yellow -> red)", SHAPE_GRADIENT),
		new LegendItem(C_REMEMBERED, "Remembered area", SHAPE_SQ),
		new LegendItem(C_BANNER, "Map banner", SHAPE_SQ),
		new LegendItem(C_EVENT, "World event", SHAPE_SQ),
		new LegendItem(C_PLAYER, "Player seen", SHAPE_DOT),
		new LegendItem(C_PLACEMENT, "Placement", SHAPE_SQ),
		new LegendItem(C_LOGOUT, "Logout spot", SHAPE_OUTLINE),
		new LegendItem(C_LINK, "Nether link", SHAPE_DIAMOND),
		new LegendItem(C_TRAIL, "Old-chunk trail", SHAPE_SQ),
		new LegendItem(C_TARGET, "Arrow target", SHAPE_OUTLINE),
		new LegendItem(structureColour("mineshaft"), "Structure outline", SHAPE_OUTLINE),
		new LegendItem(C_KEPT_OUT, "Blocked by build", SHAPE_X),
		new LegendItem(0xFFFFFFFF, "You", SHAPE_DOT),
	};

	// sidebar state: legend scrolls independently; very short screens (<310 px) switch to Layers / Legend tabs
	private int legendScroll = 0;
	private boolean legendTab = false;

	private final Screen previous;
	private final ChunkMapView view;

	// the cached grid of squares (built for the viewport plus a margin, so panning does not rebuild it every frame)
	private byte[] grid = new byte[0];
	private int gx0, gz0, gw, gh, gStep = -1, gVersion = -1;
	private long gBuiltAt;
	private int[] runs = new int[0]; // col, row, length, colour (in squares, from gx0/gz0)
	private int runCount;

	// mouse (polled)
	private boolean wasDown = true, ignoreUntilRelease = true, dragging, sliderDragging;
	private double pressX, pressY, lastX, lastY;

	// the "Go to X, Z" box and the shift-drag ruler (both live on the bottom bar / over the map)
	private EditBox goBox;
	private boolean rulerDown;
	private double rulerWx0, rulerWz0, rulerWx1, rulerWz1; // world block coordinates so zoom/pan keep the anchor fixed
	private int rulerBoxTop, rulerBoxBottom;

	// the time-range slider: 0 shows everything, then a logarithmic window from 10 s to 6 h
	private double timeT;

	/** The eight compass points, from north clockwise. */
	private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

	// what is under the cursor / selected
	/** Something drawn on the map, at a world position (blocks); its screen position is worked out when drawn. */
	private record Mark(String kind, String name, int x, int z, double wx, double wz, int value, int y) {
		Mark(String kind, String name, int x, int z, double wx, double wz) {
			this(kind, name, x, z, wx, wz, 0, Integer.MIN_VALUE);
		}
	}

	/** When the markers were last collected: they are refreshed four times a second, not every frame. */
	private long marksAt = 0;

	private final List<Mark> marks = new ArrayList<>();
	private Mark selected;

	public WorldMapScreen(Screen previous) {
		super(Component.literal("Chunk map"));
		this.previous = previous;
		this.view = Config.INSTANCE.fullMapPpc > 0 ? ChunkMapView.atPpc(Config.INSTANCE.fullMapPpc) : new ChunkMapView(Config.INSTANCE.fullMapZoom);
		LocalPlayer p = Minecraft.getInstance().player;
		if (p != null) view.centreOnBlock(p.getX(), p.getZ());
	}

	@Override
	public void onClose() {
		rememberZoom();
		Config.INSTANCE.save();
		Minecraft.getInstance().setScreenAndShow(previous);
	}

	// ---- widgets -------------------------------------------------------------------------------------------------

	private void btn(int x, int y, int w, int h, String label, Runnable action) {
		this.addRenderableWidget(Button.builder(Component.literal(label), b -> {
			ignoreUntilRelease = true; // never let a button click (like closing the selection bar) fall through to the map
			pressedInMap = false;
			dragging = false;
			sliderDragging = false;
			action.run();
			this.rebuildWidgets();
		}).bounds(x, y, w, h).build());
	}

	private void btn(int x, int y, int w, String label, Runnable action) {
		btn(x, y, w, 20, label, action);
	}

	private void layer(int y, String name, boolean on, Runnable flip) {
		btn(5, y, PANEL_W - 11, 18, (on ? "§f" : "§7") + name + " " + (on ? "§aON" : "§8OFF"), () -> {
			flip.run();
			marksAt = 0;
			Config.INSTANCE.save();
		});
	}

	private boolean compactSidebar() {
		return this.height < 310;
	}

	private int legendTop() {
		return compactSidebar() ? 46 : 232;
	}

	private int legendVisibleRows() {
		return Math.max(1, (this.height - 6 - legendTop()) / LEGEND_ROW);
	}

	private int maxLegendScroll() {
		return Math.max(0, LEGEND_ITEMS.length - legendVisibleRows());
	}

	@Override
	protected void init() {
		AreaMemory.INSTANCE.ensureLoaded(Minecraft.getInstance());
		Config cfg = Config.INSTANCE;
		view.setViewport(PANEL_W, 0, Math.max(1, this.width - PANEL_W), Math.max(1, this.height - barH()));
		Labels.leftMouseDown(Minecraft.getInstance()); // finds out whether the mouse can be polled on this version
		legendScroll = Math.max(0, Math.min(legendScroll, maxLegendScroll()));

		boolean compact = compactSidebar();
		if (compact) {
			int tw = (PANEL_W - 14) / 2;
			btn(5, 24, tw, 18, (!legendTab ? "§b" : "§7") + "Layers", () -> legendTab = false);
			btn(5 + tw + 3, 24, tw, 18, (legendTab ? "§b" : "§7") + "Legend", () -> legendTab = true);
		}
		if (!compact || !legendTab) {
			int y = compact ? 46 : 24;
			layer(y, "Areas", cfg.fmAreas, () -> cfg.fmAreas = !cfg.fmAreas);
			layer(y += ROW, "Remembered", cfg.fmRemembered, () -> cfg.fmRemembered = !cfg.fmRemembered);
			layer(y += ROW, "Map banners", cfg.fmBanners, () -> cfg.fmBanners = !cfg.fmBanners);
			layer(y += ROW, "World events", cfg.fmEvents, () -> cfg.fmEvents = !cfg.fmEvents);
			layer(y += ROW, "Players seen", cfg.fmPlayers, () -> cfg.fmPlayers = !cfg.fmPlayers);
			layer(y += ROW, "Placements", cfg.fmPlacements, () -> cfg.fmPlacements = !cfg.fmPlacements);
			layer(y += ROW, "Logout spots", cfg.fmLogouts, () -> cfg.fmLogouts = !cfg.fmLogouts);
			layer(y += ROW, "Nether links", cfg.fmLinks, () -> cfg.fmLinks = !cfg.fmLinks);
			layer(y += ROW, "Trail", cfg.fmTrail, () -> cfg.fmTrail = !cfg.fmTrail);
			layer(y += ROW, "Structures", cfg.fmStructures, () -> cfg.fmStructures = !cfg.fmStructures);
		}

		// Bottom bar, up to three rows (bottom to top): the bottom row (centre, zoom, save, done), the go/moving row
		// (the "Go to X, Z" box, time slider, and moving buttons when the window is narrow), and a selection's buttons.
		int by = by();
		int r1 = r1();
		int rSel = rSel();
		int x = PANEL_W + 6;
		btn(x, by, 88, "Centre on me", () -> {
			LocalPlayer p = Minecraft.getInstance().player;
			if (p != null) view.centreOnBlock(p.getX(), p.getZ());
		});
		x += 92;
		btn(x, by, 20, "-", () -> zoom(-1));
		btn(x + 22, by, 20, "+", () -> zoom(1));
		x += 46 + 132; // the zoom label is drawn here

		// the moving buttons: bottom row when there is room, the go/moving row (right) when the window is narrow
		int px = narrow() ? this.width - 6 - 178 : x, py = narrow() ? r1 : by;
		boolean showArrows = !narrow() || px >= PANEL_W + 114;
		if (showArrows) { // arrows always there when space allows: dragging may not work on every version (see MouseProbe)
			double stepPx = Math.max(8, Math.min(view.vw, view.vh) / 4.0);
			btn(px, py, 20, "<", () -> view.pan(stepPx, 0));
			btn(px + 22, py, 20, ">", () -> view.pan(-stepPx, 0));
			btn(px + 44, py, 20, "^", () -> view.pan(0, stepPx));
			btn(px + 66, py, 20, "v", () -> view.pan(0, -stepPx));
			btn(px + 88, py, 90, "Select centre", () -> select(view.vx + view.vw / 2.0, view.vy + view.vh / 2.0));
		}

		// the "Go to X, Z" box and its Go button, on the go/moving row (left)
		int goW = narrow() ? Math.max(48, Math.min(76, px - (PANEL_W + 6) - 36)) : 76;
		String prevGo = goBox == null ? "" : goBox.getValue();
		goBox = new EditBox(Minecraft.getInstance().font, PANEL_W + 6, r1, goW, 20, Component.literal("Go to X, Z"));
		goBox.setHint(Component.literal("x z"));
		goBox.setMaxLength(24);
		if (!prevGo.isEmpty()) goBox.setValue(prevGo);
		this.addRenderableWidget(goBox);
		btn(PANEL_W + 6 + goW + 4, r1, 28, "Go", this::go);

		int right = this.width - 6;
		this.addRenderableWidget(Button.builder(Component.literal("Save PNG"), b -> {
			ignoreUntilRelease = true;
			pressedInMap = false;
			this.savePng();
		}).bounds(right - 122, by, 68, 20).build());
		this.addRenderableWidget(Button.builder(Component.literal("Done"), b -> this.onClose()).bounds(right - 50, by, 50, 20).build());
		if (selected != null) {
			Mark s = selected;
			BlockPos pos = new BlockPos(s.x(), s.y() != Integer.MIN_VALUE ? s.y() : playerY(), s.z());
			int sx = right;
			btn(sx - 20, rSel, 20, "X", () -> selected = null);
			btn(sx - 58, rSel, 36, "JM", () -> {
				if (!JourneyMapBridge.installed()) Message.force("JourneyMap is not installed");
				else {
					int st = JourneyMapBridge.sendStatus(pos, Tracker.INSTANCE.dimension(), s.name(), JourneyMapBridge.CYAN, true);
					if (st == 1) Message.force("Added to JourneyMap: " + s.name());
					else if (st == 2) Message.force("In your chat: click it to make a JourneyMap waypoint");
					else Message.force("Could not send to JourneyMap");
				}
			});
			btn(sx - 98, rSel, 38, "Copy", () -> {
				String c = s.x() + " " + (s.y() != Integer.MIN_VALUE ? String.valueOf(s.y()) : "~") + " " + s.z();
				Message.force(Util.copyToClipboard(Minecraft.getInstance(), c) ? "Copied " + c : "Could not copy to the clipboard");
			});
			btn(sx - 144, rSel, 44, "Arrow", () -> {
				boolean locked = Tracker.INSTANCE.toggleLockOn(pos);
				Message.force(locked ? "Arrow locked on " + s.name() + " (investigation mode; press it again to unlock)" : "Investigation unlocked");
			});
		}
	}

	/** The time slider's width in pixels, on the go/moving row. */
	private static final int SLIDER_W = 104;

	/** The time slider's track, after the Go button and "Time:..." label. */
	private int sliderX0() {
		return PANEL_W + 190;
	}

	/** True when there is horizontal room on the go/moving row for the time-range slider without overlapping arrows. */
	private boolean showTimeSlider() {
		int limit = narrow() ? this.width - 6 - 186 : this.width - 10;
		return sliderX0() + SLIDER_W <= limit;
	}

	/** True when the cursor is on the time slider. */
	private boolean sliderAt(int mx, int my) {
		if (!showTimeSlider()) return false;
		int x0 = sliderX0(), x1 = x0 + SLIDER_W;
		return mx >= x0 - 4 && mx <= x1 + 4 && my >= r1() - 2 && my <= r1() + BAR_H - 3;
	}

	private void setSliderFromX(int mx) {
		int x0 = sliderX0(), x1 = x0 + SLIDER_W;
		double next = Math.max(0, Math.min(1, (mx - x0) / (double) (x1 - x0)));
		if (next != timeT) {
			timeT = next;
			marksAt = 0; // re-filter visible markers right away
		}
	}

	/** The map's time window in ms: 0 shows everything, otherwise a logarithmic window from 10 s to 6 h. */
	static long timeWindow(double t) {
		if (t <= 0.02) return 0;
		double f = (t - 0.02) / 0.98;
		return Math.round(10_000L * Math.pow(2160.0, f));
	}

	/** The slider's label: "All", "5 min", "6 h"... */
	static String timeLabel(double t) {
		long s = timeWindow(t) / 1000;
		if (s == 0) return "All";
		return s < 90 ? s + " s" : s < 5400 ? s / 60 + " min" : s / 3600 + " h";
	}

	/** True when the bottom row cannot hold the moving buttons next to the zoom controls, Save PNG, and Done. */
	private boolean narrow() {
		return PANEL_W + 6 + 92 + 46 + 132 + 184 + 128 + 6 > this.width;
	}

	/** Height of the bar under the map: the bottom row and the go/moving row, plus a third for a selection. */
	private int barH() {
		int rows = 2;
		if (selected != null) rows++;
		return BAR_H + (rows - 1) * (BAR_H - 1);
	}

	/** The bottom row's top (sits at the bottom of the screen, inside the bar). */
	private int by() {
		return this.height - BAR_H + 3;
	}

	/** The go/moving row's top (one above the bottom row). */
	private int r1() {
		return by() - (BAR_H - 1);
	}

	/** The selection's row's top (two above the bottom row). */
	private int rSel() {
		return by() - 2 * (BAR_H - 1);
	}

	private int playerY() {
		LocalPlayer p = Minecraft.getInstance().player;
		return p == null ? 64 : p.getBlockY();
	}

	private void zoom(int dir) {
		view.zoomAt(view.vx + view.vw / 2.0, view.vy + view.vh / 2.0, dir);
		rememberZoom();
	}

	private void rememberZoom() {
		Config.INSTANCE.fullMapZoom = view.zoom();
		Config.INSTANCE.fullMapPpc = view.ppc();
	}

	/** Reads "x z" from the Go box and centres the map on those block coordinates. */
	private void go() {
		if (goBox == null) return;
		List<String> nums = new ArrayList<>();
		for (String p : goBox.getValue().trim().split("[\\s,]+")) if (!p.isEmpty()) nums.add(p);
		if (nums.size() < 2) {
			Message.force("Enter two coordinates: x z");
			return;
		}
		try {
			double x = Double.parseDouble(nums.get(0));
			double z = Double.parseDouble(nums.get(1));
			view.centreOnBlock(x, z);
			rememberZoom();
			Message.force("Went to " + (int) x + ", " + (int) z);
		} catch (NumberFormatException e) {
			Message.force("Could not read those coordinates");
		}
	}

	/** Renders the visible map (chunk ages, structures, markers) to a PNG in the config's exports folder. */
	private void savePng() {
		int w = view.vw, h = view.vh;
		if (w <= 1 || h <= 1) return;
		int ox = view.vx, oy = view.vy;
		view.setViewport(0, 0, w, h); // draw in image-relative coordinates
		try (NativeImage img = new NativeImage(w, h, true)) {
			ImgPainter p = new ImgPainter(img);
			drawMap(p);
			if (Config.INSTANCE.fmStructures) drawStructures(p, Minecraft.getInstance());
			drawMarks(p, Minecraft.getInstance());
			Path dir = FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("exports");
			Files.createDirectories(dir);
			String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
			img.writeToFile(dir.resolve("map-" + stamp + ".png"));
			Message.force("Saved map to config/tracescout/exports/map-" + stamp + ".png");
		} catch (Exception e) {
			Perf.error("save map PNG", e);
			Message.force("Could not save the map PNG");
		} finally {
			view.setViewport(ox, oy, w, h); // restore the view
		}
	}

	/**
	 * Scroll zooms around the cursor, by how far you scrolled: a mouse wheel notch is one clear step, a trackpad's
	 * stream of small scrolls zooms smoothly (before, every tiny trackpad scroll jumped a whole level).
	 */
	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY == 0 && scrollX == 0) return false;
		if (mouseX < PANEL_W && (!compactSidebar() || legendTab)) {
			int step = scrollY > 0 ? -2 : 2;
			legendScroll = Math.max(0, Math.min(maxLegendScroll(), legendScroll + step));
			return true;
		}
		if (!view.contains(mouseX, mouseY)) return false;
		if (scrollY != 0 && view.scrollZoom(scrollY, mouseX, mouseY)) rememberZoom();
		return true;
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if (goBox != null && goBox.isFocused()
			&& (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER)) {
			go();
			return true;
		}
		return super.keyPressed(event);
	}

	// ---- drawing -------------------------------------------------------------------------------------------------

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		// Draw the dark sidebar and bottom bar chrome before widgets so buttons sit cleanly on top
		g.fill(0, 0, PANEL_W, this.height, SIDE_BG);
		g.fill(PANEL_W - 1, 0, PANEL_W, this.height, BORDER);
		int barTop = this.height - barH();
		g.fill(PANEL_W, barTop, this.width, this.height, BAR_BG);
		g.fill(PANEL_W, barTop, this.width, barTop + 1, BORDER);
		g.fill(PANEL_W, this.height - BAR_H, this.width, this.height - BAR_H + 1, SUB_LINE);
		if (selected != null) g.fill(PANEL_W, barTop + BAR_H - 1, this.width, barTop + BAR_H, SUB_LINE);
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		try {
			Minecraft mc = Minecraft.getInstance();
			mouse(mc, mouseX, mouseY);
			Painter p = new GuiPainter(g);
			drawMap(p);
			if (Config.INSTANCE.fmStructures) drawStructures(p, mc);
			collectMarks(mc);
			drawMarks(p, mc);
			if (rulerDown) drawRuler(g, mc);
			drawPanelAndBar(g, mc, mouseX, mouseY);
			if (view.contains(mouseX, mouseY) && !dragging) tooltip(g, mc.font, mouseX, mouseY);
			if (MouseProbe.debug) mouseDebug(g, mc);
		} catch (RuntimeException e) {
			Perf.error("chunk map", e);
		}
	}

	/** The /tracescout mouse readout, over the map. */
	private void mouseDebug(GuiGraphicsExtractor g, Minecraft mc) {
		java.util.List<String> lines = MouseProbe.report(mc);
		int w = 0;
		for (String l : lines) w = Math.max(w, mc.font.width(l));
		int x = view.vx + 4, y = view.vy + 20;
		g.fill(x - 2, y - 2, x + w + 2, y + lines.size() * 10, 0xD0000000);
		for (String l : lines) {
			g.text(mc.font, l, x, y, 0xFFFFFFFF, false);
			y += 10;
		}
	}

	/** Drag to pan, click (press and release without moving) to select, shift-drag to measure. Polled, like the HUD editor. */
	private void mouse(Minecraft mc, int mx, int my) {
		boolean down = Labels.leftMouseDown(mc);
		boolean shift = shiftDown(mc);
		if (ignoreUntilRelease) { // the click that opened this screen
			if (!down) ignoreUntilRelease = false;
			wasDown = down;
			return;
		}
		if (shift) { // measuring, not panning/selecting
			dragging = false;
			pressedInMap = false;
			sliderDragging = false;
			if (down && !wasDown && view.contains(mx, my)) {
				rulerDown = true;
				rulerWx0 = rulerWx1 = view.chunkX(mx) * 16.0;
				rulerWz0 = rulerWz1 = view.chunkZ(my) * 16.0;
			} else if (rulerDown) {
				double cx = Math.max(view.vx, Math.min(view.vx + view.vw - 1, mx));
				double cy = Math.max(view.vy, Math.min(view.vy + view.vh - 1, my));
				rulerWx1 = view.chunkX(cx) * 16.0;
				rulerWz1 = view.chunkZ(cy) * 16.0;
			}
			if (!down) rulerDown = false;
			wasDown = down;
			return;
		}
		if (rulerDown) rulerDown = false; // shift let go
		if (!pressedInMap && (sliderDragging || (down && !wasDown && sliderAt(mx, my)))) {
			if (down) {
				sliderDragging = true;
				setSliderFromX(mx);
			} else {
				sliderDragging = false;
			}
			wasDown = down;
			return;
		}
		if (down && !wasDown && view.contains(mx, my)) {
			pressX = lastX = mx;
			pressY = lastY = my;
			dragging = false;
			pressedInMap = true;
		}
		if (down && pressedInMap) {
			if (!dragging && Math.abs(mx - pressX) + Math.abs(my - pressY) > 3) dragging = true;
			if (dragging) view.pan(mx - lastX, my - lastY);
			lastX = mx;
			lastY = my;
		}
		if (!down && wasDown && pressedInMap) {
			if (!dragging) select(mx, my);
			dragging = false;
			pressedInMap = false;
		}
		wasDown = down;
	}

	/** Is a shift key held? (Shift-drag measures a distance on the map.) */
	// isKeyDown's signature differs by Minecraft version: (Window, int) in some, (int) in others. The right overload is
	// bound once via reflection so the ruler works on both without a version check.
	private static final java.lang.reflect.Method IS_SHIFT_DOWN;
	private static final boolean SHIFT_DOWN_TAKES_WINDOW;

	static {
		java.lang.reflect.Method m = null;
		boolean takesWindow = false;
		try {
			m = InputConstants.class.getMethod("isKeyDown", com.mojang.blaze3d.platform.Window.class, int.class);
			takesWindow = true;
		} catch (NoSuchMethodException e) {
			try {
				m = InputConstants.class.getMethod("isKeyDown", int.class);
			} catch (NoSuchMethodException e2) {
				// leave null: shift detection is unavailable
			}
		}
		IS_SHIFT_DOWN = m;
		SHIFT_DOWN_TAKES_WINDOW = takesWindow;
	}

	private static boolean shiftDown(Minecraft mc) {
		if (IS_SHIFT_DOWN == null) return false;
		try {
			com.mojang.blaze3d.platform.Window w = mc.getWindow();
			if (SHIFT_DOWN_TAKES_WINDOW) {
				return (boolean) IS_SHIFT_DOWN.invoke(null, w, InputConstants.KEY_LSHIFT)
					|| (boolean) IS_SHIFT_DOWN.invoke(null, w, InputConstants.KEY_RSHIFT);
			}
			return (boolean) IS_SHIFT_DOWN.invoke(null, InputConstants.KEY_LSHIFT)
				|| (boolean) IS_SHIFT_DOWN.invoke(null, InputConstants.KEY_RSHIFT);
		} catch (Exception e) {
			return false;
		}
	}

	/**
	 * The shift-drag ruler: a line between two points with the distance in blocks and chunks, the compass bearing, and
	 * the matching coordinates in the other dimension.
	 */
	private void drawRuler(GuiGraphicsExtractor g, Minecraft mc) {
		Painter p = new GuiPainter(g);
		double x0 = sx(rulerWx0), y0 = sy(rulerWz0);
		double x1 = sx(rulerWx1), y1 = sy(rulerWz1);
		double dx = rulerWx1 - rulerWx0, dz = rulerWz1 - rulerWz0;
		double dist = Math.sqrt(dx * dx + dz * dz);
		double bearing = (Math.toDegrees(Math.atan2(dx, -dz)) + 360) % 360;
		String compass = COMPASS[(int) Math.round(bearing / 45) % 8];
		line(p, x0, y0, x1, y1, 0xFF55FFFF);
		if (inView(x0, y0)) square(p, (int) Math.round(x0) - 2, (int) Math.round(y0) - 2, 4, 0xFF55FFFF);
		if (inView(x1, y1)) square(p, (int) Math.round(x1) - 2, (int) Math.round(y1) - 2, 4, 0xFF55FFFF);
		List<String> lines = new ArrayList<>();
		lines.add("§b" + Math.round(dist) + " blocks §7· " + String.format(java.util.Locale.ROOT, "%.1f", dist / 16)
			+ " chunks · " + compass + " §7(" + Math.round(bearing) + "°)");
		String cross = Util.crossDim(Tracker.INSTANCE.dimension(), Math.round(rulerWx1), Math.round(rulerWz1));
		if (!cross.isEmpty()) lines.add("§7" + cross);
		int w = 0;
		for (String l : lines) w = Math.max(w, mc.font.width(l));
		int boxW = w + 8, boxH = lines.size() * 10 + 4;
		int lx = (int) Math.round(x1) + 10;
		if (lx + boxW > view.vx + view.vw - 4) lx = (int) Math.round(x1) - boxW - 10;
		lx = Math.max(view.vx + 4, Math.min(view.vx + view.vw - boxW - 4, lx));
		int ly = (int) Math.round(y1) - boxH - 8;
		if (ly < view.vy + 22) ly = (int) Math.round(y1) + 8;
		ly = Math.max(view.vy + 4, Math.min(view.vy + view.vh - boxH - 4, ly));
		rulerBoxTop = ly;
		rulerBoxBottom = ly + boxH;
		g.fill(lx, ly, lx + boxW, ly + boxH, 0xEE0C1014);
		frame(g, lx, ly, boxW, boxH, BORDER);
		int ty = ly + 3;
		for (String l : lines) {
			p.text(mc.font, l, lx + 4, ty, 0xFFFFFFFF, false);
			ty += 10;
		}
	}

	private boolean pressedInMap;

	private void select(double sx, double sy) {
		Mark m = markAt(sx, sy);
		if (m == null) {
			int cx = (int) Math.floor(view.chunkX(sx)), cz = (int) Math.floor(view.chunkZ(sy));
			m = new Mark("Chunk", "Chunk " + cx + ", " + cz, cx * 16 + 8, cz * 16 + 8, cx * 16 + 8.5, cz * 16 + 8.5);
		}
		selected = m;
		this.rebuildWidgets();
	}

	private Mark markAt(double sx, double sy) {
		Mark best = null;
		double bd = 7 * 7;
		for (Mark m : marks) {
			double ex = sx(m.wx()) - sx, ey = sy(m.wz()) - sy, d = ex * ex + ey * ey;
			if (d <= bd) {
				bd = d;
				best = m;
			}
		}
		return best;
	}

	/**
	 * Most rectangles drawn per frame. Speckled land (old and new chunks mixed one by one) can need one rectangle per
	 * chunk; above this the map draws bigger squares instead (the zoom label says "simplified") until you zoom in.
	 */
	private static final int MAX_DRAWN_RUNS = 12_000;
	/** The zoom's own square size when the grid was built (the grid itself may be coarser, see MAX_DRAWN_RUNS). */
	private int gWantStep = -1;

	/** Rebuilds the cached squares when the view leaves them, the zoom changes, or the ages changed a while ago. */
	private void ensureGrid() {
		ChunkAges ages = Tracker.INSTANCE.ages;
		int want = view.step();
		long now = System.currentTimeMillis();
		boolean rebuild = want != gWantStep || gStep <= 0
			|| (ages.version() != gVersion && now - gBuiltAt > (gStep >= 8 ? 5000 : 1000));
		if (!rebuild) {
			int vx0 = Math.floorDiv((int) Math.floor(view.chunkX(view.vx)), gStep), vz0 = Math.floorDiv((int) Math.floor(view.chunkZ(view.vy)), gStep);
			int vx1 = Math.floorDiv((int) Math.floor(view.chunkX(view.vx + view.vw)), gStep), vz1 = Math.floorDiv((int) Math.floor(view.chunkZ(view.vy + view.vh)), gStep);
			rebuild = vx0 < gx0 || vz0 < gz0 || vx1 >= gx0 + gw || vz1 >= gz0 + gh;
		}
		if (!rebuild) return;
		gWantStep = want;
		gVersion = ages.version();
		gBuiltAt = now;
		int step = want;
		while (true) {
			buildGrid(ages, step);
			// the cached grid is about 4 times the visible area, so about a quarter of its rectangles are drawn at once
			if (runCount / 4 <= MAX_DRAWN_RUNS || step >= 32) break;
			step *= 2;
		}
	}

	private void buildGrid(ChunkAges ages, int step) {
		int vx0 = Math.floorDiv((int) Math.floor(view.chunkX(view.vx)), step), vz0 = Math.floorDiv((int) Math.floor(view.chunkZ(view.vy)), step);
		int vx1 = Math.floorDiv((int) Math.floor(view.chunkX(view.vx + view.vw)), step), vz1 = Math.floorDiv((int) Math.floor(view.chunkZ(view.vy + view.vh)), step);
		int w = vx1 - vx0 + 1, h = vz1 - vz0 + 1;
		gx0 = vx0 - w / 2;
		gz0 = vz0 - h / 2;
		gw = w * 2;
		gh = h * 2;
		gStep = step;
		grid = ages.region(gx0, gz0, gw, gh, step);
		// merge squares of the same age in a row into one rectangle
		int[] r = new int[Math.max(256, gw * gh / 16) * 4]; // grows if a noisy view needs more
		int n = 0;
		for (int row = 0; row < gh; row++) {
			int col = 0;
			while (col < gw) {
				byte a = grid[row * gw + col];
				int start = col;
				while (col < gw && grid[row * gw + col] == a) col++;
				if (a == ChunkAges.UNKNOWN) continue;
				if ((n + 1) * 4 > r.length) r = java.util.Arrays.copyOf(r, r.length * 2);
				r[n * 4] = start;
				r[n * 4 + 1] = row;
				r[n * 4 + 2] = col - start;
				r[n * 4 + 3] = a == ChunkAges.OLD ? C_OLD : a == ChunkAges.NEW ? C_NEW : C_GUESS;
				n++;
			}
		}
		runs = r;
		runCount = n;
	}

	private void drawMap(Painter p) {
		int x0 = view.vx, y0 = view.vy, x1 = view.vx + view.vw, y1 = view.vy + view.vh;
		p.fill(x0, y0, x1, y1, BG);
		if (!Config.INSTANCE.detectNewChunks) return;
		ensureGrid();
		int step = gStep;
		for (int i = 0; i < runCount; i++) {
			int col = runs[i * 4], row = runs[i * 4 + 1], len = runs[i * 4 + 2];
			int sy0 = (int) Math.floor(view.screenY((double) (gz0 + row) * step)), sy1 = (int) Math.floor(view.screenY((double) (gz0 + row + 1) * step));
			if (sy1 <= y0 || sy0 >= y1) continue;
			int sx0 = (int) Math.floor(view.screenX((double) (gx0 + col) * step)), sx1 = (int) Math.floor(view.screenX((double) (gx0 + col + len) * step));
			if (sx1 <= x0 || sx0 >= x1) continue;
			p.fill(Math.max(x0, sx0), Math.max(y0, sy0), Math.min(x1, sx1), Math.min(y1, sy1), runs[i * 4 + 3]);
		}
		// faint lines every 32 chunks (512 blocks, a region file), when they are far enough apart to help
		double spacing = 32 * view.ppc();
		if (spacing >= 24) {
			long first = (long) Math.floor(view.chunkX(x0) / 32) * 32;
			for (long c = first; view.screenX(c) < x1; c += 32) {
				int sx = (int) Math.floor(view.screenX(c));
				if (sx >= x0) p.fill(sx, y0, sx + 1, y1, GRID);
			}
			first = (long) Math.floor(view.chunkZ(y0) / 32) * 32;
			for (long c = first; view.screenY(c) < y1; c += 32) {
				int sy = (int) Math.floor(view.screenY(c));
				if (sy >= y0) p.fill(x0, sy, x1, sy + 1, GRID);
			}
		}
	}

	// ---- markers -------------------------------------------------------------------------------------------------

	private double sx(double blockX) {
		return view.screenX(blockX / 16.0);
	}

	private double sy(double blockZ) {
		return view.screenY(blockZ / 16.0);
	}

	private void collectMarks(Minecraft mc) {
		long nowMs = System.currentTimeMillis();
		if (nowMs - marksAt < 250) return;
		marksAt = nowMs;
		marks.clear();
		Config cfg = Config.INSTANCE;
		Tracker t = Tracker.INSTANCE;
		String dim = t.dimension();
		long win = timeWindow(timeT); // the time-range slider's window (0 = everything)
		if (cfg.fmAreas) {
			for (Tracker.Cluster c : t.naturalAreas) {
				marks.add(new Mark("Natural area", c.label + " " + c.confidence + "%", (int) Math.floor(c.x), (int) Math.floor(c.z), c.x, c.z, c.confidence, (int) Math.floor(c.y)));
			}
			for (Tracker.Cluster c : t.clusters) {
				marks.add(new Mark("Area", c.label + " " + c.confidence + "%", (int) Math.floor(c.x), (int) Math.floor(c.z), c.x, c.z, c.confidence, (int) Math.floor(c.y)));
			}
		}
		if (cfg.fmRemembered) {
			for (AreaMemory.Area a : AreaMemory.INSTANCE.all()) {
				if (!dim.equals(a.dim)) continue;
				marks.add(new Mark(a.starred ? "Remembered (starred)" : "Remembered", a.label + (a.visited ? " [visited]" : ""), a.x, a.z, a.x + 0.5, a.z + 0.5, 0, a.y));
			}
		}
		if (cfg.fmBanners) {
			for (Tracker.MapBanner b : t.mapBanners()) {
				if (!dim.equals(b.dim())) continue;
				marks.add(new Mark("Map banner", (b.name() != null ? "\"" + b.name() + "\"" : "(unnamed)") + " ±" + b.error(), b.x(), b.z(), b.x() + 0.5, b.z() + 0.5));
			}
		}
		if (cfg.fmEvents) {
			for (Tracker.WorldEvent e : t.worldEvents()) {
				if (e.maybeHidden() || (e.dim() != null && !dim.equals(e.dim()))) continue;
				if (win > 0 && nowMs - e.time() > win) continue;
				marks.add(new Mark("World event", e.what(), e.pos().getX(), e.pos().getZ(), e.pos().getX() + 0.5, e.pos().getZ() + 0.5, 0, e.pos().getY()));
			}
		}
		if (cfg.fmPlayers) {
			long now = System.currentTimeMillis();
			for (Sightings.Sighting s : Sightings.INSTANCE.all(dim)) {
				if (win > 0 && now - s.time() > win) continue;
				marks.add(new Mark("Player seen", s.name() + " " + ago(now - s.time()), s.pos().getX(), s.pos().getZ(), s.pos().getX() + 0.5, s.pos().getZ() + 0.5, 0, s.pos().getY()));
			}
		}
		if (cfg.fmPlacements) {
			for (Tracker.Placement pl : t.recentPlacements()) {
				if (win > 0 && nowMs - pl.time() > win) continue;
				String what = Util.pretty(pl.type()) + (pl.removed() ? " §7(removed)" : "");
				marks.add(new Mark("Placement", what + (pl.exact() ? "" : " §7(guess)") + " §7by " + pl.placer() + " " + ago(nowMs - pl.time()), pl.pos().getX(), pl.pos().getZ(), pl.pos().getX() + 0.5, pl.pos().getZ() + 0.5, 0, pl.pos().getY()));
			}
		}
		if (cfg.fmLogouts) {
			for (EntityScanner.LogoutSpot s : t.entities.logoutSpots()) {
				if (win > 0 && nowMs - s.time() > win) continue;
				marks.add(new Mark("Logout spot", s.name() + " " + ago(nowMs - s.time()), s.pos().getX(), s.pos().getZ(), s.pos().getX() + 0.5, s.pos().getZ() + 0.5, 0, s.pos().getY()));
			}
		}
		if (cfg.fmLinks) {
			for (Tracker.Link l : t.links()) {
				marks.add(new Mark("Nether link", l.label(), (int) Math.floor(l.x()), (int) Math.floor(l.z()), l.x(), l.z()));
			}
		}
		LocalPlayer p = mc.player;
		if (p != null) {
			Tracker.Target tg = t.target(p);
			if (tg != null) marks.add(new Mark("Arrow target", tg.label(), tg.pos().getX(), tg.pos().getZ(), tg.pos().getX() + 0.5, tg.pos().getZ() + 0.5, 0, tg.pos().getY()));
		}
	}

	private static String ago(long ms) {
		long s = ms / 1000;
		return s < 90 ? s + "s ago" : s < 5400 ? (s / 60) + " min ago" : (s / 3600) + " h ago";
	}

	private boolean inView(double x, double y) {
		return view.contains(x, y);
	}

	private void drawMarks(Painter p, Minecraft mc) {
		Config cfg = Config.INSTANCE;
		Tracker t = Tracker.INSTANCE;
		LocalPlayer player = mc.player;

		// the old-chunk trail near you: a line along it (or a box around a patch) and a ring at the end to head for
		if (cfg.fmTrail && player != null) {
			ChunkAges.Trail tr = t.oldChunkTrail(player);
			if (tr != null) {
				double ax = view.screenX(tr.ax() + 0.5), az = view.screenY(tr.az() + 0.5), bx = view.screenX(tr.bx() + 0.5), bz = view.screenY(tr.bz() + 0.5);
				if (tr.line()) line(p, ax, az, bx, bz, C_TRAIL);
				else outline(p, Math.min(ax, bx) - 2, Math.min(az, bz) - 2, Math.abs(bx - ax) + 4, Math.abs(bz - az) + 4, C_TRAIL);
				double tx = view.screenX(tr.targetX() + 0.5), tz = view.screenY(tr.targetZ() + 0.5);
				outline(p, tx - 4, tz - 4, 8, 8, C_TRAIL);
			}
		}

		// faint arrows along each player's recent path: their consecutive sightings
		long win = timeWindow(timeT);
		long now = System.currentTimeMillis();
		if (cfg.fmPlayers) {
			for (List<Sightings.Sighting> trail : Sightings.INSTANCE.trails(t.dimension())) {
				Sightings.Sighting prev = null;
				for (Sightings.Sighting s : trail) {
					if (win > 0 && now - s.time() > win) continue;
					if (prev != null) arrow(p, sx(prev.pos().getX() + 0.5), sy(prev.pos().getZ() + 0.5), sx(s.pos().getX() + 0.5), sy(s.pos().getZ() + 0.5), C_ARROW);
					prev = s;
				}
			}
		}

		for (Mark m : marks) {
			double msx = sx(m.wx()), msy = sy(m.wz());
			if (!inView(msx, msy)) continue;
			int x = (int) Math.round(msx), y = (int) Math.round(msy);
			switch (m.kind()) {
				case "Area", "Natural area" -> {
					int col = m.kind().equals("Natural area") ? 0xFF909090 : strengthColour(m.value());
					square(p, x - 3, y - 3, 6, 0xFF000000);
					square(p, x - 2, y - 2, 4, col);
				}
				case "Remembered" -> outline(p, x - 4, y - 4, 8, 8, C_REMEMBERED);
				case "Remembered (starred)" -> {
					outline(p, x - 4, y - 4, 8, 8, C_STARRED);
					square(p, x - 1, y - 1, 2, C_STARRED);
				}
				case "Map banner" -> diamond(p, x, y, 4, C_BANNER, true);
				case "World event" -> {
					line(p, x - 4, y - 4, x + 4, y + 4, C_EVENT);
					line(p, x - 4, y + 4, x + 4, y - 4, C_EVENT);
				}
				case "Player seen" -> {
					square(p, x - 2, y - 2, 4, C_PLAYER);
					String who = m.name().split(" ")[0];
					if (view.ppc() >= 4 && x + 4 + mc.font.width(who) < view.vx + view.vw && y - 4 > view.vy && y + 5 < view.vy + view.vh) {
						p.text(mc.font, who, x + 4, y - 4, C_PLAYER, true);
					}
				}
				case "Placement" -> square(p, x - 2, y - 2, 4, C_PLACEMENT);
				case "Logout spot" -> {
					outline(p, x - 3, y - 3, 6, 6, C_LOGOUT);
					square(p, x - 1, y - 1, 2, C_LOGOUT);
				}
				case "Nether link" -> diamond(p, x, y, 4, C_LINK, false);
				case "Arrow target" -> outline(p, x - 5, y - 5, 10, 10, C_TARGET);
				default -> square(p, x - 1, y - 1, 2, 0xFFFFFFFF);
			}
		}

		// you: an arrow pointing the way you face
		if (player != null) {
			double px = sx(player.getX()), py = sy(player.getZ());
			if (inView(px, py)) {
				double yaw = Math.toRadians(player.getYRot());
				double fx = -Math.sin(yaw), fz = Math.cos(yaw); // Minecraft: yaw 0 faces south (+z)
				double tipX = px + fx * 7, tipY = py + fz * 7;
				line(p, px - fx * 4, py - fz * 4, tipX, tipY, 0xFFFFFFFF);
				for (int side = -1; side <= 1; side += 2) {
					double a = yaw + side * Math.toRadians(150);
					line(p, tipX, tipY, tipX + (-Math.sin(a)) * 5, tipY + Math.cos(a) * 5, 0xFFFFFFFF);
				}
				square(p, (int) px - 1, (int) py - 1, 2, 0xFF000000);
			}
		}

		if (selected != null) {
			double x = sx(selected.wx()), y = sy(selected.wz());
			if (inView(x, y)) outline(p, x - 6, y - 6, 12, 12, 0xFFFFFF55);
		}
	}

	/** Yellow for a weak area through orange to red for a sure one (40% and below yellow, 100% red). */
	static int strengthColour(int confidence) {
		double t = Math.max(0, Math.min(1, (confidence - 40) / 60.0));
		int green = (int) Math.round(0xE0 - t * (0xE0 - 0x40));
		return 0xFF000000 | (0xFF << 16) | (green << 8) | 0x40;
	}

	// ---- panel, legend, bar, tooltip ---------------------------------------------------------------------------

	private void drawPanelAndBar(GuiGraphicsExtractor g, Minecraft mc, int mouseX, int mouseY) {
		Font font = mc.font;
		Tracker t = Tracker.INSTANCE;
		String dim = t.dimension().replace("minecraft:", "").replace("the_", "");
		g.text(font, "§l§bChunk Map", 6, 7, 0xFFFFFFFF, true);
		if (!dim.isEmpty()) {
			String dimTag = clipTo(font, dim, PANEL_W - 76);
			g.text(font, dimTag, PANEL_W - 7 - font.width(dimTag), 7, LABEL_DIM, false);
		}
		g.fill(5, 20, PANEL_W - 6, 21, BORDER);

		boolean compact = compactSidebar();
		if (!compact || legendTab) {
			int lTop = legendTop();
			if (!compact) {
				g.fill(5, lTop - 14, PANEL_W - 6, lTop - 13, BORDER);
				g.text(font, "LEGEND", 6, lTop - 10, LABEL_DIM, false);
			}
			int vis = legendVisibleRows();
			int maxScr = maxLegendScroll();
			legendScroll = Math.max(0, Math.min(legendScroll, maxScr));
			int textMax = PANEL_W - (maxScr > 0 ? 27 : 22);
			int y = lTop;
			int end = Math.min(LEGEND_ITEMS.length, legendScroll + vis);
			for (int i = legendScroll; i < end; i++) {
				drawLegendRow(g, font, y, LEGEND_ITEMS[i], textMax);
				y += LEGEND_ROW;
			}
			if (maxScr > 0) {
				int trackX = PANEL_W - 5;
				int trackH = Math.max(16, vis * LEGEND_ROW);
				g.fill(trackX, lTop, trackX + 3, lTop + trackH, SCROLL_TRACK);
				int thumbH = Math.max(14, trackH * vis / Math.max(1, LEGEND_ITEMS.length));
				int thumbY = lTop + (trackH - thumbH) * legendScroll / maxScr;
				g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, SCROLL_THUMB);
			}
		}

		// Compact top-right map overlay pill: cursor world coordinates + North indicator
		if (view.vw > 120) {
			String pill;
			if (view.contains(mouseX, mouseY)) {
				int bx = (int) Math.floor(view.chunkX(mouseX) * 16);
				int bz = (int) Math.floor(view.chunkZ(mouseY) * 16);
				pill = "§fX " + bx + "  Z " + bz + "  §8|  §7Shift+drag: ruler  §bN ^";
			} else {
				pill = "§7Drag: pan  ·  Scroll: zoom  ·  Shift+drag: ruler  §bN ^";
			}
			int maxPillW = Math.max(60, view.vw - 16);
			pill = clipTo(font, pill, maxPillW);
			int pw = font.width(pill) + 10;
			int px0 = view.vx + view.vw - pw - 6;
			int py0 = view.vy + 6;
			g.fill(px0, py0, px0 + pw, py0 + 14, 0xCC0C1014);
			frame(g, px0, py0, pw, 14, BORDER);
			g.text(font, pill, px0 + 5, py0 + 3, 0xFFFFFFFF, false);
		}

		int ty = by() + 6; // the bottom row's text baseline
		int ty2 = rSel() + 6; // the selection's name, two rows up
		int zx = PANEL_W + 6 + 92 + 46;
		int zoomRight = narrow() ? this.width - 6 - 126 : zx + 128;
		int zoomMax = Math.max(0, zoomRight - zx - 4);
		if (zoomMax > 12) g.text(font, clipTo(font, "§7" + view.zoomLabel() + (gStep > view.step() ? " §e(simplified)" : ""), zoomMax), zx, ty, 0xFFFFFFFF, false);

		if (showTimeSlider()) {
			int x0 = sliderX0(), x1 = x0 + SLIDER_W;
			int sy = r1();
			g.text(font, "§7Time: §f" + timeLabel(timeT), PANEL_W + 118, sy + 6, 0xFFFFFFFF, false);
			g.fill(x0, sy + 8, x1, sy + 12, TRACK_BG);
			int fillEnd = (int) Math.round(x0 + timeT * SLIDER_W);
			if (fillEnd > x0) g.fill(x0, sy + 8, fillEnd, sy + 12, ACCENT);
			frame(g, x0, sy + 8, SLIDER_W, 4, BORDER);
			int kx = fillEnd - 2;
			g.fill(kx - 1, sy + 4, kx + 6, sy + 16, BORDER);
			g.fill(kx, sy + 5, kx + 5, sy + 15, 0xFFE8F0F8);
		}
		if (selected != null) {
			String info = "§e" + selected.name() + " §7(" + selected.x() + ", " + selected.z() + ")";
			int infoX = PANEL_W + 8;
			int infoMax = this.width - 6 - 150 - infoX - 4;
			if (infoMax > 30) g.text(font, clipTo(font, info, infoMax), infoX, ty2, 0xFFFFFFFF, false);
		}
		if (!Config.INSTANCE.detectNewChunks) {
			String off = "§eChunk tracing is off (tool newchunks), so there are no ages to show";
			g.text(font, off, view.vx + view.vw / 2 - font.width(off) / 2, view.vy + 24, 0xFFFFFFFF, true);
		} else if (t.ages.size() == 0) {
			String none = "§7No chunk ages yet in this dimension: fly around and they fill in";
			g.text(font, none, view.vx + view.vw / 2 - font.width(none) / 2, view.vy + 24, 0xFFFFFFFF, true);
		}
	}

	private void drawLegendRow(GuiGraphicsExtractor g, Font font, int y, LegendItem item, int textMax) {
		int sx = 6, sy = y + 1;
		switch (item.shape()) {
			case SHAPE_FRAMED -> {
				g.fill(sx, sy, sx + 7, sy + 7, item.colour());
				frame(g, sx, sy, 7, 7, 0x80FFFFFF);
			}
			case SHAPE_GRADIENT -> {
				g.fill(sx, sy, sx + 4, sy + 7, strengthColour(40));
				g.fill(sx + 4, sy, sx + 7, sy + 7, strengthColour(100));
			}
			case SHAPE_OUTLINE -> frame(g, sx, sy, 7, 7, item.colour());
			case SHAPE_DIAMOND -> {
				g.fill(sx + 3, sy, sx + 4, sy + 7, item.colour());
				g.fill(sx + 2, sy + 1, sx + 5, sy + 6, item.colour());
				g.fill(sx + 1, sy + 2, sx + 6, sy + 5, item.colour());
				g.fill(sx, sy + 3, sx + 7, sy + 4, item.colour());
			}
			case SHAPE_X -> {
				for (int i = 0; i < 7; i++) {
					g.fill(sx + i, sy + i, sx + i + 1, sy + i + 1, item.colour());
					g.fill(sx + 6 - i, sy + i, sx + 7 - i, sy + i + 1, item.colour());
				}
			}
			case SHAPE_DOT -> g.fill(sx + 1, sy + 1, sx + 6, sy + 6, item.colour());
			default -> g.fill(sx, sy, sx + 7, sy + 7, item.colour());
		}
		g.text(font, clipTo(font, item.label(), textMax), 17, y + 1, LEGEND_TEXT, false);
	}

	private static String clipTo(Font font, String s, int maxWidth) {
		if (font.width(s) <= maxWidth) return s;
		String t = s;
		while (t.length() > 1 && font.width(t + "...") > maxWidth) t = t.substring(0, t.length() - 1);
		if (t.endsWith("§")) t = t.substring(0, t.length() - 1); // never cut a colour code in half
		return t + "...";
	}

	/**
	 * A compact tooltip, always to the right of the cursor: the chunk and its age on one line, one short line per
	 * structure, then what is marked there. Lines are shortened to fit; only with less than 80 pixels of room on the
	 * right (the cursor at the screen's edge) does it go to the left.
	 */
	private void tooltip(GuiGraphicsExtractor g, Font font, int mx, int my) {
		int cx = (int) Math.floor(view.chunkX(mx)), cz = (int) Math.floor(view.chunkZ(my));
		List<String> lines = new ArrayList<>();
		int step = gStep > 0 ? gStep : view.step();
		byte age;
		if (step == 1) {
			age = Tracker.INSTANCE.ages.get(cx, cz);
		} else {
			int col = Math.floorDiv(cx, step) - gx0, row = Math.floorDiv(cz, step) - gz0;
			age = col >= 0 && row >= 0 && col < gw && row < gh && grid.length == gw * gh ? grid[row * gw + col] : ChunkAges.UNKNOWN;
		}
		String a = age == ChunkAges.OLD ? "§6old" : age == ChunkAges.NEW ? "§9new" : age == ChunkAges.NEW_GUESS ? "§9probably new" : "§8not judged";
		lines.add("§fChunk " + cx + ", " + cz + " §8(x " + cx * 16 + " z " + cz * 16 + ") §7· " + (step == 1 ? "" : "§7mostly ") + a);
		if (Config.INSTANCE.fmStructures) lines.addAll(structureLines(cx, cz));
		int near = 0;
		for (Mark m : marks) {
			double ex = sx(m.wx()) - mx, ey = sy(m.wz()) - my, d = ex * ex + ey * ey;
			if (d > 7 * 7) continue;
			if (near < 4) lines.add("§e" + m.kind() + " §f" + m.name());
			near++;
		}
		if (near > 4) lines.add("§7+" + (near - 4) + " more here");

		int x = mx + 10, y = my + 8;
		int room = this.width - x - 6;
		boolean left = room < 80;
		int maxW = left ? Math.max(60, mx - 16) : room;
		int w = 0;
		for (int i = 0; i < lines.size(); i++) {
			String l = clipTo(font, lines.get(i), maxW);
			lines.set(i, l);
			w = Math.max(w, font.width(l));
		}
		if (left) x = mx - w - 10;
		int h = lines.size() * 10 + 4;
		if (rulerDown) {
			if (rulerBoxTop >= my) y = rulerBoxBottom + 8;
			if (y + h > this.height - barH()) y = Math.max(6, rulerBoxTop - h - 4);
		} else if (y + h > this.height - barH()) {
			y = Math.max(2, my - h - 4);
		}
		g.fill(x - 4, y - 4, x + w + 4, y + h, 0xEE0C1014);
		frame(g, x - 4, y - 4, w + 8, h + 4, BORDER);
		for (int i = 0; i < lines.size(); i++) g.text(font, lines.get(i), x, y + i * 10, 0xFFFFFFFF, false);
	}

	// ---- structures layer ----------------------------------------------------------------------------------------
	// Which chunks the mod counts as each natural structure right now (built from the loaded chunks around you, like the
	// structure filter itself): recognised ones outlined and tinted in their colour, groups of structure blocks that did
	// not prove anything outlined faintly, and chunks a chain stopped at because players built there marked with a red X.

	/** One structure's shape in chunk units: tint runs (cx, cz, length), outline edges (x0, z0, x1, z1), label spot. */
	private record Shape(StructureZones.Zone zone, int colour, int[] tint, int[] edges, double labelX, double labelZ) {}

	private StructureZones shapesFor;
	private List<Shape> shapes = List.of();

	/** Colour per structure kind (unknown kinds white). */
	static int structureColour(String group) {
		return switch (group == null ? "" : group) {
			case "mineshaft" -> 0xFFE8C878;
			case "village" -> 0xFF60E060;
			case "trial chamber" -> 0xFF40D8C8;
			case "ancient city" -> 0xFF8090FF;
			case "stronghold" -> 0xFFC8C8C8;
			case "nether fortress" -> 0xFFFF6060;
			case "bastion" -> 0xFFB0A090;
			case "end city" -> 0xFFE090FF;
			case "ocean monument" -> 0xFF40C0FF;
			case "woodland mansion" -> 0xFFB07850;
			case "pillager outpost" -> 0xFF909070;
			case "dungeon", "jungle temple", "ruins", "ruined portal", "nether ruined portal" -> 0xFFD0B060;
			case "abandoned camp" -> 0xFFE0A0A0;
			case "igloo", "witch hut", "shipwreck" -> 0xFFA0C0D0;
			default -> 0xFFFFFFFF;
		};
	}

	private List<Shape> shapes() {
		StructureZones zs = Tracker.INSTANCE.zones;
		if (zs == shapesFor) return shapes;
		List<Shape> out = new ArrayList<>();
		for (StructureZones.Zone z : zs.all()) {
			if (z.blocked || z.columns().isEmpty()) continue;
			ZoneShape sh = ZoneShape.of(z.columns());
			out.add(new Shape(z, structureColour(z.group), sh.tint, sh.edges, sh.midX, sh.midZ));
		}
		// recognised structures drawn last, so they are on top of faint unproven groups
		out.sort((a, b) -> Boolean.compare(a.zone().proven, b.zone().proven));
		shapes = out;
		shapesFor = zs;
		return out;
	}

	private void drawStructures(Painter p, Minecraft mc) {
		double ppc = view.ppc();
		List<Shape> labelled = new ArrayList<>();
		for (Shape s : shapes()) {
			boolean proven = s.zone().proven;
			if (!proven && ppc < 2) continue; // faint groups only when zoomed in enough to tell them apart
			int line = proven ? s.colour() : (s.colour() & 0x00FFFFFF) | 0x60000000;
			if (proven) {
				int tint = (s.colour() & 0x00FFFFFF) | 0x30000000;
				int[] t = s.tint();
				for (int i = 0; i < t.length; i += 3) {
					int x0 = (int) Math.floor(view.screenX(t[i])), x1 = (int) Math.floor(view.screenX(t[i] + t[i + 2]));
					int y0 = (int) Math.floor(view.screenY(t[i + 1])), y1 = (int) Math.floor(view.screenY(t[i + 1] + 1));
					fillClip(p, x0, y0, Math.max(x1, x0 + 1), Math.max(y1, y0 + 1), tint);
				}
			}
			int[] e = s.edges();
			for (int i = 0; i < e.length; i += 4) {
				int x0 = (int) Math.floor(view.screenX(e[i])), y0 = (int) Math.floor(view.screenY(e[i + 1]));
				int x1 = (int) Math.floor(view.screenX(e[i + 2])), y1 = (int) Math.floor(view.screenY(e[i + 3]));
				fillClip(p, Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1) + 1, Math.max(y0, y1) + 1, line);
			}
			if (proven) labelled.add(s);
		}
		// names last, biggest structures first, and never on top of each other (a dungeon inside a mineshaft
		// used to print "dungeonmineshaft"); the tooltip still lists everything at a spot
		labelled.sort((a, b) -> Double.compare(b.zone().units, a.zone().units));
		List<int[]> taken = new ArrayList<>();
		for (Shape s : labelled) {
			String name = s.zone().group;
			int w = mc.font.width(name);
			int lx = (int) view.screenX(s.labelX()) - w / 2, ly = (int) view.screenY(s.labelZ()) - 4;
			if (lx < view.vx || ly < view.vy || lx + w >= view.vx + view.vw || ly + 9 >= view.vy + view.vh) continue;
			boolean clash = false;
			for (int[] r : taken) {
				if (lx < r[2] + 2 && lx + w + 2 > r[0] && ly < r[3] + 1 && ly + 10 > r[1]) {
					clash = true;
					break;
				}
			}
			if (clash) continue;
			taken.add(new int[] {lx, ly, lx + w, ly + 9});
			p.text(mc.font, name, lx, ly, s.colour(), true);
		}
		// chunks a chain stopped at: players built there
		if (ppc >= 2) {
			for (java.util.Map.Entry<Long, String> k : Tracker.INSTANCE.zones.keptOut().entrySet()) {
				int cx = StructureZones.keyX(k.getKey()), cz = StructureZones.keyZ(k.getKey());
				double mx = view.screenX(cx + 0.5), my = view.screenY(cz + 0.5);
				if (!view.contains(mx, my)) continue;
				int r = (int) Math.max(2, Math.min(5, ppc / 3));
				line(p, mx - r, my - r, mx + r, my + r, C_KEPT_OUT);
				line(p, mx - r, my + r, mx + r, my - r, C_KEPT_OUT);
			}
		}
	}

	/** Tooltip lines about the structures at this chunk. */
	private List<String> structureLines(int cx, int cz) {
		List<String> out = new ArrayList<>();
		long key = StructureZones.key(cx, cz);
		List<Shape> all = shapes();
		// shapes() puts proven structures last so they draw on top; walk backwards so proven structures win the 2-line cap
		for (int i = all.size() - 1; i >= 0; i--) {
			StructureZones.Zone z = all.get(i).zone();
			if (!z.columns().contains(key)) continue;
			String group = z.group == null ? "" : z.group;
			String name = group.isEmpty() ? "?" : Character.toUpperCase(group.charAt(0)) + group.substring(1);
			String size = z.columns().size() + " ch · y " + z.minY + ".." + z.maxY;
			if (z.proven) {
				out.add("§a" + name + " §7· " + (z.template ? "shape matches" : z.seed > 0 ? "placed by seed" : "recognised") + " · " + size + " · ev " + Math.round(z.units) + "/" + Math.round(z.anchored));
			} else {
				String why = z.seed < 0 ? "the seed has none here" : z.strong ? "too little" : z.anchored <= 0 ? "planks/paths only" : "too little";
				out.add("§7" + name + " blocks · not a structure: " + why + " · " + z.columns().size() + " ch");
			}
			if (out.size() >= 2) break;
		}
		for (String piece : Tracker.INSTANCE.templates.namesIn(cx, cz)) {
			if (out.size() >= 3) break;
			int slash = piece.indexOf('/');
			String shortName = slash > 0 ? piece.substring(0, slash) : piece;
			int lastSlash = piece.lastIndexOf('/');
			out.add("§b" + piece.substring(lastSlash + 1).replace('_', ' ') + " §7(shape matches " + shortName.replace('_', ' ') + ")");
		}
		String kept = Tracker.INSTANCE.zones.keptOut().get(key);
		if (kept != null) out.add("§cKept out of " + kept + " §7(players built here)");
		return out;
	}

	// ---- primitives (fills only) ---------------------------------------------------------------------------------

	/** A fill clipped to the map, so markers at its edge never cover the panel or the buttons. */
	private void fillClip(Painter p, int x0, int y0, int x1, int y1, int colour) {
		int cx0 = Math.max(x0, view.vx), cy0 = Math.max(y0, view.vy);
		int cx1 = Math.min(x1, view.vx + view.vw), cy1 = Math.min(y1, view.vy + view.vh);
		if (cx0 < cx1 && cy0 < cy1) p.fill(cx0, cy0, cx1, cy1, colour);
	}

	private void square(Painter p, int x, int y, int size, int colour) {
		fillClip(p, x, y, x + size, y + size, colour);
	}

	private void outline(Painter p, double xd, double yd, double wd, double hd, int colour) {
		int x = (int) Math.round(xd), y = (int) Math.round(yd), w = (int) Math.round(wd), h = (int) Math.round(hd);
		fillClip(p, x, y, x + w, y + 1, colour);
		fillClip(p, x, y + h - 1, x + w, y + h, colour);
		fillClip(p, x, y, x + 1, y + h, colour);
		fillClip(p, x + w - 1, y, x + w, y + h, colour);
	}

	/** An outline drawn anywhere (legend, tooltip): not clipped to the map. */
	private static void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, int colour) {
		g.fill(x, y, x + w, y + 1, colour);
		g.fill(x, y + h - 1, x + w, y + h, colour);
		g.fill(x, y, x + 1, y + h, colour);
		g.fill(x + w - 1, y, x + w, y + h, colour);
	}

	private void diamond(Painter p, int cx, int cy, int r, int colour, boolean filled) {
		for (int dy = -r; dy <= r; dy++) {
			int half = r - Math.abs(dy);
			if (filled) fillClip(p, cx - half, cy + dy, cx + half + 1, cy + dy + 1, colour);
			else {
				fillClip(p, cx - half, cy + dy, cx - half + 1, cy + dy + 1, colour);
				fillClip(p, cx + half, cy + dy, cx + half + 1, cy + dy + 1, colour);
			}
		}
	}

	/** A 1-pixel line, clipped to the map viewport first so the step count covers the visible part only. */
	private void line(Painter p, double x0, double y0, double x1, double y1, int colour) {
		double dx = x1 - x0, dy = y1 - y0;
		double xMin = view.vx, xMax = view.vx + view.vw, yMin = view.vy, yMax = view.vy + view.vh;
		double t0 = 0.0, t1 = 1.0;
		if (Math.abs(dx) < 1e-9) {
			if (x0 < xMin || x0 > xMax) return;
		} else {
			double tA = (xMin - x0) / dx, tB = (xMax - x0) / dx;
			if (tA > tB) {
				double tmp = tA; tA = tB; tB = tmp;
			}
			t0 = Math.max(t0, tA);
			t1 = Math.min(t1, tB);
		}
		if (Math.abs(dy) < 1e-9) {
			if (y0 < yMin || y0 > yMax) return;
		} else {
			double tA = (yMin - y0) / dy, tB = (yMax - y0) / dy;
			if (tA > tB) {
				double tmp = tA; tA = tB; tB = tmp;
			}
			t0 = Math.max(t0, tA);
			t1 = Math.min(t1, tB);
		}
		if (t0 >= t1) return;
		double cx0 = x0 + dx * t0, cy0 = y0 + dy * t0, cx1 = x0 + dx * t1, cy1 = y0 + dy * t1;
		dx = cx1 - cx0;
		dy = cy1 - cy0;
		int steps = (int) Math.min(2000, Math.max(Math.abs(dx), Math.abs(dy)));
		if (steps == 0) steps = 1;
		int lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE;
		for (int i = 0; i <= steps; i++) {
			double x = cx0 + dx * i / steps, y = cy0 + dy * i / steps;
			if (!view.contains(x, y)) continue;
			int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
			if (ix == lastX && iy == lastY) continue;
			p.fill(ix, iy, ix + 1, iy + 1, colour);
			lastX = ix;
			lastY = iy;
		}
	}

	/** A faint line with a small arrow head at its end: one step of a player's path between two sightings. */
	private void arrow(Painter p, double x0, double y0, double x1, double y1, int colour) {
		double dx = x1 - x0, dy = y1 - y0;
		double len = Math.hypot(dx, dy);
		if (len < 4) return;
		double ux = dx / len, uy = dy / len;
		double head = Math.min(5, len / 3);
		line(p, x0, y0, x1 - ux * head, y1 - uy * head, colour);
		double a = Math.atan2(uy, ux);
		for (int side = -1; side <= 1; side += 2) {
			double b = a + side * Math.toRadians(150);
			line(p, x1, y1, x1 + Math.cos(b) * head, y1 + Math.sin(b) * head, colour);
		}
	}

	// ---- Painter: the map is drawn through this, into the GUI or into a NativeImage for PNG export ---------------

	/** What the map is drawn into: the on-screen GUI, or a NativeImage being saved as a PNG. */
	private interface Painter {
		void fill(int x0, int y0, int x1, int y1, int colour);

		void text(Font font, String s, int x, int y, int colour, boolean shadow);
	}

	/** Draws straight into the on-screen GUI. */
	private final class GuiPainter implements Painter {
		final GuiGraphicsExtractor g;

		GuiPainter(GuiGraphicsExtractor g) {
			this.g = g;
		}

		public void fill(int x0, int y0, int x1, int y1, int colour) {
			g.fill(x0, y0, x1, y1, colour);
		}

		public void text(Font font, String s, int x, int y, int colour, boolean shadow) {
			g.text(font, s, x, y, colour, shadow);
		}
	}

	/**
	 * Draws into a NativeImage for PNG export. The image is exactly the map's viewport, so fills are clipped to its
	 * bounds and text (screen-only labels) is skipped.
	 */
	private final class ImgPainter implements Painter {
		final NativeImage img;

		ImgPainter(NativeImage img) {
			this.img = img;
		}

		public void fill(int x0, int y0, int x1, int y1, int colour) {
			if (x1 <= x0 || y1 <= y0) return;
			int w = img.getWidth(), h = img.getHeight();
			int xa = Math.max(0, x0), ya = Math.max(0, y0);
			int xb = Math.min(w, x1), yb = Math.min(h, y1);
			if (xb > xa && yb > ya) img.fillRect(xa, ya, xb - xa, yb - ya, colour);
		}

		public void text(Font font, String s, int x, int y, int colour, boolean shadow) {
			// the PNG has no text labels
		}
	}
}
