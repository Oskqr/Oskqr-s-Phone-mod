package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

final class Sfx {
	private Sfx() {
	}

	private static void play(SoundEvent event, float pitch, float volume) {
		Minecraft mc = Minecraft.getInstance();
		mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, volume));
	}

	static void click() {
		play(SoundEvents.UI_BUTTON_CLICK.value(), 1.0f, 0.7f);
	}

	/** One note of the ringtone. */
	static void ring(int step) {
		play(SoundEvents.NOTE_BLOCK_CHIME.value(), step % 2 == 0 ? 1.26f : 1.0f, 1.0f);
	}

	static void ding() {
		play(SoundEvents.NOTE_BLOCK_BELL.value(), 1.4f, 0.8f);
	}

	static void shutter() {
		play(SoundEvents.UI_BUTTON_CLICK.value(), 0.6f, 1.0f);
	}
}
