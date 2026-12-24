package dev.handset.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.List;

/**
 * Clickable regions registered while drawing, so what you see is always exactly what you can click.
 * Call clear() at the start of render, add regions as things are drawn, and click() from the click handler.
 */
final class Hits {
	private record Hit(int x, int y, int w, int h, Runnable action) {
	}

	private final List<Hit> hits = new ArrayList<>();

	void clear() {
		hits.clear();
	}

	void add(int x, int y, int w, int h, Runnable action) {
		hits.add(new Hit(x, y, w, h, action));
	}

	/** Like add, but the region is cut to a visible window (for scrolling lists). */
	void add(int x, int y, int w, int h, int clipTop, int clipBottom, Runnable action) {
		int top = Math.max(y, clipTop);
		int bottom = Math.min(y + h, clipBottom);
		if (bottom > top) hits.add(new Hit(x, top, w, bottom - top, action));
	}

	boolean click(int mx, int my) {
		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit h = hits.get(i);
			if (Ui.in(mx, my, h.x, h.y, h.w, h.h)) {
				Sfx.click();
				h.action.run();
				return true;
			}
		}
		return false;
	}

	/** Draws a button and makes it clickable. */
	void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, int color, int mx, int my, Runnable action) {
		Ui.button(g, x, y, w, h, label, Ui.in(mx, my, x, y, w, h), color);
		add(x, y, w, h, action);
	}
}
