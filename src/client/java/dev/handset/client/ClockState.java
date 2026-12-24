package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;

/** Stopwatch, timer and alarm. Lives outside the app so they keep running (and can ring) with the phone closed. */
final class ClockState {
	static boolean swRunning;
	static long swStart;     // wall-clock ms when it was last started
	static long swElapsed;   // ms accumulated before the last start

	static long timerEnd;    // wall-clock ms, 0 = not running
	static int timerSet = 60;
	static boolean timerRinging;

	static boolean alarmOn;
	static int alarmMinutes = 7 * 60; // minutes after midnight
	private static int lastAlarmDay = -1;
	private static int ringTick;

	private ClockState() {
	}

	static long stopwatchMs() {
		return swElapsed + (swRunning ? System.currentTimeMillis() - swStart : 0);
	}

	static void stopwatchToggle() {
		if (swRunning) {
			swElapsed += System.currentTimeMillis() - swStart;
			swRunning = false;
		} else {
			swStart = System.currentTimeMillis();
			swRunning = true;
		}
	}

	static void stopwatchReset() {
		swRunning = false;
		swElapsed = 0;
	}

	static void timerStart() {
		timerEnd = System.currentTimeMillis() + timerSet * 1000L;
		timerRinging = false;
	}

	static void timerStop() {
		timerEnd = 0;
		timerRinging = false;
	}

	static int timerLeftSeconds() {
		return timerEnd == 0 ? timerSet : (int) Math.max(0, (timerEnd - System.currentTimeMillis() + 999) / 1000);
	}

	static void tick() {
		Minecraft mc = Minecraft.getInstance();
		if (timerEnd != 0 && !timerRinging && System.currentTimeMillis() >= timerEnd) {
			timerRinging = true;
			ringTick = 0;
			mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: timer finished"));
		}
		if (alarmOn) {
			LocalTime now = LocalTime.now();
			int day = java.time.LocalDate.now().getDayOfYear();
			if (now.getHour() * 60 + now.getMinute() == alarmMinutes && lastAlarmDay != day) {
				lastAlarmDay = day;
				timerRinging = true;
				ringTick = 0;
				mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: alarm"));
			}
		}
		if (timerRinging && ringTick++ % 10 == 0) Sfx.ring(ringTick / 10);
		if (timerRinging && ringTick > 400) timerRinging = false; // rings for about 20 seconds
	}

	static void silence() {
		timerRinging = false;
		if (timerEnd != 0 && System.currentTimeMillis() >= timerEnd) timerEnd = 0;
	}
}
