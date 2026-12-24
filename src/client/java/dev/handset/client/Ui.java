package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Drawing helpers shared by the phone screen and every app. */
final class Ui {
	static final int WHITE = 0xFFFFFFFF;
	static final int GRAY = 0xFF9A9AA4;
	static final int DIM = 0xFF6C6C76;
	static final int BG = 0xFF0E0E12;
	static final int PANEL = 0xFF1C1C22;
	static final int PANEL_HI = 0xFF2A2A32;
	static final int BLUE = 0xFF0A84FF;
	static final int GREEN = 0xFF30D158;
	static final int RED = 0xFFFF453A;
	static final int ORANGE = 0xFFFF9F0A;
	static final int BUBBLE_IN = 0xFF2C2C31;

	static final int[][] WALLPAPERS = {
			{0xFF1B2A49, 0xFF4A2C6D},
			{0xFF0F2027, 0xFF2C5364},
			{0xFF134E5E, 0xFF71B280},
			{0xFF42275A, 0xFF734B6D},
			{0xFFCB2D3E, 0xFFEF473A},
			{0xFF232526, 0xFF414345},
	};

	private static final DateTimeFormatter FMT_24 = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
	private static final DateTimeFormatter FMT_12 = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);
	private static final Map<String, Identifier> ICONS = new HashMap<>();

	private Ui() {
	}

	static Font font() {
		return Minecraft.getInstance().font;
	}

	static boolean in(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	static String time() {
		return LocalTime.now().format(Settings.get().use24h ? FMT_24 : FMT_12);
	}

	static int width(String s) {
		return font().width(s);
	}

	/** Longest prefix of s that fits in maxWidth pixels. */
	static String clip(String s, int maxWidth) {
		if (width(s) <= maxWidth) return s;
		int lo = 0, hi = s.length();
		while (lo < hi) {
			int mid = (lo + hi + 1) / 2;
			if (width(s.substring(0, mid)) <= maxWidth) lo = mid;
			else hi = mid - 1;
		}
		return s.substring(0, lo);
	}

	/** Clip with an ellipsis. */
	static String ellipsize(String s, int maxWidth) {
		if (width(s) <= maxWidth) return s;
		return clip(s, maxWidth - width("...")) + "...";
	}

	static List<String> wrap(String text, int maxWidth) {
		List<String> lines = new ArrayList<>();
		for (String para : text.split("\n", -1)) {
			StringBuilder line = new StringBuilder();
			for (String word : para.split(" ", -1)) {
				String candidate = line.length() == 0 ? word : line + " " + word;
				if (width(candidate) <= maxWidth) {
					line.setLength(0);
					line.append(candidate);
					continue;
				}
				if (line.length() > 0) {
					lines.add(line.toString());
					line.setLength(0);
				}
				String rest = word;
				while (width(rest) > maxWidth && !rest.isEmpty()) { // hard-break very long words
					String part = clip(rest, maxWidth);
					if (part.isEmpty()) part = rest.substring(0, 1);
					lines.add(part);
					rest = rest.substring(part.length());
				}
				line.append(rest);
			}
			lines.add(line.toString());
		}
		return lines;
	}

	// ------------------------------------------------------------ drawing

	static void text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
		g.text(font(), s, x, y, color, false);
	}

	static void textShadow(GuiGraphicsExtractor g, String s, int x, int y, int color) {
		g.text(font(), s, x, y, color, true);
	}

	static void centered(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
		g.text(font(), s, cx - width(s) / 2, y, color, false);
	}

	static void centeredShadow(GuiGraphicsExtractor g, String s, int cx, int y, int color) {
		g.text(font(), s, cx - width(s) / 2, y, color, true);
	}

	static void right(GuiGraphicsExtractor g, String s, int rightX, int y, int color) {
		g.text(font(), s, rightX - width(s), y, color, false);
	}

	static void big(GuiGraphicsExtractor g, String s, int cx, int y, float scale, int color, boolean shadow) {
		g.pose().pushMatrix();
		g.pose().translate((float) cx, (float) y);
		g.pose().scale(scale);
		g.text(font(), s, -width(s) / 2, 0, color, shadow);
		g.pose().popMatrix();
	}

	static void bigRight(GuiGraphicsExtractor g, String s, int rightX, int y, float scale, int color) {
		g.pose().pushMatrix();
		g.pose().translate((float) rightX, (float) y);
		g.pose().scale(scale);
		g.text(font(), s, -width(s), 0, color, false);
		g.pose().popMatrix();
	}

	static int lighten(int argb, int amount) {
		int a = argb >>> 24;
		int r = Math.min(255, ((argb >> 16) & 0xFF) + amount);
		int gr = Math.min(255, ((argb >> 8) & 0xFF) + amount);
		int b = Math.min(255, (argb & 0xFF) + amount);
		return (a << 24) | (r << 16) | (gr << 8) | b;
	}

	static int mix(int c1, int c2, float t) {
		int r = (int) (((c1 >> 16) & 0xFF) * (1 - t) + ((c2 >> 16) & 0xFF) * t);
		int g = (int) (((c1 >> 8) & 0xFF) * (1 - t) + ((c2 >> 8) & 0xFF) * t);
		int b = (int) ((c1 & 0xFF) * (1 - t) + (c2 & 0xFF) * t);
		return 0xFF000000 | (r << 16) | (g << 8) | b;
	}

	/** Vertical gradient built from 1-pixel rows. */
	static void gradient(GuiGraphicsExtractor g, int x, int y, int w, int h, int top, int bottom) {
		for (int i = 0; i < h; i++) g.fill(x, y + i, x + w, y + i + 1, mix(top, bottom, h <= 1 ? 0 : i / (float) (h - 1)));
	}

	static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
		for (int i = 0; i < r; i++) {
			double dy = r - i - 0.5;
			int inset = r - (int) Math.round(Math.sqrt(r * r - dy * dy));
			g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
			g.fill(x + inset, y + h - 1 - i, x + w - inset, y + h - i, color);
		}
		g.fill(x, y + r, x + w, y + h - r, color);
	}

	static void circle(GuiGraphicsExtractor g, int cx, int cy, int r, int color) {
		round(g, cx - r, cy - r, r * 2, r * 2, r, color);
	}

	static void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
		g.fill(x, y, x + w, y + 1, color);
		g.fill(x, y + h - 1, x + w, y + h, color);
		g.fill(x, y, x + 1, y + h, color);
		g.fill(x + w - 1, y, x + w, y + h, color);
	}

	static void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean hover, int color) {
		round(g, x, y, w, h, 3, hover ? lighten(color, 28) : color);
		centered(g, ellipsize(label, w - 4), x + w / 2, y + (h - font().lineHeight) / 2 + 1, WHITE);
	}

	static void badge(GuiGraphicsExtractor g, int rightX, int topY, int count) {
		if (count <= 0) return;
		String s = count > 99 ? "99+" : String.valueOf(count);
		int w = Math.max(10, width(s) + 6);
		round(g, rightX - w, topY, w, 10, 5, RED);
		centered(g, s, rightX - w / 2, topY + 1, WHITE);
	}

	static void dot(GuiGraphicsExtractor g, int x, int y, int color) {
		circle(g, x, y, 2, color);
	}

	static Identifier icon(String name) {
		return ICONS.computeIfAbsent(name, n -> Identifier.fromNamespaceAndPath("handset", "textures/ui/icons/" + n + ".png"));
	}

	static void drawIcon(GuiGraphicsExtractor g, String name, int x, int y) {
		g.blit(RenderPipelines.GUI_TEXTURED, icon(name), x, y, 0f, 0f, 28, 28, 28, 28);
	}

	static String duration(int seconds) {
		return seconds >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
				: String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
	}

	static String ago(long ts) {
		long s = Math.max(0, (System.currentTimeMillis() - ts) / 1000);
		if (s < 60) return "now";
		if (s < 3600) return (s / 60) + "m";
		if (s < 86400) return (s / 3600) + "h";
		return (s / 86400) + "d";
	}
}
