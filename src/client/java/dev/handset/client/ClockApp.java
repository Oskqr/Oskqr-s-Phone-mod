package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Clock with the in-game time, plus stopwatch, timer and an alarm (these keep running when the phone is closed). */
final class ClockApp extends App {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH);
	private static final String[] TABS = {"Clock", "Stopwatch", "Timer", "Alarm"};

	private final Hits hits = new Hits();
	private int tab;

	ClockApp(PhoneScreen host) {
		super(host, "clock", "Clock", "clock");
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		int tw = (w - 4) / 4;
		for (int i = 0; i < 4; i++) {
			final int idx = i;
			hits.button(g, x + 2 + i * tw, y + 2, tw - 1, 12, TABS[i].length() > 6 && tw < 34 ? TABS[i].substring(0, 5) : TABS[i], i == tab ? Ui.ORANGE : Ui.PANEL_HI, mx, my, () -> tab = idx);
		}
		switch (tab) {
			case 0 -> world(g, x, y + 20, w);
			case 1 -> stopwatch(g, x, y + 20, w, mx, my);
			case 2 -> timer(g, x, y + 20, w, mx, my);
			default -> alarm(g, x, y + 20, w, mx, my);
		}
	}

	private void world(GuiGraphicsExtractor g, int x, int y, int w) {
		int cx = x + w / 2;
		Ui.big(g, Ui.time(), cx, y + 8, 2.5f, Ui.WHITE, false);
		Ui.centered(g, LocalDate.now().format(DATE), cx, y + 36, Ui.GRAY);
		g.fill(x + 8, y + 54, x + w - 8, y + 55, 0x44FFFFFF);
		Ui.centered(g, "In-game", cx, y + 62, Ui.GRAY);
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) return;
		long t = Math.floorMod(level.getDefaultClockTime(), 24000L);
		int hour = (int) ((t / 1000 + 6) % 24);
		int minute = (int) ((t % 1000) * 60 / 1000);
		long day = level.getDefaultClockTime() / 24000L + 1;
		Ui.big(g, String.format(Locale.ROOT, "%02d:%02d", hour, minute), cx, y + 76, 2f, Ui.WHITE, false);
		Ui.centered(g, "Day " + day, cx, y + 98, Ui.WHITE);
	}

	private void stopwatch(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
		long ms = ClockState.stopwatchMs();
		String s = String.format(Locale.ROOT, "%02d:%02d.%02d", ms / 60000, ms / 1000 % 60, ms / 10 % 100);
		Ui.big(g, s, x + w / 2, y + 20, 2f, Ui.WHITE, false);
		int bw = (w - 10) / 2;
		hits.button(g, x + 2, y + 56, bw, 16, ClockState.swRunning ? "Stop" : "Start", ClockState.swRunning ? Ui.RED : Ui.GREEN, mx, my, ClockState::stopwatchToggle);
		hits.button(g, x + 4 + bw, y + 56, bw, 16, "Reset", Ui.PANEL_HI, mx, my, ClockState::stopwatchReset);
	}

	private void timer(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
		int left = ClockState.timerLeftSeconds();
		Ui.big(g, Ui.duration(left), x + w / 2, y + 20, 2.5f, ClockState.timerRinging ? Ui.RED : Ui.WHITE, false);
		boolean running = ClockState.timerEnd != 0;
		if (!running) {
			int bw = (w - 10) / 3;
			hits.button(g, x + 2, y + 52, bw, 14, "-1m", Ui.PANEL_HI, mx, my, () -> ClockState.timerSet = Math.max(10, ClockState.timerSet - 60));
			hits.button(g, x + 4 + bw, y + 52, bw, 14, "+10s", Ui.PANEL_HI, mx, my, () -> ClockState.timerSet = Math.min(3600 * 3, ClockState.timerSet + 10));
			hits.button(g, x + 6 + 2 * bw, y + 52, bw, 14, "+1m", Ui.PANEL_HI, mx, my, () -> ClockState.timerSet = Math.min(3600 * 3, ClockState.timerSet + 60));
		}
		hits.button(g, x + 2, y + 72, w - 4, 16, running ? (ClockState.timerRinging ? "Silence" : "Cancel") : "Start", running ? Ui.RED : Ui.GREEN, mx, my, () -> {
			if (running) {
				if (ClockState.timerRinging) ClockState.silence();
				ClockState.timerStop();
			} else ClockState.timerStart();
		});
	}

	private void alarm(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
		int hh = ClockState.alarmMinutes / 60;
		int mm = ClockState.alarmMinutes % 60;
		Ui.big(g, String.format(Locale.ROOT, "%02d:%02d", hh, mm), x + w / 2, y + 18, 2.5f, ClockState.alarmOn ? Ui.WHITE : Ui.GRAY, false);
		int bw = (w - 12) / 4;
		hits.button(g, x + 2, y + 50, bw, 14, "H-", Ui.PANEL_HI, mx, my, () -> ClockState.alarmMinutes = Math.floorMod(ClockState.alarmMinutes - 60, 1440));
		hits.button(g, x + 4 + bw, y + 50, bw, 14, "H+", Ui.PANEL_HI, mx, my, () -> ClockState.alarmMinutes = Math.floorMod(ClockState.alarmMinutes + 60, 1440));
		hits.button(g, x + 6 + 2 * bw, y + 50, bw, 14, "M-", Ui.PANEL_HI, mx, my, () -> ClockState.alarmMinutes = Math.floorMod(ClockState.alarmMinutes - 5, 1440));
		hits.button(g, x + 8 + 3 * bw, y + 50, bw, 14, "M+", Ui.PANEL_HI, mx, my, () -> ClockState.alarmMinutes = Math.floorMod(ClockState.alarmMinutes + 5, 1440));
		hits.button(g, x + 2, y + 72, w - 4, 16, ClockState.alarmOn ? "Alarm on" : "Alarm off", ClockState.alarmOn ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> ClockState.alarmOn = !ClockState.alarmOn);
		if (ClockState.timerRinging) hits.button(g, x + 2, y + 92, w - 4, 16, "Silence", Ui.RED, mx, my, ClockState::silence);
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}
}
