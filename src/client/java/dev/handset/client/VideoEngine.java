package dev.handset.client;

import dev.handset.online.CallCrypto;
import dev.handset.online.VideoCodec;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Sends our game view as small JPEG frames (about 8 per second) and decodes everyone else's. */
final class VideoEngine {
	private final MediaSender sender;
	private final int maxBytes;
	private volatile boolean running;
	private final Map<String, BufferedImage> pending = new ConcurrentHashMap<>();
	private BufferedImage lastSent;

	/** maxBytes is lower for group calls, where every frame is sent to several people. */
	VideoEngine(MediaSender sender, int maxBytes) {
		this.sender = sender;
		this.maxBytes = maxBytes;
	}

	void start() {
		running = true;
		Thread t = new Thread(() -> {
			while (running) {
				BufferedImage frame = CaptureService.latestFrame;
				if (frame != null && frame != lastSent) {
					lastSent = frame;
					try {
						byte[] jpeg = VideoCodec.encodeToFit(frame, maxBytes);
						if (jpeg != null) sender.send(CallCrypto.KIND_VIDEO, jpeg);
					} catch (IOException ignored) {
						// skip frame
					}
				}
				try {
					Thread.sleep(125);
				} catch (InterruptedException e) {
					return;
				}
			}
		}, "handset-video");
		t.setDaemon(true);
		t.start();
	}

	void stop() {
		running = false;
		pending.clear();
	}

	void remove(String from) {
		pending.remove(from);
	}

	/** Relay thread. Decoding refuses anything oversized. */
	void onRemote(String from, byte[] jpeg) {
		BufferedImage img = VideoCodec.decode(jpeg);
		if (img != null) pending.put(from, img);
	}

	/** Main thread: the newest frame from this person that we have not shown yet, or null. */
	BufferedImage takeRemote(String from) {
		return pending.remove(from);
	}
}
