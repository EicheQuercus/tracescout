package dev.tracescout;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

/**
 * Welcome notice and quick-start help cards. The first time a menu is opened, shows a legible dark card
 * covering server rules, keybinds, and a direct button to open the full in-game guide.
 */
public final class HelpScreen extends Screen {
	private static final int CARD_BG = 0xEE101418;
	private static final int CARD_BORDER = 0xFF2D3744;
	private static final int ACCENT = 0xFF4FB3D9;
	private static final int WARN_BG = 0xFF241D14;
	private static final int WARN_BAR = 0xFFD99B43;
	private static final int WARN_TEXT = 0xFFF0D5A8;
	private static final int TITLE_COL = 0xFFFFFFFF;
	private static final int SUBTITLE_COL = 0xFF8C9AA8;
	private static final int HEADING_COL = 0xFF7CD3EC;
	private static final int BODY_COL = 0xFFDCE4EC;
	private static final int CODE_COL = 0xFF84CFE6;
	private static final int BULLET_COL = 0xFF5A7B8F;

	private record Page(String title, String callout, String[] bullets) {}

	private static final Page[] PAGES = {
		new Page(
			"Before you start",
			"Some servers ban radar or base-finding mods, and staff can see which mods your client reports. Check your server's rules before using Trace Scout.",
			new String[] {
				"Trace Scout is 100% client-side. It only reads chunks, entities, and updates your game already receives.",
				"It never sends packets to the server, never cracks seeds, and never bypasses anti-xray or vanish.",
				"Bind the `Panic` key in Controls to hide the HUD and stop all scanning in one keypress.",
				"Want the full walkthrough? Click `Open full guide` below at any time."
			}
		),
		new Page(
			"Keys and menus",
			null,
			new String[] {
				"`X` opens the Quick Menu, `M` opens the full-screen Chunk Map, and `N` runs Terrain Delta.",
				"More keys live under `Controls -> Trace Scout`: Panic, Mute, Mark real base / false alarm, Copy target, Arrow mode, and Summary.",
				"Every setting is in the menus (no commands needed), and changes save automatically."
			}
		),
		new Page(
			"Reading the HUD",
			null,
			new String[] {
				"`Percent` shows how likely it is that players made an area (with optional green-to-red confidence bars).",
				"The arrow points according to your chosen Arrow mode (e.g. `Best next area`, `Strongest area`, or `Old-chunk trail`).",
				"Red `+` marks a block placed nearby; orange `-` marks one removed. `Seen` lists other players loaded for you.",
				"Use Muted spots, Friends, and Quiet Zones to silence your own base and public hubs."
			}
		),
		new Page(
			"Switching tools",
			null,
			new String[] {
				"Every detection tool can be switched off individually under `All settings -> Tools` (or `X -> Tools on/off`).",
				"A tool that is off skips its work completely and costs nothing to run.",
				"Enable `Low-cost mode` on weaker machines, or run `/tracescout tool <name> [on / off]` and `/tracescout tool list`."
			}
		),
		new Page(
			"Chunk tracing",
			null,
			new String[] {
				"`New chunk` (blue): liquid started flowing or palettes matched fresh terrain generation.",
				"`Old chunk` (orange): someone loaded and ticked that chunk before you arrived.",
				"Lines of old chunks cutting through new terrain often mark a player's travel route. Follow them with `Old-chunk trail` arrow mode.",
				"Pre-generated worlds look old everywhere, so Trace Scout detects and notes that automatically."
			}
		),
		new Page(
			"What it cannot do",
			null,
			new String[] {
				"It only sees chunks and entities currently loaded by your client.",
				"Who placed a block is a guess (nearest player) unless a block-crack packet names the breaker.",
				"A lone chest or sign can be a decoy, and chest contents or build times are unknown.",
				"Treat every result as a hint, not proof. Combine chunk age, shapes, and live activity."
			}
		),
	};

