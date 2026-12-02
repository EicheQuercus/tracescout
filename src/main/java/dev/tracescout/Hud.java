package dev.tracescout;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * HUD overlay. All Minecraft rendering calls live in this one class so that if the GUI rendering API
 * shifts again, this is the only file that needs touching.
 */
public final class Hud {
	private Hud() {}

	public static boolean inQuietZone(Minecraft mc) {
		if (mc.level == null || mc.player == null) return false;
		Config cfg = Config.INSTANCE;
		if (!cfg.quietZonesEnabled || cfg.quietZones.isEmpty()) return false;
		// the tracker already knows the dimension; building the key from the level every frame is wasted work
		String dim = Tracker.INSTANCE.dimension();
		if (dim.isEmpty()) dim = Util.dimKey(mc.level);
		for (Config.QuietZone z : cfg.quietZones) {
			if (!z.dimension.equals(dim)) continue;
			double dx = mc.player.getX() - z.x, dz = mc.player.getZ() - z.z;
			if (dx * dx + dz * dz <= (double) z.radius * z.radius) return true;
		}
		return false;
	}

	// ---- the three HUD boxes -------------------------------------------------------------------------------
	public static final int INFO = 0, COMPASS = 1, PERF = 2, MAP = 3, COUNT = 4;
	private static final String[] NAMES = {"Info", "Compass", "Performance", "Chunk map"};
	private static final int COMPASS_W = 220, COMPASS_H = 11;

	public static String name(int id) {
		return NAMES[id];
	}

	public static Config.HudBox box(int id) {
		Config c = Config.INSTANCE;
		return id == INFO ? c.hudInfo : id == COMPASS ? c.hudCompass : id == MAP ? c.hudMap : c.hudPerf;
	}

	/** Set by the HUD editor every frame it is open, so the normal HUD does not draw a second copy underneath it. */
	public static volatile long editorUntil = 0;

	// The text is rebuilt ten times a second instead of every frame; drawing it is all that happens in between.
	private static final long REBUILD_NS = 100_000_000L;
	private static final long PERF_REBUILD_NS = 250_000_000L;
	private static List<String> lines = new ArrayList<>();
	private static int textWidth = 0;
	/** Line index (into {@link #lines}) to the confidence of the area shown there, for the confidence badge. */
	private static final Map<Integer, Integer> lineConfidence = new HashMap<>();
	private static long builtAt = 0;
	private static List<String> perfLines = new ArrayList<>();
	private static int perfWidth = 0;
	private static long perfBuiltAt = 0;
	private static Tracker.Target arrowTarget = null;
	/** Field of view, read (by reflection) when the text is rebuilt rather than every frame. */
	private static double fovDeg = 70.0;

	// Per-box cached on-screen rectangle, recomputed only when one of its inputs changes (window size, the box's own
	// position/scale, its text size, or -- for PERF -- the map box it sits below) -- not every frame. See boundsOf.
	private static final int[][] boxBounds = new int[COUNT][];
	private static final int[] boxBoundsSw = new int[COUNT], boxBoundsSh = new int[COUNT];
	private static final int[] boxBoundsCw = new int[COUNT], boxBoundsCh = new int[COUNT];
	private static final double[] boxBoundsX = new double[COUNT], boxBoundsY = new double[COUNT], boxBoundsScale = new double[COUNT];
	private static final double[] boxBoundsActualScale = new double[COUNT];
	private static final boolean[] boxBoundsScalable = new boolean[COUNT];
	private static final double[] boxBoundsMapScale = new double[COUNT];
	private static final boolean[] boxBoundsMapOn = new boolean[COUNT];
	private static final int[] boxBoundsMapR = new int[COUNT], boxBoundsMapC = new int[COUNT];

