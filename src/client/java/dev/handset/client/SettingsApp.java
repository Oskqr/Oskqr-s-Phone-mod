package dev.handset.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.Locale;

/** Online features (off by default), display and audio options, and a plain-language privacy note. */
final class SettingsApp extends App {
	private enum Focus { NONE, RELAY, PASS, NEWPASS }

	private final Hits hits = new Hits();
	private final TextField relayField = new TextField(200, false, false, "wss://relay.example.com/v1/ws");
	private final TextField passField = new TextField(64, true, false, "Passphrase (optional)");
	private final TextField newPassField = new TextField(64, true, false, "New passphrase (empty = none)");
	private Focus focus = Focus.NONE;
	private int scroll;
	private int contentHeight;

	SettingsApp(PhoneScreen host) {
		super(host, "settings", "Settings", "settings");
	}

	@Override
	void onOpen(String arg) {
		scroll = 0;
		focus = Focus.NONE;
		if (relayField.isEmpty()) relayField.set(Settings.get().relay);
	}

	@Override
	boolean capturesTyping() {
		return focus != Focus.NONE;
	}

	@Override
	boolean back() {
		if (focus != Focus.NONE) {
			focus = Focus.NONE;
			return true;
		}
		return false;
	}

	private TextField active() {
		return switch (focus) {
			case RELAY -> relayField;
			case PASS -> passField;
			case NEWPASS -> newPassField;
			default -> null;
		};
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		OnlineManager online = OnlineManager.get();
		Settings s = Settings.get();
		int bottom = y + h;
		int cy = y + 4 - scroll;
		int fw = w - 6;

		Ui.text(g, "Settings", x + 4, cy, Ui.WHITE);
		cy += 14;

		// ---- online
		cy = heading(g, "Online features", x, cy);
		OnlineManager.Status st = online.status();
		int statusColor = st == OnlineManager.Status.ONLINE ? Ui.GREEN : st == OnlineManager.Status.ERROR ? Ui.RED : st == OnlineManager.Status.CONNECTING ? Ui.ORANGE : Ui.DIM;
		Ui.dot(g, x + 7, cy + 4, statusColor);
		for (String line : Ui.wrap(online.statusText(), w - 20)) {
			Ui.text(g, line, x + 14, cy, Ui.GRAY);
			cy += 10;
		}
		cy += 3;

		if (!s.online) {
			for (String line : Ui.wrap("Messages and calls need a relay server run by you or someone you trust. Nothing connects until you turn this on.", fw)) {
				Ui.text(g, line, x + 4, cy, Ui.DIM);
				cy += 10;
			}
			cy += 3;
			cy = field(g, relayField, Focus.RELAY, x, cy, fw, y, bottom);
			cy = field(g, passField, Focus.PASS, x, cy, fw, y, bottom);
			cy = action(g, "Turn on and connect", Ui.GREEN, x, cy, fw, y, bottom, mx, my, () -> {
				String relay = relayField.text().strip();
				if (relay.isEmpty()) {
					online.toast("Enter the relay address first");
					return;
				}
				s.online = true;
				s.relay = relay;
				Settings.save();
				online.connect(passField.chars());
				passField.clear();
				focus = Focus.NONE;
			});
		} else {
			if (st == OnlineManager.Status.LOCKED) {
				cy = field(g, passField, Focus.PASS, x, cy, fw, y, bottom);
				cy = action(g, "Unlock", Ui.GREEN, x, cy, fw, y, bottom, mx, my, () -> {
					online.connect(passField.chars());
					passField.clear();
					focus = Focus.NONE;
				});
			} else if (st == OnlineManager.Status.ERROR) {
				cy = action(g, "Retry now", Ui.ORANGE, x, cy, fw, y, bottom, mx, my, online::retryNow);
			}
			Ui.text(g, Ui.ellipsize(s.relay, fw), x + 4, cy, Ui.DIM);
			cy += 13;
			if (online.hasIdentity()) {
				cy = field(g, newPassField, Focus.NEWPASS, x, cy, fw, y, bottom);
				cy = action(g, "Set key passphrase", Ui.BLUE, x, cy, fw, y, bottom, mx, my, () -> {
					boolean ok = online.setPassphrase(newPassField.chars());
					if (ok) online.toast(newPassField.isEmpty() ? "Passphrase removed" : "Passphrase set");
					newPassField.clear();
					focus = Focus.NONE;
				});
			}
			cy = action(g, "Turn off", Ui.RED, x, cy, fw, y, bottom, mx, my, () -> {
				s.online = false;
				Settings.save();
				online.disconnect();
			});
		}
		cy += 6;

		// ---- display
		cy = heading(g, "Display", x, cy);
		int sw = (w - 4) / Ui.WALLPAPERS.length;
		for (int i = 0; i < Ui.WALLPAPERS.length; i++) {
			int bx = x + 2 + i * sw;
			final int idx = i;
			Ui.gradient(g, bx, cy, sw - 2, 22, Ui.WALLPAPERS[i][0], Ui.WALLPAPERS[i][1]);
			if (i == s.wallpaper) Ui.outline(g, bx - 1, cy - 1, sw, 24, Ui.WHITE);
			hits.add(bx, cy, sw - 2, 22, y, bottom, () -> {
				s.wallpaper = idx;
				Settings.save();
			});
		}
		cy += 28;
		cy = action(g, s.use24h ? "Clock: 24-hour" : "Clock: 12-hour", Ui.PANEL_HI, x, cy, fw, y, bottom, mx, my, () -> {
			s.use24h = !s.use24h;
			Settings.save();
		});
		cy += 6;

		// ---- audio
		cy = heading(g, "Calls", x, cy);
		cy = stepper(g, "Microphone", s.micGain, x, cy, w, y, bottom, mx, my, d -> s.micGain = Math.max(0, Math.min(30, s.micGain + d)));
		cy = stepper(g, "Volume", s.volume, x, cy, w, y, bottom, mx, my, d -> s.volume = Math.max(0, Math.min(20, s.volume + d)));
		Ui.text(g, "Use headphones: there is no echo", x + 4, cy, Ui.DIM);
		cy += 10;
		Ui.text(g, "cancellation.", x + 4, cy, Ui.DIM);
		cy += 16;

		// ---- privacy
		cy = heading(g, "Privacy", x, cy);
		List<String> lines = Ui.wrap("Message text and call audio/video are end-to-end encrypted. The relay sees who talks to whom and when, plus your IP address. Your Minecraft login token is never sent to it. Compare safety numbers in Contacts to be sure of who you are talking to.", fw);
		for (String line : lines) {
			Ui.text(g, line, x + 4, cy, Ui.DIM);
			cy += 10;
		}
		cy += 8;
		Ui.text(g, "Handset 1.0", x + 4, cy, Ui.DIM);
		cy += 14;
		contentHeight = cy + scroll - y;
	}

