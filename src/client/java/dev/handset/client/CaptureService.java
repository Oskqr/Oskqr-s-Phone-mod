package dev.handset.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.handset.online.VideoCodec;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.network.chat.Component;

import java.awt.image.BufferedImage;
import java.io.IOException;

/**
 * Grabs pictures of the game. Two jobs: a slow stream of small frames for video calls (the "camera" is
 * your game view), and full photos for the Camera app. For photos the phone closes first so the picture
 * is of the world rather than of the phone screen.
 */
final class CaptureService {
	private enum PhotoState { IDLE, WAITING, SHOT }

	static volatile BufferedImage latestFrame; // 256x144, what video calls send

	private static boolean frameInFlight;
	private static int frameTimer;
	private static int inFlightTicks;

	private static PhotoState photo = PhotoState.IDLE;
	private static int waitTicks;
	private static boolean restoreCamera;
	private static CameraType previousCamera;

	/** Selfie mode for video calls: the game camera is held in front-view so the frames we send show our own face. */
	private static boolean selfieVideo;
	private static CameraType videoPreviousCamera;

	private CaptureService() {
	}

	static boolean selfieVideo() {
		return selfieVideo;
	}

	/**
	 * Turns video-call selfie mode on or off. While it is on, the game camera is switched to the front view,
	 * and the previous view comes back when it is turned off, the call ends, or you leave the world.
	 */
	static void setSelfieVideo(boolean on) {
		Minecraft mc = Minecraft.getInstance();
		if (on == selfieVideo || mc.options == null) return;
		if (on) {
			videoPreviousCamera = mc.options.getCameraType();
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
		} else if (videoPreviousCamera != null) {
			mc.options.setCameraType(videoPreviousCamera);
		}
		selfieVideo = on;
	}

	static boolean photoBusy() {
		return photo != PhotoState.IDLE;
	}

	static void requestPhoto(boolean selfie) {
		if (photo != PhotoState.IDLE) return;
		Minecraft mc = Minecraft.getInstance();
		mc.gui.setScreen(null);
		if (selfie) {
			previousCamera = mc.options.getCameraType();
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
			restoreCamera = true;
		}
		photo = PhotoState.WAITING;
		waitTicks = 4; // let a couple of frames render without the phone on screen
	}

	static void tick(boolean wantVideoFrames) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			photo = PhotoState.IDLE;
			if (selfieVideo) setSelfieVideo(false);
			return;
		}
		if (selfieVideo && !wantVideoFrames) setSelfieVideo(false); // call ended or video stopped
		if (photo == PhotoState.WAITING && --waitTicks <= 0) {
			photo = PhotoState.SHOT;
			Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), 2, image -> {
				BufferedImage img = toImage(image);
				mc.execute(() -> finishPhoto(img));
			});
			return;
		}
		if (frameInFlight && ++inFlightTicks > 60) frameInFlight = false;
		if (wantVideoFrames && !frameInFlight && photo == PhotoState.IDLE && mc.gui.screen() == null && ++frameTimer >= 3) {
			frameTimer = 0;
			frameInFlight = true;
			inFlightTicks = 0;
			Screenshot.takeScreenshot(mc.gameRenderer.mainRenderTarget(), 4, image -> {
				BufferedImage img = toImage(image);
				latestFrame = VideoCodec.scale(img, 256, 144);
				frameInFlight = false;
			});
		}
	}

	private static void finishPhoto(BufferedImage img) {
		Minecraft mc = Minecraft.getInstance();
		if (restoreCamera) {
			mc.options.setCameraType(previousCamera);
			restoreCamera = false;
		}
		photo = PhotoState.IDLE;
		try {
			String name = PhotoStore.savePng(img);
			Sfx.shutter();
			mc.gui.setScreen(new PhoneScreen("photos", name));
		} catch (IOException e) {
			mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: could not save the photo (" + e.getMessage() + ")"));
		}
	}

	/** Copies the pixels out and releases the native image. */
	private static BufferedImage toImage(NativeImage image) {
		try {
			int w = image.getWidth();
			int h = image.getHeight();
			BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) out.setRGB(x, y, image.getPixel(x, y) & 0xFFFFFF);
			}
			return out;
		} finally {
			image.close();
		}
	}
}