	private final Screen previous;
	private final boolean firstRun;
	private int page = 0;
	private int cardX, cardY, cardW, cardH, navY, btnY;

	public HelpScreen(Screen previous, boolean firstRun) {
		super(Component.literal(firstRun ? "Welcome to Trace Scout" : "Help"));
		this.previous = previous;
		this.firstRun = firstRun;
	}

	private void computeLayout() {
		cardW = Math.min(440, Math.max(300, this.width - 36));
		cardH = Math.min(276, Math.max(210, this.height - 28));
		cardX = (this.width - cardW) / 2;
		cardY = (this.height - cardH) / 2;
		btnY = cardY + cardH - 28;
		navY = btnY - 26;
	}

	@Override
	protected void init() {
		computeLayout();
		Minecraft mc = Minecraft.getInstance();
		int innerX = cardX + 14;
		int innerW = cardW - 28;
		int gap = 6;

		// Page navigation row
		Button prev = Button.builder(Component.literal("< Prev"), b -> {
			if (page > 0) {
				page--;
				this.rebuildWidgets();
			}
		}).bounds(innerX, navY, 68, 20).build();
		prev.active = page > 0;
		this.addRenderableWidget(prev);

		Button next = Button.builder(Component.literal("Next >"), b -> {
			if (page < PAGES.length - 1) {
				page++;
				this.rebuildWidgets();
			}
		}).bounds(innerX + innerW - 68, navY, 68, 20).build();
		next.active = page < PAGES.length - 1;
		this.addRenderableWidget(next);

		// Bottom action row
		if (firstRun) {
			int closeW = 58;
			int guideW = 104;
			int acceptW = innerW - guideW - closeW - gap * 2;
			this.addRenderableWidget(Button.builder(Component.literal("Open full guide"),
				b -> mc.setScreenAndShow(new GuideScreen(this))).bounds(innerX, btnY, guideW, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal("§aI understand, open menu"), b -> {
				Config.INSTANCE.rulesAcknowledged = true;
				Config.INSTANCE.changed();
				Config.INSTANCE.save();
				mc.setScreenAndShow(new QuickMenuScreen());
			}).bounds(innerX + guideW + gap, btnY, acceptW, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal("Close"),
				b -> mc.setScreenAndShow(null)).bounds(innerX + innerW - closeW, btnY, closeW, 20).build());
		} else {
			int bw = (innerW - gap * 2) / 3;
			this.addRenderableWidget(Button.builder(Component.literal("Open full guide"),
				b -> mc.setScreenAndShow(new GuideScreen(this))).bounds(innerX, btnY, bw, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal("Save to disk"),
				b -> Message.force(exportGuide())).bounds(innerX + bw + gap, btnY, bw, 20).build());
			this.addRenderableWidget(Button.builder(Component.literal("Back"),
				b -> mc.setScreenAndShow(previous)).bounds(innerX + innerW - bw, btnY, bw, 20).build());
		}
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(firstRun ? null : previous);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		try {
			drawCard(g);
		} catch (RuntimeException e) {
			Perf.error("help", e);
		}
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	private void drawCard(GuiGraphicsExtractor g) {
		computeLayout();
		Font font = Minecraft.getInstance().font;
		Page p = PAGES[page];

		// Dim backdrop + framed card
		g.fill(0, 0, this.width, this.height, 0x88000000);
		g.fill(cardX, cardY, cardX + cardW, cardY + cardH, CARD_BG);
		g.fill(cardX, cardY, cardX + cardW, cardY + 2, ACCENT);
		g.fill(cardX, cardY + cardH - 1, cardX + cardW, cardY + cardH, CARD_BORDER);
		g.fill(cardX, cardY, cardX + 1, cardY + cardH, CARD_BORDER);
		g.fill(cardX + cardW - 1, cardY, cardX + cardW, cardY + cardH, CARD_BORDER);

		int innerX = cardX + 14;
		int innerW = cardW - 28;
		int y = cardY + 12;

		// Header
		String header = firstRun ? "Welcome to Trace Scout" : "Trace Scout Help";
		g.text(font, Component.literal(header).withStyle(Style.EMPTY.withBold(true).withColor(TITLE_COL)), innerX, y, TITLE_COL, true);
		String badge = "Page " + (page + 1) + " of " + PAGES.length;
		g.text(font, badge, cardX + cardW - 14 - font.width(badge), y + 1, SUBTITLE_COL, false);
		y += 14;
		g.fill(innerX, y, innerX + innerW, y + 1, CARD_BORDER);
		y += 8;

		// Page section title
		g.text(font, Component.literal(p.title()).withStyle(Style.EMPTY.withBold(true).withColor(HEADING_COL)), innerX, y, HEADING_COL, true);
		y += 14;

		int contentBottom = navY - 8;

		// Optional callout box (server-rules notice on page 1)
		if (p.callout() != null) {
			List<FormattedCharSequence> callLines = font.split(Component.literal(p.callout()).withStyle(Style.EMPTY.withColor(WARN_TEXT)), innerW - 16);
			int boxH = callLines.size() * 10 + 8;
			if (y + boxH <= contentBottom) {
				g.fill(innerX, y, innerX + innerW, y + boxH, WARN_BG);
				g.fill(innerX, y, innerX + 3, y + boxH, WARN_BAR);
				int cy = y + 4;
				for (FormattedCharSequence line : callLines) {
					g.text(font, line, innerX + 9, cy, WARN_TEXT, false);
					cy += 10;
				}
				y += boxH + 8;
			}
		}

		// Bullets with inline `code` highlights
		for (String bullet : p.bullets()) {
			if (y + 10 > contentBottom) break;
			g.text(font, "•", innerX + 2, y, BULLET_COL, false);
			List<FormattedCharSequence> wrapped = font.split(styledInline(bullet, BODY_COL, CODE_COL), innerW - 12);
			for (FormattedCharSequence line : wrapped) {
				if (y + 10 > contentBottom) break;
				g.text(font, line, innerX + 11, y, BODY_COL, false);
				y += 10;
			}
			y += 4;
		}

		// Centered page indicator between < Prev and Next >
		g.fill(innerX, navY - 5, innerX + innerW, navY - 4, CARD_BORDER);
		String counter = (page + 1) + " / " + PAGES.length;
		g.text(font, counter, cardX + (cardW - font.width(counter)) / 2, navY + 6, SUBTITLE_COL, false);
	}

	/** Formats `backtick` spans inside a line with a calm highlight colour. */
	private static Component styledInline(String text, int baseColor, int codeColor) {
		MutableComponent out = Component.empty();
		Style base = Style.EMPTY.withColor(baseColor);
		Style code = Style.EMPTY.withColor(codeColor);
		int i = 0;
		while (i < text.length()) {
			int tick = text.indexOf('`', i);
			if (tick < 0) {
				out.append(Component.literal(text.substring(i)).withStyle(base));
				break;
			}
			int end = text.indexOf('`', tick + 1);
			if (end < 0) {
				out.append(Component.literal(text.substring(i)).withStyle(base));
				break;
			}
			if (tick > i) out.append(Component.literal(text.substring(i, tick)).withStyle(base));
			out.append(Component.literal(text.substring(tick + 1, end)).withStyle(code));
			i = end + 1;
		}
		return out;
	}

	/** Extracts the bundled GUIDE.md from the mod jar into config/tracescout/GUIDE.md. */
	static String exportGuide() {
		try (InputStream in = HelpScreen.class.getResourceAsStream("/GUIDE.md")) {
			if (in == null) return "Guide is not bundled in this jar";
			String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			Path out = FabricLoader.getInstance().getConfigDir().resolve("tracescout").resolve("GUIDE.md");
			Saver.write(out, text, "guide");
			return "Saved full guide to config/tracescout/GUIDE.md";
		} catch (Exception e) {
			return "Could not save guide: " + e.getMessage();
		}
	}
}