	private int heading(GuiGraphicsExtractor g, String title, int x, int cy) {
		Ui.text(g, title, x + 4, cy, Ui.ORANGE);
		return cy + 12;
	}

	private int field(GuiGraphicsExtractor g, TextField f, Focus which, int x, int cy, int fw, int top, int bottom) {
		f.draw(g, x + 3, cy, fw, 16, focus == which);
		hits.add(x + 3, cy, fw, 16, top, bottom, () -> focus = which);
		return cy + 20;
	}

	private int action(GuiGraphicsExtractor g, String label, int color, int x, int cy, int fw, int top, int bottom, int mx, int my, Runnable r) {
		Ui.button(g, x + 3, cy, fw, 15, label, Ui.in(mx, my, x + 3, cy, fw, 15), color);
		hits.add(x + 3, cy, fw, 15, top, bottom, r);
		return cy + 19;
	}

	private interface IntConsumer {
		void accept(int d);
	}

	private int stepper(GuiGraphicsExtractor g, String label, int value, int x, int cy, int w, int top, int bottom, int mx, int my, IntConsumer change) {
		Ui.text(g, label, x + 4, cy + 3, Ui.WHITE);
		Ui.centered(g, String.format(Locale.ROOT, "%.1fx", value / 10f), x + w - 44, cy + 3, Ui.GRAY);
		Ui.button(g, x + w - 70, cy, 14, 13, "-", Ui.in(mx, my, x + w - 70, cy, 14, 13), Ui.PANEL_HI);
		hits.add(x + w - 70, cy, 14, 13, top, bottom, () -> {
			change.accept(-2);
			Settings.save();
		});
		Ui.button(g, x + w - 18, cy, 14, 13, "+", Ui.in(mx, my, x + w - 18, cy, 14, 13), Ui.PANEL_HI);
		hits.add(x + w - 18, cy, 14, 13, top, bottom, () -> {
			change.accept(2);
			Settings.save();
		});
		return cy + 17;
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		Focus before = focus;
		focus = Focus.NONE; // a click elsewhere drops focus; clicking a field sets it again
		if (hits.click(mx, my)) return true;
		focus = before == Focus.NONE ? Focus.NONE : Focus.NONE;
		return false;
	}

	@Override
	boolean key(int key) {
		TextField f = active();
		if (f == null) return false;
		if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
			focus = Focus.NONE;
			return true;
		}
		return f.key(key);
	}

	@Override
	boolean typed(String s) {
		TextField f = active();
		if (f == null) return false;
		f.type(s);
		return true;
	}

	@Override
	boolean scroll(double dy) {
		scroll = Math.max(0, scroll - (int) Math.signum(dy) * 16);
		return true;
	}
}
