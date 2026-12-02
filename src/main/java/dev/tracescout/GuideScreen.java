package dev.tracescout;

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
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A scrollable, in-game reader for the bundled GUIDE.md. A clickable table of contents sits on the left; the
 * wrapped markdown (headings, bullets, subtly color-coded code blocks & inline code, tables, body text) scrolls
 * on the right. "Save to disk" extracts the guide to config/tracescout/GUIDE.md.
 */
public final class GuideScreen extends Screen {
	private static final int SIDE_W = 190, BAR_H = 28, TOP = 14, LINE_H = 11, CODE_LINE_H = 11, SCROLL_W = 6;
	private static final int BG = 0xFF101418, SIDE_BG = 0xFF0C1014, SIDE_LINE = 0xFF2A2F36;
	private static final int TITLE = 0xFFFFFFFF;
	private static final int TOC_H1 = 0xFFE0E0E0, TOC_H2 = 0xFFB0B0B0, TOC_H3 = 0xFF909090, TOC_ACTIVE = 0xFF55FFFF;
	private static final int H1 = 0xFF6CD6EE, H2 = 0xFF8ADCF0, H3 = 0xFFB8C6D4, H4 = 0xFFCFD8E0;
	private static final int BODY = 0xFFD4DCE4, BOLD = 0xFFFFFFFF, BULLET = 0xFFD4DCE4, QUOTE = 0xFF9AA7B4, TABLE = 0xFFC2CCD6;
	// Muted dark-editor palette for code blocks & inline code (legible without glare)
	private static final int CODE_BG = 0xFF161C22, CODE_BAR = 0xFF3E7B91, CODE_TEXT = 0xFFBCC6D0;
	private static final int CODE_CMD = 0xFF7CCCE5;      // /tracescout commands & arrows
	private static final int CODE_KEY = 0xFF8AAEE0;      // keywords (flowchart, LR, TD)
	private static final int CODE_NODE = 0xFF9AC99B;     // diagram node IDs / identifiers
	private static final int CODE_STR = 0xFFE2CF9B;      // quoted labels, inline keys/paths
	private static final int CODE_COMMENT = 0xFF788494;  // comments, brackets, punctuation
	private static final int TRACK = 0x55000000, THUMB = 0xFFB0B0B0;

