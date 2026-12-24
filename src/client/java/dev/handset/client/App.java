package dev.handset.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** One app. The x, y, w, h passed in always describe the app's content area inside the phone screen. */
abstract class App {
	final String id;
	final String name;
	final String icon;
	final PhoneScreen host;

	App(PhoneScreen host, String id, String name, String icon) {
		this.host = host;
		this.id = id;
		this.name = name;
		this.icon = icon;
	}

	/** Called when the app is opened, with an optional argument (for example a photo name or a player id). */
	void onOpen(String arg) {
	}

	abstract void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my);

	boolean click(int x, int y, int w, int h, int mx, int my) {
		return false;
	}

	boolean key(int key) {
		return false;
	}

	boolean typed(String s) {
		return false;
	}

	boolean scroll(double dy) {
		return false;
	}

	boolean capturesTyping() {
		return false;
	}

	/** Escape was pressed. Return true if the app handled it itself (for example by leaving a sub-page). */
	boolean back() {
		return false;
	}

	void onClose() {
	}

	int badge() {
		return 0;
	}
}