	public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
		Perf.frame();
		long t0 = System.nanoTime();
		try {
			draw(g);
		} catch (RuntimeException e) {
			Perf.error("hud", e);
		}
		Perf.hudFrame(System.nanoTime() - t0);
	}

	private static void draw(GuiGraphicsExtractor g) {
		Minecraft mc = Minecraft.getInstance();
		Config cfg = Config.INSTANCE;
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null) {
			reset();
			return;
		}
		if (Perf.stealth || !cfg.detectionEnabled || !cfg.hudVisible) return;
		if (inQuietZone(mc)) return;
		long until = editorUntil;
		if (until != 0 && until - System.nanoTime() > 0) return; // the HUD editor is drawing its own copy

		Gfx.probe(g);
		refresh(mc, false);
		if (cfg.hudInfo.enabled) drawBox(g, mc, INFO);
		if (cfg.hudPerf.enabled) drawBox(g, mc, PERF);
		if (cfg.hudCompass.enabled) drawBox(g, mc, COMPASS);
		if (cfg.hudMap.enabled) drawBox(g, mc, MAP);
		if (cfg.screenMarker && arrowTarget != null) drawMarker(g, mc, player, arrowTarget, mc.font);
	}

	public static void reset() {
		lines = List.of();
		lineConfidence.clear();
		arrowTarget = null;
		builtAt = 0;
		mapRunCount = mapPatternCount = mapDotCount = deltaBoxCount = 0;
		mapTrail = false;
		mapBuiltAt = 0;
		mapBuiltAgesVersion = Integer.MIN_VALUE;
		mapBuiltRadius = mapBuiltCell = -1;
		mapBaseRev++;
		for (int i = 0; i < COUNT; i++) boxBounds[i] = null;
	}

	/** Rebuilds the cached text when it is due (or right now with force). */
	public static void refresh(Minecraft mc, boolean force) {
		Config cfg = Config.INSTANCE;
		Font font = mc.font;
		long now = System.nanoTime();
		if (force || lines.isEmpty() || now - builtAt > REBUILD_NS) {
			builtAt = now;
			fovDeg = Labels.fov(mc);
			if (mc.player != null && mc.level != null) {
				build(mc, mc.player, cfg);
			} else {
				lines = sampleInfo();
			}
			int w = 0;
			for (int i = 0; i < lines.size(); i++) {
				int lw = font.width(lines.get(i));
				if (cfg.hudConfidenceBadge && lineConfidence.containsKey(i)) lw += 3;
				w = Math.max(w, lw);
			}
			textWidth = w;
		}
		if (mc.player == null) {
			if (mapBuiltRadius != -1 || mapRunCount != 0 || mapPatternCount != 0) mapBaseRev++;
			mapRunCount = mapPatternCount = mapDotCount = deltaBoxCount = 0;
			mapTrail = false;
			mapBuiltAt = 0;
			mapBuiltAgesVersion = Integer.MIN_VALUE;
			mapBuiltRadius = mapBuiltCell = -1;
		} else {
			boolean mapSettingsChanged = mapBuiltRadius != cfg.mapRadius || mapBuiltCell != cfg.mapCell
				|| mapBuiltRound != cfg.mapRound || mapBuiltUnknownPattern != cfg.mapUnknownPattern
				|| mapBuiltNewChunks != cfg.detectNewChunks;
			if (cfg.hudMap.enabled && (force || mapBuiltAt == 0 || mapSettingsChanged || now - mapBuiltAt > REBUILD_NS)) {
				mapBuiltAt = now;
				buildMap(mc.player, cfg);
			}
		}
		if (force || perfLines.isEmpty() || now - perfBuiltAt > PERF_REBUILD_NS) {
			perfBuiltAt = now;
			buildPerf();
			int w = 0;
			for (String s : perfLines) w = Math.max(w, font.width(s));
			perfWidth = w;
		}
	}

	private static List<String> sampleInfo() {
		List<String> l = new ArrayList<>();
		l.add("\u00a7bTrace Scout");
		l.add("\u00a7fStrip mine \u00a77143m NE (120, 12, -80) \u00a7eBelow");
		l.add("\u00a7a> \u00a77[Nearest signal] \u00a7fStrip mine 143m \u00a7eY 12");
		return l;
	}

	private static void buildPerf() {
		Tracker t = Tracker.INSTANCE;
		List<String> out = new ArrayList<>();
		out.add("\u00a7bTrace Scout \u00a77performance");
		out.add("\u00a77FPS \u00a7f" + Perf.fps + " \u00a77| scan \u00a7f" + String.format(Locale.ROOT, "%.2f", Perf.msPerTick) + " ms \u00a77(x"
			+ String.format(Locale.ROOT, "%.2f", Perf.factor) + ")");
		out.add("\u00a77chunks/s \u00a7f" + Perf.chunksPerSecond + " \u00a77(deep " + Perf.deepPerSecond + ")  tracked \u00a7f"
			+ t.loadedChunkCount() + " \u00a77queued \u00a7f" + t.pendingScans());
		out.add("\u00a77signals \u00a7f" + t.signalCount() + " \u00a77(mobs " + t.entitySignalCount() + ")  areas \u00a7f" + t.clusters.size());
		out.add((Perf.errors > 0 ? "\u00a7c" : "\u00a77") + "errors " + Perf.errors);
		perfLines = out;
	}

	// ---- placement and drawing of one box ------------------------------------------------------------------

	/** Unscaled width and height of a box. */
	public static int[] baseSize(int id) {
		return switch (id) {
			case INFO -> new int[] {textWidth + 6, lines.size() * 10 + 4};
			case PERF -> new int[] {perfWidth + 6, perfLines.size() * 10 + 4};
			case MAP -> {
				int side = (2 * Config.INSTANCE.mapRadius + 1) * Config.INSTANCE.mapCell + 4;
				yield new int[] {side, side};
			}
			default -> new int[] {COMPASS_W, COMPASS_H};
		};
	}

	/** The scale a box is actually drawn at (1.0 if this version cannot scale, and never wider or taller than the screen). */
	public static double scaleOf(int id, int sw) {
		return scaleOf(id, sw, Minecraft.getInstance().getWindow().getGuiScaledHeight());
	}

	public static double scaleOf(int id, int sw, int sh) {
		if (!Gfx.scalable()) return 1.0;
		int[] s = baseSize(id);
		double v = box(id).scale;
		double max = Math.min((sw - 4.0) / Math.max(1, s[0]), (sh - 4.0) / Math.max(1, s[1]));
		return Math.max(0.5, Math.min(v, Math.max(0.5, max)));
	}

	/** On-screen rectangle {x, y, width, height} of a box, in GUI pixels, kept inside the screen. */
	public static int[] bounds(int id, int sw, int sh) {
		int[] s = baseSize(id);
		double sc = scaleOf(id, sw, sh);
		int w = (int) Math.round(s[0] * sc), h = (int) Math.round(s[1] * sc);
		Config.HudBox b = box(id);
		int x, y;
		if (b.x < 0) {
			x = id == INFO ? 6 : id == COMPASS ? sw / 2 - w / 2 : sw - w - 6;
		} else {
			x = (int) Math.round(b.x * sw);
		}
		if (b.y < 0) {
			y = id == COMPASS ? 3 : 6;
			if (id == PERF && box(MAP).enabled) {
				// the default PERF sits directly below the default MAP in the top-right corner
				y = (int) Math.round(baseSize(MAP)[1] * scaleOf(MAP, sw, sh)) + 12;
			}
		} else {
			y = (int) Math.round(b.y * sh);
		}
		x = Math.max(0, Math.min(Math.max(0, sw - w), x));
		y = Math.max(0, Math.min(Math.max(0, sh - h), y));
		return new int[] {x, y, w, h};
	}

	/**
	 * {@link #bounds} result cached per box. The rectangle only changes when the window resizes, the box's own
	 * position/scale changes (the editor drags it without bumping the config revision), its text size changes, or --
	 * for PERF -- the map box it sits below changes, so those are exactly the values compared here.
	 */
	private static int[] boundsOf(int id, int sw, int sh) {
		Config c = Config.INSTANCE;
		Config.HudBox b = box(id);
		int cw, ch; // baseSize(id) without allocating
		switch (id) {
			case INFO -> { cw = textWidth + 6; ch = lines.size() * 10 + 4; }
			case PERF -> { cw = perfWidth + 6; ch = perfLines.size() * 10 + 4; }
			case MAP -> { int side = (2 * c.mapRadius + 1) * c.mapCell + 4; cw = side; ch = side; }
			default -> { cw = COMPASS_W; ch = COMPASS_H; }
		}
		double mapScale = id == PERF ? box(MAP).scale : 0.0; // PERF's default spot sits below the map
		boolean mapOn = id == PERF ? box(MAP).enabled : false;
		int mapR = id == PERF ? c.mapRadius : 0, mapC = id == PERF ? c.mapCell : 0;
		boolean scalable = Gfx.scalable();
		int[] cached = boxBounds[id];
		if (cached != null && boxBoundsSw[id] == sw && boxBoundsSh[id] == sh
			&& boxBoundsCw[id] == cw && boxBoundsCh[id] == ch
			&& boxBoundsX[id] == b.x && boxBoundsY[id] == b.y && boxBoundsScale[id] == b.scale
			&& boxBoundsScalable[id] == scalable
			&& boxBoundsMapScale[id] == mapScale && boxBoundsMapOn[id] == mapOn
			&& boxBoundsMapR[id] == mapR && boxBoundsMapC[id] == mapC) {
			return cached;
		}
		cached = bounds(id, sw, sh);
		boxBounds[id] = cached;
		boxBoundsSw[id] = sw;
		boxBoundsSh[id] = sh;
		boxBoundsCw[id] = cw;
		boxBoundsCh[id] = ch;
		boxBoundsX[id] = b.x;
		boxBoundsY[id] = b.y;
		boxBoundsScale[id] = b.scale;
		boxBoundsActualScale[id] = scaleOf(id, sw, sh);
		boxBoundsScalable[id] = scalable;
		boxBoundsMapScale[id] = mapScale;
		boxBoundsMapOn[id] = mapOn;
		boxBoundsMapR[id] = mapR;
		boxBoundsMapC[id] = mapC;
		return cached;
	}

	public static void setPosition(int id, int px, int py, int sw, int sh) {
		Config.HudBox b = box(id);
		b.x = Math.max(0.0, Math.min(1.0, px / (double) Math.max(1, sw)));
		b.y = Math.max(0.0, Math.min(1.0, py / (double) Math.max(1, sh)));
	}

	private static int alpha(int opacityPercent) {
		return ((int) Math.round(opacityPercent * 2.55)) << 24;
	}

	/** Removes §-colour formatting without a regex. */
	private static String stripFormatting(String s) {
		StringBuilder sb = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char ch = s.charAt(i);
			if (ch == '§' && i + 1 < s.length()) {
				i++;
				continue;
			}
			sb.append(ch);
		}
		return sb.toString();
	}

	/** Draws one box where it belongs, at its size. Used by the HUD and by the editor's preview. */
	public static void drawBox(GuiGraphicsExtractor g, Minecraft mc, int id) {
		var win = mc.getWindow();
		int sw = win.getGuiScaledWidth(), sh = win.getGuiScaledHeight();
		if (sw <= 0 || sh <= 0) return;
		int[] bo = boundsOf(id, sw, sh);
		double sc = boxBoundsActualScale[id];
		Config.HudBox b = box(id);
		Font font = mc.font;
		boolean moved = Gfx.begin(g, bo[0], bo[1], sc);
		int ox = moved ? 0 : bo[0], oy = moved ? 0 : bo[1];
		try {
			switch (id) {
				case INFO -> drawText(g, font, lines, textWidth, ox, oy, b, true);
				case PERF -> drawText(g, font, perfLines, perfWidth, ox, oy, b, false);
				case MAP -> drawMap(g, ox, oy, b);
				default -> drawCompass(g, mc, mc.player, arrowTarget, font, ox, oy, b);
			}
		} finally {
			if (moved) Gfx.end(g);
		}
	}

	private static void drawText(GuiGraphicsExtractor g, Font font, List<String> list, int width, int ox, int oy, Config.HudBox b, boolean showBadges) {
		Config cfg = Config.INSTANCE;
		if (b.background) g.fill(ox, oy, ox + width + 6, oy + list.size() * 10 + 4, alpha(b.opacity));
		int yy = oy + 3;
		int idx = 0;
		for (String s : list) {
			Integer conf = showBadges && cfg.hudConfidenceBadge ? lineConfidence.get(idx) : null;
			int tx = ox + 3;
			if (conf != null) {
				g.fill(ox + 1, yy + 1, ox + 4, yy + 8, confidenceColour(conf));
				tx = ox + 6;
			}
			g.text(font, s, tx, yy, 0xFFFFFFFF, true);
			yy += 10;
			idx++;
		}
	}

	/** Green for a weak guess, through yellow and orange, to red for a sure area. */
	private static int confidenceColour(int confidence) {
		if (confidence < 55) return 0xFF55C06A;
		if (confidence < 75) return 0xFFE6D24A;
		if (confidence < 90) return 0xFFE08A3C;
		return 0xFFE05050;
	}

	private static void build(Minecraft mc, LocalPlayer player, Config cfg) {
		Tracker t = Tracker.INSTANCE;
		List<String> out = new ArrayList<>();
		lineConfidence.clear();
		boolean compact = cfg.hudCompact;
		out.add("\u00a7bTrace Scout" + (cfg.investigationMode ? " \u00a7e[Investigating]" : ""));

		arrowTarget = t.target(player);
		if (cfg.investigationMode && t.lockedCenter != null) {
			if (arrowTarget != null) out.add(describe(player, arrowTarget.pos(), arrowTarget.label()));
		} else {
			int shown = 0;
			int maxShown = compact ? 1 : Math.max(1, cfg.maxHudLines - 1);
			for (Tracker.Cluster c : t.clusters) {
				if (shown >= maxShown) break;
				out.add(describe(player, c.pos(), c.label + " \u00a77" + c.confidence + "%" + (compact ? "" : " (score " + Math.round(c.score) + ")")));
				lineConfidence.put(out.size() - 1, c.confidence);
				shown++;
			}
			if (cfg.labelNatural) {
				int nat = 0;
				for (Tracker.Cluster c : t.naturalAreas) {
					if (shown >= maxShown || nat >= 2) break;
					out.add("\u00a77" + stripFormatting(describe(player, c.pos(), c.label)));
					shown++;
					nat++;
				}
			}
			if (shown == 0) out.add("\u00a77No activity detected");
		}

		if (cfg.terrainDelta) {
			// terrain delta clusters from the last on-demand run
			for (int[] cl : TerrainDelta.INSTANCE.freshClusters(player.getX(), player.getZ(), System.currentTimeMillis())) {
				if (compact) break;
				net.minecraft.core.BlockPos dp = new net.minecraft.core.BlockPos(cl[0], cl[1], cl[2]);
				out.add("\u00a72[Delta] " + describe(player, dp, "terrain delta"));
			}
		}

		if (arrowTarget != null) {
			out.add("\u00a7a" + Util.arrow(player, arrowTarget.pos()) + " \u00a77[" + cfg.arrowDefault.mode.label() + "] \u00a7f"
				+ arrowTarget.label() + " " + Util.distance(player, arrowTarget.pos()) + "m \u00a7eY " + arrowTarget.pos().getY()
				+ " " + Util.vertical(player, arrowTarget.pos()));
			if (cfg.showCrossDim && !compact) {
				String other = Util.crossDim(t.dimension(), arrowTarget.pos().getX(), arrowTarget.pos().getZ());
				if (!other.isEmpty()) out.add("\u00a78  = " + other);
			}
		} else {
			boolean portalOff = cfg.arrowDefault.mode == Config.ArrowMode.NEAREST_UNDISCOVERED_PORTAL && !cfg.detectPortals;
			out.add("\u00a77[" + cfg.arrowDefault.mode.label() + "] " + (portalOff ? "portals tool is off" : "no target"));
		}

		if (!compact) {
			if (cfg.showPortalLine && cfg.detectPortals && cfg.arrowDefault.mode != Config.ArrowMode.NEAREST_UNDISCOVERED_PORTAL) {
				net.minecraft.core.BlockPos portal = t.nearestUndiscoveredPortal(player);
				if (portal != null) {
					out.add("\u00a7d" + Util.arrow(player, portal) + " \u00a77[Portal] \u00a7f" + Util.distance(player, portal)
						+ "m \u00a7eY " + portal.getY() + " " + Util.vertical(player, portal));
				} else {
					out.add("\u00a77[Portal] none found in loaded chunks");
				}
			}

			String trail = t.trailSummary(player);
			if (trail != null) out.add("\u00a76" + trail);
			String chunkLine = t.chunkAgeSummary(player);
			if (chunkLine != null) out.add("\u00a7d" + chunkLine);
			String linkLine = cfg.netherLinks ? t.linkSummary(player) : null;
			if (linkLine != null) out.add("\u00a75" + linkLine);
			Tracker.WorldEvent ev = t.lastWorldEvent();
			if (ev != null) {
				long ago = (System.currentTimeMillis() - ev.time()) / 1000L;
				if (ev.maybeHidden()) {
					out.add("\u00a7c" + ev.what() + " \u00a77(position hidden by the server) \u00a78" + ago + "s ago");
				} else {
					double dx = ev.pos().getX() + 0.5 - player.getX(), dz = ev.pos().getZ() + 0.5 - player.getZ();
					boolean here = ev.dim() == null || ev.dim().equals(t.dimension());
					out.add("\u00a7c" + ev.what() + " \u00a77" + (here ? Util.distance(player, ev.pos()) + "m " + Util.compass(dx, dz) + " " : "")
						+ "(" + ev.pos().getX() + ", " + ev.pos().getY() + ", " + ev.pos().getZ() + ")"
						+ (ev.dim() == null ? " any dimension" : here ? "" : " in " + ev.dim().replace("minecraft:", "")) + " \u00a78" + ago + "s ago");
				}
			}

			if (cfg.showMemoryLine && cfg.memoryEnabled && cfg.arrowDefault.mode != Config.ArrowMode.NEAREST_REMEMBERED) {
				AreaMemory.Area a = AreaMemory.INSTANCE.nearestUnvisited(player, t.dimension());
				if (a != null) {
					net.minecraft.core.BlockPos ap = new net.minecraft.core.BlockPos(a.x, a.y, a.z);
					out.add("\u00a73" + Util.arrow(player, ap) + " \u00a77[Remembered] \u00a7f" + (a.starred ? "* " : "") + a.label + " \u00a77" + a.confidence + "% "
						+ Util.distance(player, ap) + "m \u00a7eY " + a.y + " " + Util.vertical(player, ap));
				}
			}
		}

		if (cfg.trackPlacements) {
			int shownP = 0;
			int maxP = compact ? 1 : Math.max(1, cfg.maxPlacementLines);
			for (Tracker.Placement pl : t.recentPlacements()) {
				if (shownP >= maxP) break;
				long age = (System.currentTimeMillis() - pl.time()) / 1000L;
				String mark = pl.removed() ? "\u00a76- " : "\u00a7c+ ";
				String verb = pl.removed() ? (pl.exact() ? " \u00a77removed by \u00a7e" : " \u00a77removed near \u00a7e") : " \u00a77by \u00a7e";
				out.add(mark + "\u00a7f" + Util.pretty(pl.type()) + verb + pl.placer() + " \u00a77" + Util.distance(player, pl.pos())
					+ "m " + Util.arrow(player, pl.pos()) + " \u00a7e" + Util.vertical(player, pl.pos()) + " \u00a78" + age + "s ago");
				shownP++;
			}
		}

		if (cfg.detectInUse) {
			// what other players were just seen doing: a chest opened, an anvil used (packet hooks)
			int shownA = 0;
			int maxA = compact ? 1 : Math.max(1, cfg.maxPlacementLines);
			for (Tracker.Activity a : t.recentActivity()) {
				if (shownA >= maxA) break;
				long age = (System.currentTimeMillis() - a.time()) / 1000L;
				out.add("\u00a7d* \u00a7f" + a.what() + (a.who() != null ? " \u00a77by \u00a7e" + a.who() : " \u00a77(nobody in sight)") + " \u00a77"
					+ Util.distance(player, a.pos()) + "m " + Util.arrow(player, a.pos()) + " \u00a7e" + Util.vertical(player, a.pos()) + " \u00a78" + age + "s ago");
				shownA++;
			}
		}

		{ // a watched area changed: chests, shulkers, workstations, beds or beacons added/removed
			int shownW = 0;
			int maxW = compact ? 1 : 2;
			for (Tracker.BaseWatch w : t.recentBaseWatches()) {
				if (shownW >= maxW) break;
				long age = (System.currentTimeMillis() - w.time()) / 1000L;
				out.add("\u00a7c! \u00a7f" + w.label() + " \u00a77changed: \u00a7f" + w.what() + " \u00a77" + Util.distance(player, w.pos())
					+ "m " + Util.arrow(player, w.pos()) + " \u00a7e" + Util.vertical(player, w.pos()) + " \u00a78" + age + "s ago");
				shownW++;
			}
		}

		if (cfg.trackSightings) {
			int shownS = 0;
			int maxS = compact ? 1 : Math.max(1, cfg.maxSightingLines);
			for (Sightings.Sighting sg : Sightings.INSTANCE.recent(player, t.dimension())) {
				if (shownS >= maxS) break;
				long age = (System.currentTimeMillis() - sg.time()) / 1000L;
				String gear = cfg.showGear && !sg.extra().isEmpty() ? " \u00a78[" + sg.extra() + "]" : "";
				out.add("\u00a79Seen \u00a7f" + sg.name() + " \u00a77" + Util.distance(player, sg.pos()) + "m " + Util.arrow(player, sg.pos())
					+ " \u00a7eY " + sg.pos().getY() + " " + Util.vertical(player, sg.pos()) + " \u00a78" + (age < 3 ? "now" : age + "s ago") + gear);
				shownS++;
			}
		}

		if (cfg.showJoinLeave && cfg.trackJoinLeave && !compact) {
			long limit = cfg.joinLeaveSeconds * 1000L;
			long nowMs = System.currentTimeMillis();
			List<PlayerLog.Event> ev = PlayerLog.INSTANCE.events();
			int shownE = 0;
			for (int i = ev.size() - 1; i >= 0 && shownE < 2; i--) {
				PlayerLog.Event e = ev.get(i);
				if (nowMs - e.time() > limit) break;
				out.add((e.joined() ? "\u00a7a+ " : "\u00a7c- ") + "\u00a7f" + e.name() + (e.joined() ? " \u00a77joined" : " \u00a77left")
					+ " \u00a78" + (nowMs - e.time()) / 1000L + "s ago");
				shownE++;
			}
		}
		lines = out;
	}

	// ---- chunk map -----------------------------------------------------------------------------------------------
	// Rebuilt ten times a second at most; between rebuilds only the cached rectangles are drawn. Neighbouring chunks of the
	// same age in a row are merged into one rectangle, so a typical map is a few hundred fills, not a thousand.
	private static long mapBuiltAt = 0;
	private static int[] mapRuns = new int[0]; // x, y, w, colour per run (relative to the map's corner)
	private static int mapRunCount = 0;
	private static int[] mapPattern = new int[0]; // x, y of the lighter unknown squares (the faint checker)
	private static int mapPatternCount = 0;
	private static int[] mapDots = new int[0]; // x, y, colour per area / target dot
	private static int mapDotCount = 0;
	// terrain delta clusters: small boxes, x, y, w, h per box from the map's corner
	private static int[] deltaBoxes = new int[0];
	private static int deltaBoxCount = 0;
	private static int mapFacing = 0;
	// the chunk you are standing in (the map is centred on it); the texture is re-painted when it changes
	private static int mapPcx = 0, mapPcz = 0;
	// bumped only when the inputs that feed mapRuns/mapPattern change, so ChunkMapTexture stays in sync with them
	private static int mapBaseRev = 0;
	private static int mapBuiltAgesVersion = Integer.MIN_VALUE, mapBuiltRadius = -1, mapBuiltCell = -1;
	private static boolean mapBuiltRound = false, mapBuiltUnknownPattern = false, mapBuiltNewChunks = false;
	// the old-chunk trail: two ends (pixels from the map's corner), whether it is a line, and the end to head for
	private static boolean mapTrail = false, mapTrailIsLine = false;
	private static int mapTrailAX, mapTrailAY, mapTrailBX, mapTrailBY, mapTrailTX, mapTrailTY;
	private static final int C_OLD = 0xD0E09030, C_NEW = 0x9050A0FF, C_GUESS = 0x705080C0;
	private static final int C_TRAIL = 0xFFFF55FF;
	private static final int C_DELTA = 0xFF40E080;

	/** Is the square at (col, row) on the map? Always on a square map; inside the circle on a round one. */
	private static boolean onMap(int col, int row, int r, boolean round) {
		if (!round) return true;
		double dx = col - r, dy = row - r;
		return dx * dx + dy * dy <= (r + 0.5) * (r + 0.5);
	}

	private static void buildMap(LocalPlayer p, Config cfg) {
		Tracker t = Tracker.INSTANCE;
		int r = cfg.mapRadius, cell = cfg.mapCell, n = 2 * r + 1;
		boolean round = cfg.mapRound;
		int pcx = p.getBlockX() >> 4, pcz = p.getBlockZ() >> 4;
		int agesVersion = cfg.detectNewChunks ? t.ages.version() : 0;
		if (agesVersion != mapBuiltAgesVersion || pcx != mapPcx || pcz != mapPcz
			|| r != mapBuiltRadius || cell != mapBuiltCell || round != mapBuiltRound
			|| cfg.mapUnknownPattern != mapBuiltUnknownPattern || cfg.detectNewChunks != mapBuiltNewChunks) {
			mapBuiltAgesVersion = agesVersion;
			mapBuiltRadius = r;
			mapBuiltCell = cell;
			mapBuiltRound = round;
			mapBuiltUnknownPattern = cfg.mapUnknownPattern;
			mapBuiltNewChunks = cfg.detectNewChunks;
			mapBaseRev++;
		}
		mapPcx = pcx;
		mapPcz = pcz;
		byte[] g = cfg.detectNewChunks ? t.ages.grid(pcx, pcz, r) : new byte[n * n];
		int[] runs = new int[n * n * 4];
		int[] pattern = new int[n * n * 2];
		int count = 0, pc = 0;
		for (int row = 0; row < n; row++) {
			int col = 0;
			while (col < n) {
				if (!onMap(col, row, r, round)) {
					col++;
					continue;
				}
				byte a = g[row * n + col];
				int start = col;
				while (col < n && g[row * n + col] == a && onMap(col, row, r, round)) col++;
				if (a == ChunkAges.UNKNOWN) {
					// the faint checker: every other unknown square (by world position, so it does not shimmer as you move)
					if (cfg.mapUnknownPattern && cfg.detectNewChunks) {
						for (int c = start; c < col; c++) {
							if (((pcx - r + c) + (pcz - r + row) & 1) == 0) {
								pattern[pc * 2] = 2 + c * cell;
								pattern[pc * 2 + 1] = 2 + row * cell;
								pc++;
							}
						}
					}
					continue;
				}
				int colour = a == ChunkAges.OLD ? C_OLD : a == ChunkAges.NEW ? C_NEW : C_GUESS;
				runs[count * 4] = 2 + start * cell;
				runs[count * 4 + 1] = 2 + row * cell;
				runs[count * 4 + 2] = (col - start) * cell;
				runs[count * 4 + 3] = colour;
				count++;
			}
		}
		mapRuns = runs;
		mapRunCount = count;
		mapPattern = pattern;
		mapPatternCount = pc;
		// areas (yellow), the arrow target (cyan)
		List<int[]> dots = new ArrayList<>();
		for (Tracker.Cluster c : t.clusters) {
			int cx = ((int) Math.floor(c.x) >> 4) - pcx + r, cz = ((int) Math.floor(c.z) >> 4) - pcz + r;
			if (cx >= 0 && cz >= 0 && cx < n && cz < n && onMap(cx, cz, r, round)) dots.add(new int[] {2 + cx * cell, 2 + cz * cell, 0xFFFFE040});
			if (dots.size() > 64) break;
		}
		if (arrowTarget != null) {
			int cx = (arrowTarget.pos().getX() >> 4) - pcx + r, cz = (arrowTarget.pos().getZ() >> 4) - pcz + r;
			if (round) {
				// pinned to the rim, in its direction
				double dx = cx - r, dz = cz - r, len = Math.sqrt(dx * dx + dz * dz);
				if (len > r) {
					cx = (int) Math.round(r + dx / len * r);
					cz = (int) Math.round(r + dz / len * r);
				}
			}
			cx = Math.max(0, Math.min(n - 1, cx));
			cz = Math.max(0, Math.min(n - 1, cz));
			dots.add(new int[] {2 + cx * cell, 2 + cz * cell, 0xFF55FFFF});
		}
		int[] d = new int[dots.size() * 3];
		for (int i = 0; i < dots.size(); i++) System.arraycopy(dots.get(i), 0, d, i * 3, 3);
		mapDots = d;
		mapDotCount = dots.size();
		// terrain delta clusters: a small box around each fresh cluster centre
		List<int[]> deltas = cfg.terrainDelta ? TerrainDelta.INSTANCE.freshClusters(p.getX(), p.getZ(), System.currentTimeMillis()) : List.of();
		int[] db = new int[deltas.size() * 4];
		int dbc = 0;
		for (int[] cl : deltas) {
			int cx = (cl[0] >> 4) - pcx + r, cz = (cl[2] >> 4) - pcz + r;
			if (cx >= 0 && cz >= 0 && cx < n && cz < n && onMap(cx, cz, r, round)) {
				int x = 2 + cx * cell, y = 2 + cz * cell, s = Math.max(3, cell);
				db[dbc * 4] = x;
				db[dbc * 4 + 1] = y;
				db[dbc * 4 + 2] = s;
				db[dbc * 4 + 3] = s;
				dbc++;
			}
		}
		deltaBoxes = db;
		deltaBoxCount = dbc;
		// the old-chunk trail near you
		mapTrail = false;
		if (cfg.mapTrailLine && cfg.detectNewChunks) {
			ChunkAges.Trail tr = t.oldChunkTrail(p);
			if (tr != null) {
				int half = cell / 2;
				mapTrail = true;
				mapTrailIsLine = tr.line();
				mapTrailAX = 2 + (tr.ax() - pcx + r) * cell + half;
				mapTrailAY = 2 + (tr.az() - pcz + r) * cell + half;
				mapTrailBX = 2 + (tr.bx() - pcx + r) * cell + half;
				mapTrailBY = 2 + (tr.bz() - pcz + r) * cell + half;
				mapTrailTX = 2 + (tr.targetX() - pcx + r) * cell;
				mapTrailTY = 2 + (tr.targetZ() - pcz + r) * cell;
			}
		}
		// which way you face, as one of 8 directions (0 = south, as Minecraft's yaw)
		mapFacing = (int) Math.round((((p.getYRot() % 360.0) + 360.0) % 360.0) / 45.0) & 7;
	}

	private static final int[][] FACING = {{0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}, {1, 0}, {1, 1}};

	/** Draws a fill only where it lies on the map (inside the square, or inside the circle row by row). */
	private static void mapFill(GuiGraphicsExtractor g, int ox, int oy, int x0, int y0, int x1, int y1, int colour) {
		Config cfg = Config.INSTANCE;
		int cell = cfg.mapCell, n = 2 * cfg.mapRadius + 1, side = n * cell;
		int lx0 = Math.max(x0, 2), ly0 = Math.max(y0, 2), lx1 = Math.min(x1, 2 + side), ly1 = Math.min(y1, 2 + side);
		if (lx0 >= lx1 || ly0 >= ly1) return;
		if (!cfg.mapRound) {
			g.fill(ox + lx0, oy + ly0, ox + lx1, oy + ly1, colour);
			return;
		}
		double c = 2 + side / 2.0, rad = side / 2.0;
		if (lx1 - lx0 == 1) {
			// a 1-pixel-wide vertical column (the round map's chunk gap lines): one fill, not one per row
			double dx = lx0 + 0.5 - c;
			if (Math.abs(dx) >= rad) return;
			double half = Math.sqrt(rad * rad - dx * dx);
			int a = Math.max(ly0, (int) Math.ceil(c - half)), b = Math.min(ly1, (int) Math.floor(c + half));
			if (a < b) g.fill(ox + lx0, oy + a, ox + lx1, oy + b, colour);
			return;
		}
		for (int y = ly0; y < ly1; y++) {
			double dy = y + 0.5 - c;
			if (Math.abs(dy) >= rad) continue;
			double half = Math.sqrt(rad * rad - dy * dy);
			int a = Math.max(lx0, (int) Math.ceil(c - half)), b = Math.min(lx1, (int) Math.floor(c + half));
			if (a < b) g.fill(ox + a, oy + y, ox + b, oy + y + 1, colour);
		}
	}

	/** A 1-pixel line on the map (clipped to it). */
	private static void mapLine(GuiGraphicsExtractor g, int ox, int oy, int x0, int y0, int x1, int y1, int colour) {
		int dx = x1 - x0, dy = y1 - y0, steps = Math.max(1, Math.max(Math.abs(dx), Math.abs(dy)));
		for (int i = 0; i <= steps; i++) {
			int x = x0 + Math.round((float) dx * i / steps), y = y0 + Math.round((float) dy * i / steps);
			mapFill(g, ox, oy, x, y, x + 1, y + 1, colour);
		}
	}

	private static void drawMap(GuiGraphicsExtractor g, int ox, int oy, Config.HudBox box) {
		Config cfg = Config.INSTANCE;
		int cell = cfg.mapCell, side = (2 * cfg.mapRadius + 1) * cell + 4;
		boolean round = cfg.mapRound;
		if (box.background) {
			if (round) mapFill(g, ox, oy, 0, 0, side, side, alpha(box.opacity));
			else g.fill(ox, oy, ox + side, oy + side, alpha(box.opacity));
		}
		// the static part (unknown checker, chunk ages, gaps, the round map's ring): one GPU texture,
		// re-uploaded only when the ages or the player's chunk changed
		ChunkMapTexture.instance().drawBase(g, ox, oy, side, mapRuns, mapRunCount, mapPattern, mapPatternCount,
			cell, cfg.mapRadius, round, cfg.mapGaps, cfg.mapUnknownPattern, cfg.detectNewChunks,
			mapBaseRev, mapPcx, mapPcz);
		// the old-chunk trail: a magenta line (or a box around a patch), and the end to head for outlined
		if (mapTrail) {
			if (mapTrailIsLine) {
				mapLine(g, ox, oy, mapTrailAX, mapTrailAY, mapTrailBX, mapTrailBY, C_TRAIL);
			} else {
				int x0 = Math.min(mapTrailAX, mapTrailBX) - cell / 2 - 1, y0 = Math.min(mapTrailAY, mapTrailBY) - cell / 2 - 1;
				int x1 = Math.max(mapTrailAX, mapTrailBX) + cell / 2 + 1, y1 = Math.max(mapTrailAY, mapTrailBY) + cell / 2 + 1;
				mapLine(g, ox, oy, x0, y0, x1, y0, C_TRAIL);
				mapLine(g, ox, oy, x0, y1, x1, y1, C_TRAIL);
				mapLine(g, ox, oy, x0, y0, x0, y1, C_TRAIL);
				mapLine(g, ox, oy, x1, y0, x1, y1, C_TRAIL);
			}
			int tx = mapTrailTX - 1, ty = mapTrailTY - 1, ts = cell + 2;
			mapLine(g, ox, oy, tx, ty, tx + ts - 1, ty, C_TRAIL);
			mapLine(g, ox, oy, tx, ty + ts - 1, tx + ts - 1, ty + ts - 1, C_TRAIL);
			mapLine(g, ox, oy, tx, ty, tx, ty + ts - 1, C_TRAIL);
			mapLine(g, ox, oy, tx + ts - 1, ty, tx + ts - 1, ty + ts - 1, C_TRAIL);
		}
		int[] dots = mapDots;
		int ds = Math.max(2, cell);
		for (int i = 0; i < mapDotCount; i++) {
			int x = ox + dots[i * 3], y = oy + dots[i * 3 + 1];
			g.fill(x, y, x + ds, y + ds, dots[i * 3 + 2]);
		}
		// terrain delta clusters: a thin green box around each
		for (int i = 0; i < deltaBoxCount; i++) {
			int x = deltaBoxes[i * 4], y = deltaBoxes[i * 4 + 1], s = deltaBoxes[i * 4 + 2];
			mapLine(g, ox, oy, x, y, x + s - 1, y, C_DELTA);
			mapLine(g, ox, oy, x, y + s - 1, x + s - 1, y + s - 1, C_DELTA);
			mapLine(g, ox, oy, x, y, x, y + s - 1, C_DELTA);
			mapLine(g, ox, oy, x + s - 1, y, x + s - 1, y + s - 1, C_DELTA);
		}
		// you: a white square in the middle, with a short line the way you face
		int mid = 2 + cfg.mapRadius * cell;
		int px = ox + mid, py = oy + mid;
		g.fill(px - 1, py - 1, px + cell + 1, py + cell + 1, 0xFF000000);
		g.fill(px, py, px + cell, py + cell, 0xFFFFFFFF);
		int[] f = FACING[mapFacing];
		int fx = px + cell / 2 + f[0] * (cell + 2), fy = py + cell / 2 + f[1] * (cell + 2);
		g.fill(fx - 1, fy - 1, fx + 1, fy + 1, 0xFFFFFFFF);
		g.text(Minecraft.getInstance().font, "\u00a77N", ox + side / 2 - 2, oy + 1, 0xFFFFFFFF, true);
	}

	/** A thin compass strip with the arrow target shown on it. Drawn from (ox, oy). */
	private static void drawCompass(GuiGraphicsExtractor g, Minecraft mc, LocalPlayer p, Tracker.Target t, Font font, int ox, int oy, Config.HudBox box) {
		int bw = COMPASS_W, x0 = ox, y0 = oy, half = bw / 2;
		double yaw = p == null ? 0.0 : ((p.getYRot() % 360.0) + 360.0) % 360.0; // 0 = south, 90 = west, 180 = north, 270 = east
		if (box.background) g.fill(x0, y0, x0 + bw, y0 + COMPASS_H, alpha(box.opacity));
		String[] names = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
		for (int i = 0; i < 24; i++) { // a tick every 15 degrees
			for (int turn = -1; turn <= 1; turn++) {
				double rel = i * 15.0 + turn * 360.0 - yaw;
				if (Math.abs(rel) > 90) continue;
				int px = x0 + half + (int) Math.round(rel / 90.0 * half);
				if (i % 3 == 0) {
					String name = names[(i / 3) % 8];
					g.text(font, (name.length() == 1 ? "\u00a7f" : "\u00a77") + name, px - font.width(name) / 2, y0 + 2, 0xFFFFFFFF, true);
				} else {
					g.fill(px, y0 + 4, px + 1, y0 + 7, 0x80FFFFFF);
				}
			}
		}
		g.fill(x0 + half, y0, x0 + half + 1, y0 + 2, 0xFFFFFFFF);
		if (t != null && p != null) {
			double dx = t.pos().getX() + 0.5 - p.getX(), dz = t.pos().getZ() + 0.5 - p.getZ();
			double bearing = Math.toDegrees(Math.atan2(-dx, dz));
			double rel = ((bearing - yaw + 540.0) % 360.0) - 180.0;
			double clamped = Math.max(-90.0, Math.min(90.0, rel));
			int px = x0 + half + (int) Math.round(clamped / 90.0 * half);
			g.fill(px - 2, y0 + 8, px + 3, y0 + 11, 0xFF55FFFF);
		}
	}

	private static final String[] EDGE_GLYPH = {"\u2192", "\u2198", "\u2193", "\u2199", "\u2190", "\u2196", "\u2191", "\u2197"};

	/**
	 * Draws a small marker where the arrow target is on your screen, or an arrow on the screen edge pointing towards it
	 * when it is off screen or behind you. This is only a flat overlay computed from your view direction.
	 */
	private static void drawMarker(GuiGraphicsExtractor g, Minecraft mc, LocalPlayer p, Tracker.Target t, Font font) {
		var win = mc.getWindow();
		int sw = win.getGuiScaledWidth(), sh = win.getGuiScaledHeight();
		if (sw <= 0 || sh <= 0) return;

		double yaw = Math.toRadians(p.getYRot()), pitch = Math.toRadians(p.getXRot());
		double fx = -Math.sin(yaw) * Math.cos(pitch), fy = -Math.sin(pitch), fz = Math.cos(yaw) * Math.cos(pitch);
		double rx = -Math.cos(yaw), ry = 0, rz = -Math.sin(yaw);
		double ux = ry * fz - rz * fy, uy = rz * fx - rx * fz, uz = rx * fy - ry * fx;
		double dx = t.pos().getX() + 0.5 - p.getX();
		double dy = t.pos().getY() + 0.5 - p.getEyeY();
		double dz = t.pos().getZ() + 0.5 - p.getZ();
		double df = dx * fx + dy * fy + dz * fz;
		double dr = dx * rx + dy * ry + dz * rz;
		double du = dx * ux + dy * uy + dz * uz;

		double tanHalf = Math.tan(Math.toRadians(fovDeg) / 2.0);
		double aspect = (double) sw / sh;
		int margin = 14;
		double px = sw / 2.0, py = sh / 2.0;
		boolean onScreen = false;
		if (df > 0.05) {
			px = sw / 2.0 + (dr / df) / (tanHalf * aspect) * (sw / 2.0);
			py = sh / 2.0 - (du / df) / tanHalf * (sh / 2.0);
			onScreen = px >= margin && px <= sw - margin && py >= margin && py <= sh - margin;
		}

		String info = Util.distance(p, t.pos()) + "m  Y " + t.pos().getY();
		int ix, iy;
		if (onScreen) {
			ix = (int) Math.round(px);
			iy = (int) Math.round(py);
			g.fill(ix - 4, iy - 4, ix + 5, iy + 5, 0xFF000000);
			g.fill(ix - 3, iy - 3, ix + 4, iy + 4, 0xFF55FFFF);
		} else {
			// direction on screen: right is +x, up is -y (screen y grows downwards); straight behind points down
			double vx = dr, vy = -du;
			double len = Math.hypot(vx, vy);
			if (len < 1e-6) {
				vx = 0;
				vy = 1;
				len = 1;
			}
			vx /= len;
			vy /= len;
			double hx = sw / 2.0 - margin, hy = sh / 2.0 - margin;
			double sc = Math.min(Math.abs(vx) < 1e-9 ? Double.MAX_VALUE : hx / Math.abs(vx), Math.abs(vy) < 1e-9 ? Double.MAX_VALUE : hy / Math.abs(vy));
			ix = (int) Math.round(sw / 2.0 + vx * sc);
			iy = (int) Math.round(sh / 2.0 + vy * sc);
			double ang = Math.atan2(vy, vx);
			int idx = ((int) Math.round(ang / (Math.PI / 4)) % 8 + 8) % 8;
			g.fill(ix - 6, iy - 6, ix + 7, iy + 7, 0xB0000000);
			g.text(font, "\u00a7b" + EDGE_GLYPH[idx], ix - 3, iy - 4, 0xFFFFFFFF, true);
		}
		int tw = font.width(info);
		int tx = Math.max(2, Math.min(sw - tw - 2, ix - tw / 2));
		int ty = !onScreen && iy + 9 > sh - 22 ? Math.max(2, iy - 27) : Math.max(2, Math.min(sh - 22, iy + 9));
		g.text(font, "\u00a7b" + info, tx, ty, 0xFFFFFFFF, true);
		// what the marker is, under it, so it never looks like an unexplained square
		String what = t.label() == null ? "" : stripFormatting(t.label());
		if (!what.isEmpty()) {
			if (what.length() > 40) what = what.substring(0, 37) + "...";
			int ww = font.width(what);
			int wx = Math.max(2, Math.min(sw - ww - 2, ix - ww / 2));
			g.text(font, "\u00a77" + what, wx, ty + 10, 0xFFFFFFFF, true);
		}
	}

	private static String describe(LocalPlayer p, net.minecraft.core.BlockPos pos, String label) {
		double dx = pos.getX() + 0.5 - p.getX();
		double dz = pos.getZ() + 0.5 - p.getZ();
		return "§f" + label + " §7" + Util.distance(p, pos) + "m " + Util.compass(dx, dz) + " "
			+ Util.arrow(p, pos) + " (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ") §e" + Util.vertical(p, pos);
	}
}