	private static final Pattern NUMBERED = Pattern.compile("^(\\d+)\\.\\s");
	private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)]\\([^)]*\\)");

	private final Screen previous;
	private final String raw;
	private final List<Line> lines = new ArrayList<>();
	private final List<Toc> toc = new ArrayList<>();
	private int totalH;
	private int scroll;
	private int tocScroll;
	private int builtWidth = -1;
	private int py;

	private record Line(FormattedCharSequence text, int color, int y, int kind, int indent, int headingId) {}

	private record Toc(String text, int level, int y) {}

	public GuideScreen(Screen previous) {
		super(Component.literal("Guide"));
		this.previous = previous;
		this.raw = readRaw();
	}

	private static String readRaw() {
		try (InputStream in = GuideScreen.class.getResourceAsStream("/GUIDE.md")) {
			return in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (Exception e) {
			Perf.error("guide", e);
			return "";
		}
	}

	private static final int TOC_ROW_H = 14;

	private int tocStartY() {
		return TOP + 18;
	}

	private int tocVisibleRows() {
		int avail = (this.height - 6) - tocStartY();
		return Math.max(1, avail / TOC_ROW_H);
	}

	private int maxTocScroll() {
		return Math.max(0, toc.size() - tocVisibleRows());
	}

	@Override
	protected void init() {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int contentX = SIDE_W + 8;
		int contentW = Math.max(40, this.width - contentX - SCROLL_W - 8);
		if (builtWidth != contentW) {
			builtWidth = contentW;
			parse(font, contentW);
		}
		tocScroll = Math.max(0, Math.min(tocScroll, maxTocScroll()));
		int visible = tocVisibleRows();
		int ty = tocStartY();
		int end = Math.min(toc.size(), tocScroll + visible);
		for (int i = tocScroll; i < end; i++) {
			final int y = toc.get(i).y();
			Button b = Button.builder(Component.empty(), btn -> scroll = Math.max(0, y - 4))
				.bounds(2, ty, SIDE_W - 8, TOC_ROW_H).build();
			b.setAlpha(0f);
			this.addRenderableWidget(b);
			ty += TOC_ROW_H;
		}
		int by = this.height - BAR_H + 4;
		int bw = Math.min(100, Math.max(56, (this.width - contentX - 16) / 2));
		this.addRenderableWidget(Button.builder(Component.literal("Save to disk"), b -> Message.force(HelpScreen.exportGuide()))
				.bounds(contentX, by, bw, 20).build());
		this.addRenderableWidget(Button.builder(Component.literal("Back"), b -> mc.setScreenAndShow(previous))
				.bounds(this.width - bw - 8, by, bw, 20).build());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		try {
			draw(g, mouseX, mouseY);
		} catch (RuntimeException e) {
			Perf.error("guide", e);
		}
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollY == 0) return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
		if (mouseX < SIDE_W) {
			int step = scrollY > 0 ? -2 : 2;
			int next = Math.max(0, Math.min(maxTocScroll(), tocScroll + step));
			if (next != tocScroll) {
				tocScroll = next;
				this.rebuildWidgets();
			}
			return true;
		}
		int maxScroll = Math.max(0, totalH - (this.height - BAR_H - TOP));
		scroll = Math.max(0, Math.min(maxScroll, scroll - (int) (scrollY * 40)));
		return true;
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(previous);
	}

	private void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		Font font = Minecraft.getInstance().font;
		int contentX = SIDE_W + 8;
		int contentW = Math.max(40, this.width - contentX - SCROLL_W - 8);
		int viewTop = TOP;
		int viewBottom = this.height - BAR_H;
		int viewH = viewBottom - viewTop;
		int maxScroll = Math.max(0, totalH - viewH);
		scroll = Math.max(0, Math.min(scroll, maxScroll));
		int maxToc = maxTocScroll();
		tocScroll = Math.max(0, Math.min(tocScroll, maxToc));

		g.fill(0, 0, this.width, this.height, BG);
		g.fill(0, 0, SIDE_W, this.height, SIDE_BG);
		g.fill(SIDE_W, 0, SIDE_W + 1, this.height, SIDE_LINE);
		g.text(font, "§l§bTable of Contents", 8, TOP - 2, TITLE, true);

		int visible = tocVisibleRows();
		int ty = tocStartY();
		int end = Math.min(toc.size(), tocScroll + visible);
		int tocTextMax = SIDE_W - 14;
		for (int i = tocScroll; i < end; i++) {
			Toc t = toc.get(i);
			int ind = Math.max(0, t.level() - 2) * 7;
			int next = i + 1 < toc.size() ? toc.get(i + 1).y() : totalH;
			boolean active = scroll >= t.y() - 4 && scroll < next - 4;
			boolean hover = mouseX >= 2 && mouseX < SIDE_W - 6 && mouseY >= ty && mouseY < ty + TOC_ROW_H;
			if (hover) g.fill(2, ty, SIDE_W - 6, ty + TOC_ROW_H, 0x1AFFFFFF);
			int color = active ? TOC_ACTIVE : hover ? TITLE : t.level() == 2 ? TOC_H1 : t.level() == 3 ? TOC_H2 : TOC_H3;
			g.text(font, font.plainSubstrByWidth(t.text(), Math.max(20, tocTextMax - ind)), 6 + ind, ty + 3, color, false);
			ty += TOC_ROW_H;
		}
		if (maxToc > 0) {
			int trackX = SIDE_W - 4;
			int trackTop = tocStartY();
			int trackH = Math.max(20, visible * TOC_ROW_H);
			g.fill(trackX, trackTop, trackX + 3, trackTop + trackH, TRACK);
			int thumbH = Math.max(16, trackH * visible / Math.max(1, toc.size()));
			int thumbY = trackTop + (trackH - thumbH) * tocScroll / maxToc;
			g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, THUMB);
		}

		for (Line l : lines) {
			int sy = l.y() - scroll + viewTop;
			if (sy < viewTop || sy + LINE_H > viewBottom) continue;
			if (l.kind() == 1) {
				g.fill(contentX - 2, sy - 1, contentX + contentW, sy + CODE_LINE_H, CODE_BG);
				g.fill(contentX - 2, sy - 1, contentX, sy + CODE_LINE_H, CODE_BAR);
			}
			g.text(font, l.text(), contentX + l.indent(), sy, l.color(), l.kind() == 3);
		}

		if (maxScroll > 0) {
			int trackX = this.width - SCROLL_W;
			int trackH = viewH;
			g.fill(trackX, viewTop, trackX + SCROLL_W, viewTop + trackH, TRACK);
			int thumbH = Math.max(18, trackH * viewH / Math.max(1, totalH));
			int thumbY = viewTop + (trackH - thumbH) * scroll / maxScroll;
			g.fill(trackX, thumbY, trackX + SCROLL_W, thumbY + thumbH, THUMB);
		}
	}

	private void parse(Font font, int width) {
		lines.clear();
		toc.clear();
		py = 0;
		int gap = 0;
		List<String> code = null;
		String codeLang = "";
		for (String rawLine : this.raw.split("\n", -1)) {
			String line = rawLine.endsWith("\r") ? rawLine.substring(0, rawLine.length() - 1) : rawLine;
			if (line.startsWith("```")) {
				if (code == null) {
					code = new ArrayList<>();
					codeLang = line.substring(3).trim().toLowerCase(java.util.Locale.ROOT);
				} else {
					flushCode(font, width, code, codeLang);
					code = null;
					codeLang = "";
				}
				continue;
			}
			if (code != null) {
				code.add(line);
				continue;
			}
			String t = line.trim();
			if (t.isEmpty()) {
				gap = Math.max(gap, 1);
				continue;
			}
			int h = 0;
			while (h < t.length() && t.charAt(h) == '#') h++;
			if (h >= 1 && h <= 4 && (t.length() == h || t.charAt(h) == ' ')) {
				String headRaw = t.substring(h).trim();
				String headPlain = stripFormatting(headRaw);
				py += h == 1 ? 10 : 6;
				int id = toc.size();
				int startY = py;
				int color = h == 1 ? H1 : h == 2 ? H2 : h == 3 ? H3 : H4;
				addLine(font, width, Component.literal(headPlain).withStyle(Style.EMPTY.withBold(true).withColor(color)), color, 3, 0, id);
				// Skip the document's top H1 title and the inline "Table of Contents" heading in the sidebar
				if (h >= 2 && !headPlain.equalsIgnoreCase("Table of Contents")) {
					toc.add(new Toc(headPlain, h, startY));
				}
				gap = 1;
				continue;
			}
			if (t.matches("-{3,}")) {
				py += 4;
				gap = 1;
				continue;
			}
			if (t.startsWith("|")) {
				if (t.replaceAll("[|\\-:\\s]", "").isEmpty()) {
					gap = 1;
					continue;
				}
				String cells = t;
				if (cells.startsWith("|")) cells = cells.substring(1);
				if (cells.endsWith("|")) cells = cells.substring(0, cells.length() - 1);
				MutableComponent row = Component.empty();
				boolean first = true;
				for (String part : cells.split("\\|")) {
					String c = part.trim();
					if (c.isEmpty()) continue;
					if (!first) row.append(Component.literal("  ·  ").withStyle(Style.EMPTY.withColor(CODE_COMMENT)));
					row.append(styledMarkdown(c, TABLE));
					first = false;
				}
				if (gap > 0) {
					py += 4;
					gap = 0;
				}
				addLine(font, width, row, TABLE, 0, 0, -1);
				continue;
			}
			if (t.startsWith("- ") || t.equals("-")) {
				if (gap > 0) {
					py += 3;
					gap = 0;
				}
				MutableComponent bullet = Component.literal("•  ").withStyle(Style.EMPTY.withColor(CODE_BAR))
					.append(styledMarkdown(t.substring(1).trim(), BULLET));
				addLine(font, width, bullet, BULLET, 2, 4, -1);
				continue;
			}
			Matcher m = NUMBERED.matcher(t);
			if (m.find()) {
				if (gap > 0) {
					py += 3;
					gap = 0;
				}
				MutableComponent item = Component.literal(m.group(1) + ".  ").withStyle(Style.EMPTY.withColor(CODE_BAR))
					.append(styledMarkdown(t.substring(m.end()).trim(), BULLET));
				addLine(font, width, item, BULLET, 2, 4, -1);
				continue;
			}
			if (t.startsWith(">")) {
				if (gap > 0) {
					py += 3;
					gap = 0;
				}
				addLine(font, width, styledMarkdown(t.replaceFirst("^>\\s?", ""), QUOTE), QUOTE, 0, 6, -1);
				continue;
			}
			if (gap > 0) {
				py += 4;
				gap = 0;
			}
			addLine(font, width, styledMarkdown(t, BODY), BODY, 0, 0, -1);
		}
		if (code != null) flushCode(font, width, code, codeLang);
		totalH = py;
	}

	private void flushCode(Font font, int width, List<String> code, String lang) {
		py += 4;
		int maxW = Math.max(24, width - 10);
		for (String c : code) {
			Component styled = highlightCodeLine(c, lang);
			List<FormattedCharSequence> wrapped = font.split(styled, maxW);
			if (wrapped.isEmpty()) {
				lines.add(new Line(FormattedCharSequence.EMPTY, CODE_TEXT, py, 1, 6, -1));
				py += CODE_LINE_H;
			} else {
				for (FormattedCharSequence seq : wrapped) {
					lines.add(new Line(seq, CODE_TEXT, py, 1, 6, -1));
					py += CODE_LINE_H;
				}
			}
		}
		py += 6;
	}

	private void addLine(Font font, int width, Component text, int color, int kind, int indent, int headingId) {
		List<FormattedCharSequence> wrapped = font.split(text, Math.max(20, width - indent));
		if (wrapped.isEmpty()) {
			lines.add(new Line(FormattedCharSequence.EMPTY, color, py, kind, indent, headingId));
			py += LINE_H;
			return;
		}
		for (FormattedCharSequence seq : wrapped) {
			lines.add(new Line(seq, color, py, kind, indent, headingId));
			py += LINE_H;
		}
	}

	/**
	 * Renders inline markdown into a calmly styled Component: strips link URLs (`[text](#anchor)` -> `text`),
	 * brightens `**bold**` to crisp white, and tints inline `` `code` `` in soft cyan (commands) or soft warm sand
	 * (keys/paths/identifiers).
	 */
	static Component styledMarkdown(String raw, int baseColor) {
		String s = MD_LINK.matcher(raw).replaceAll("$1");
		MutableComponent out = Component.empty();
		Style base = Style.EMPTY.withColor(baseColor);
		Style bold = Style.EMPTY.withBold(true).withColor(BOLD);
		int i = 0;
		while (i < s.length()) {
			int nextTick = s.indexOf('`', i);
			int nextBold = s.indexOf("**", i);
			int next = -1;
			boolean isTick = false;
			if (nextTick >= 0 && (nextBold < 0 || nextTick < nextBold)) {
				next = nextTick;
				isTick = true;
			} else if (nextBold >= 0) {
				next = nextBold;
			}
			if (next < 0) {
				out.append(Component.literal(cleanPlain(s.substring(i))).withStyle(base));
				break;
			}
			if (next > i) {
				out.append(Component.literal(cleanPlain(s.substring(i, next))).withStyle(base));
			}
			if (isTick) {
				int end = s.indexOf('`', next + 1);
				if (end < 0) {
					out.append(Component.literal(cleanPlain(s.substring(next + 1))).withStyle(base));
					break;
				}
				String code = s.substring(next + 1, end);
				int col = code.startsWith("/") ? CODE_CMD : CODE_STR;
				out.append(Component.literal(code).withStyle(Style.EMPTY.withColor(col)));
				i = end + 1;
			} else {
				int end = s.indexOf("**", next + 2);
				if (end < 0) {
					out.append(Component.literal(cleanPlain(s.substring(next + 2))).withStyle(base));
					break;
				}
				// Allow inline `code` inside bold spans without losing code tint
				String inner = s.substring(next + 2, end);
				if (inner.indexOf('`') >= 0) {
					out.append(styledInlineCodeOnly(inner, bold));
				} else {
					out.append(Component.literal(cleanPlain(inner)).withStyle(bold));
				}
				i = end + 2;
			}
		}
		return out;
	}

	private static Component styledInlineCodeOnly(String s, Style outerStyle) {
		MutableComponent out = Component.empty();
		int i = 0;
		while (i < s.length()) {
			int t = s.indexOf('`', i);
			if (t < 0) {
				out.append(Component.literal(cleanPlain(s.substring(i))).withStyle(outerStyle));
				break;
			}
			int end = s.indexOf('`', t + 1);
			if (end < 0) {
				out.append(Component.literal(cleanPlain(s.substring(i))).withStyle(outerStyle));
				break;
			}
			if (t > i) out.append(Component.literal(cleanPlain(s.substring(i, t))).withStyle(outerStyle));
			String code = s.substring(t + 1, end);
			out.append(Component.literal(code).withStyle(Style.EMPTY.withColor(code.startsWith("/") ? CODE_CMD : CODE_STR)));
			i = end + 1;
		}
		return out;
	}

	/**
	 * Subtly color-codes a single line inside a fenced code block (Mermaid architecture diagrams, shell/chat
	 * commands, comments, and quoted labels) using a muted dark-editor palette.
	 */
	static Component highlightCodeLine(String line, String lang) {
		MutableComponent out = Component.empty();
		if (line.isEmpty()) return out;
		String trimmed = line.trim();
		if (trimmed.startsWith("#") || trimmed.startsWith("//") || trimmed.startsWith("%%")) {
			return Component.literal(line).withStyle(Style.EMPTY.withColor(CODE_COMMENT));
		}
		int i = 0, n = line.length();
		while (i < n) {
			char ch = line.charAt(i);
			// Quoted string / diagram label
			if (ch == '"' || ch == '\'') {
				int end = line.indexOf(ch, i + 1);
				if (end < 0) end = n - 1;
				out.append(Component.literal(line.substring(i, end + 1)).withStyle(Style.EMPTY.withColor(CODE_STR)));
				i = end + 1;
				continue;
			}
			// Arrows in diagrams (--> / --- / ->)
			if (line.startsWith("-->", i) || line.startsWith("---", i)) {
				out.append(Component.literal(line.substring(i, i + 3)).withStyle(Style.EMPTY.withColor(CODE_CMD)));
				i += 3;
				continue;
			}
			if (line.startsWith("->", i)) {
				out.append(Component.literal("->").withStyle(Style.EMPTY.withColor(CODE_CMD)));
				i += 2;
				continue;
			}
			// Slash commands (/tracescout...)
			if (ch == '/' && (i == 0 || Character.isWhitespace(line.charAt(i - 1)))) {
				int j = i + 1;
				while (j < n && !Character.isWhitespace(line.charAt(j))) j++;
				out.append(Component.literal(line.substring(i, j)).withStyle(Style.EMPTY.withColor(CODE_CMD)));
				i = j;
				continue;
			}
			// Angle-bracket placeholders (<seed>, <id>)
			if (ch == '<') {
				int end = line.indexOf('>', i + 1);
				if (end > i) {
					out.append(Component.literal(line.substring(i, end + 1)).withStyle(Style.EMPTY.withColor(CODE_STR)));
					i = end + 1;
					continue;
				}
			}
			// Structural brackets / punctuation
			if (ch == '[' || ch == ']' || ch == '(' || ch == ')' || ch == '{' || ch == '}' || ch == ':' || ch == ';') {
				out.append(Component.literal(String.valueOf(ch)).withStyle(Style.EMPTY.withColor(CODE_COMMENT)));
				i++;
				continue;
			}
			// Word tokens (keywords vs node IDs vs plain code text)
			if (Character.isLetterOrDigit(ch) || ch == '_' || ch == '-') {
				int j = i + 1;
				while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_' || line.charAt(j) == '-')) j++;
				String tok = line.substring(i, j);
				int col = CODE_TEXT;
				if (tok.equals("flowchart") || tok.equals("graph") || tok.equals("LR") || tok.equals("TD")
					|| tok.equals("TB") || tok.equals("subgraph") || tok.equals("end")) {
					col = CODE_KEY;
				} else if ("mermaid".equals(lang) || (tok.length() <= 4 && tok.equals(tok.toUpperCase(java.util.Locale.ROOT)) && Character.isLetter(tok.charAt(0)))) {
					col = CODE_NODE;
				}
				out.append(Component.literal(tok).withStyle(Style.EMPTY.withColor(col)));
				i = j;
				continue;
			}
			// Whitespace / other characters
			int j = i + 1;
			while (j < n && Character.isWhitespace(line.charAt(j))) j++;
			out.append(Component.literal(line.substring(i, j)).withStyle(Style.EMPTY.withColor(CODE_TEXT)));
			i = j;
		}
		return out;
	}

	private static String cleanPlain(String s) {
		return s.replace("*", "").replace("__", "");
	}

	private static String stripFormatting(String s) {
		return MD_LINK.matcher(s).replaceAll("$1").replace("**", "").replace("*", "").replace("`", "").replace("__", "");
	}
}
