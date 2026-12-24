package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** A minimal text box. The owning app feeds it typed characters and key presses while it is focused. */
final class TextField {
	private final StringBuilder sb = new StringBuilder();
	private final int max;
	private final boolean secret;
	private final boolean multiline;
	private final String hint;

	TextField(int max, boolean secret, boolean multiline, String hint) {
		this.max = max;
		this.secret = secret;
		this.multiline = multiline;
		this.hint = hint;
	}

	String text() {
		return sb.toString();
	}

	char[] chars() {
		char[] c = new char[sb.length()];
		sb.getChars(0, sb.length(), c, 0);
		return c;
	}

	boolean isEmpty() {
		return sb.length() == 0;
	}

	void clear() {
		sb.setLength(0);
	}

	void set(String s) {
		sb.setLength(0);
		sb.append(s.length() > max ? s.substring(0, max) : s);
	}

	void type(String s) {
		for (int i = 0; i < s.length() && sb.length() < max; i++) {
			char c = s.charAt(i);
			if (c == '\n' && !multiline) continue;
			if (c < ' ' && c != '\n') continue;
			sb.append(c);
		}
	}

	/** Returns true if the key was used. Enter is left to the caller unless the field is multiline. */
	boolean key(int key) {
		if (key == GLFW.GLFW_KEY_BACKSPACE) {
			if (sb.length() > 0) sb.setLength(sb.length() - 1);
			return true;
		}
		if (key == GLFW.GLFW_KEY_V && Minecraft.getInstance().hasControlDown()) {
			type(Minecraft.getInstance().keyboardHandler.getClipboard());
			return true;
		}
		if (multiline && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
			type("\n");
			return true;
		}
		return false;
	}

	void draw(GuiGraphicsExtractor g, int x, int y, int w, int h, boolean focused) {
		Ui.round(g, x, y, w, h, 3, Ui.PANEL_HI);
		if (focused) Ui.outline(g, x, y, w, h, 0x880A84FF);
		boolean caret = focused && ((System.currentTimeMillis() / 500) & 1) == 0;
		String shown = secret ? "*".repeat(sb.length()) : sb.toString();
		if (shown.isEmpty()) {
			if (!focused || !caret) Ui.text(g, Ui.ellipsize(hint, w - 8), x + 4, y + 3 + (multiline ? 0 : (h - 14) / 2), Ui.DIM);
			if (caret) Ui.text(g, "|", x + 4, y + 3 + (multiline ? 0 : (h - 14) / 2), Ui.WHITE);
			return;
		}
		if (!multiline) {
			String line = shown;
			while (line.length() > 1 && Ui.width(line + "|") > w - 8) line = line.substring(1);
			Ui.text(g, line + (caret ? "|" : ""), x + 4, y + (h - 8) / 2, Ui.WHITE);
			return;
		}
		List<String> lines = Ui.wrap(shown + (caret ? "|" : ""), w - 8);
		int fit = Math.max(1, (h - 4) / 10);
		for (int i = Math.max(0, lines.size() - fit), row = 0; i < lines.size(); i++, row++) {
			Ui.text(g, lines.get(i), x + 4, y + 3 + row * 10, Ui.WHITE);
		}
	}
}
