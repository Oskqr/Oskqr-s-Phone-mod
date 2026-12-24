package dev.handset.client;

import dev.handset.online.CallCrypto;
import dev.handset.online.JitterBuffer;
import dev.handset.online.VoiceCodec;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Microphone to Opus to the call, and everyone else's Opus to your speakers. Handles any number of speakers by
 * decoding each one separately and mixing. Runs on its own two threads. There is no echo cancellation,
 * so headphones give much better results.
 */
final class VoiceEngine {
	private static final AudioFormat FORMAT = new AudioFormat(48000f, 16, 1, true, false);
	private static final int FRAME_BYTES = VoiceCodec.FRAME_SAMPLES * 2;
	private static final long IDLE_DROP_MS = 15_000;

	private static final class Speaker {
		final JitterBuffer<byte[]> jitter = new JitterBuffer<>(3, 12);
		VoiceCodec codec; // created on the playback thread
		volatile float level;
		volatile long lastPacket = System.currentTimeMillis();
	}

	private final MediaSender sender;
	private final Map<String, Speaker> speakers = new ConcurrentHashMap<>();
	private volatile boolean running;
	private volatile boolean muted;
	private volatile float micLevel;
	private volatile String problem = "";
	private TargetDataLine mic;
	private SourceDataLine speaker;

	VoiceEngine(MediaSender sender) {
		this.sender = sender;
	}

	void setMuted(boolean m) {
		muted = m;
	}

	float micLevel() {
		return muted ? 0 : micLevel;
	}

	/** Loudness 0..1 of one remote speaker, for the "who is talking" meters. */
	float levelOf(String from) {
		Speaker s = speakers.get(from);
		return s == null ? 0 : s.level;
	}

	float remoteLevel() {
		float max = 0;
		for (Speaker s : speakers.values()) max = Math.max(max, s.level);
		return max;
	}

	String problem() {
		return problem;
	}

	void start() {
		running = true;
		Thread cap = new Thread(this::captureLoop, "handset-mic");
		Thread play = new Thread(this::playLoop, "handset-speaker");
		cap.setDaemon(true);
		play.setDaemon(true);
		cap.start();
		play.start();
	}

	void stop() {
		running = false;
		TargetDataLine m = mic;
		SourceDataLine s = speaker;
		if (m != null) m.close();
		if (s != null) s.close();
		speakers.clear();
	}

	void removeSpeaker(String from) {
		speakers.remove(from);
	}

	/** Called on the relay thread with [seq16][opus]. */
	void onAudio(String from, byte[] packet) {
		if (packet.length < 3 || packet.length > 1400) return;
		Speaker s = speakers.computeIfAbsent(from, k -> new Speaker());
		s.lastPacket = System.currentTimeMillis();
		s.jitter.offer(VoiceCodec.seqOf(packet), VoiceCodec.opusOf(packet));
	}

	private void captureLoop() {
		VoiceCodec codec;
		try {
			codec = new VoiceCodec();
			mic = (TargetDataLine) AudioSystem.getLine(new DataLine.Info(TargetDataLine.class, FORMAT));
			mic.open(FORMAT, FRAME_BYTES * 8);
			mic.start();
		} catch (LineUnavailableException | IllegalArgumentException | SecurityException | io.github.jaredmdobson.concentus.OpusException e) {
			problem = "No microphone available";
			return;
		}
		byte[] buf = new byte[FRAME_BYTES];
		short[] pcm = new short[VoiceCodec.FRAME_SAMPLES];
		int seq = 0;
		while (running) {
			int got = 0;
			while (got < FRAME_BYTES && running) {
				int n = mic.read(buf, got, FRAME_BYTES - got);
				if (n <= 0) break;
				got += n;
			}
			if (got < FRAME_BYTES) break;
			float gain = Settings.get().micGain / 10f;
			double sum = 0;
			for (int i = 0; i < pcm.length; i++) {
				int s = (short) ((buf[2 * i] & 0xFF) | (buf[2 * i + 1] << 8));
				s = Math.max(-32768, Math.min(32767, Math.round(s * gain)));
				pcm[i] = (short) s;
				sum += (double) s * s;
			}
			micLevel = (float) Math.min(1.0, Math.sqrt(sum / pcm.length) / 8000.0);
			if (muted) continue;
			try {
				sender.send(CallCrypto.KIND_AUDIO, VoiceCodec.pack(seq++ & 0xFFFF, codec.encode(pcm)));
			} catch (io.github.jaredmdobson.concentus.OpusException e) {
				// skip this frame
			}
		}
	}

	private void playLoop() {
		try {
			speaker = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, FORMAT));
			speaker.open(FORMAT, FRAME_BYTES * 4);
			speaker.start();
		} catch (LineUnavailableException | IllegalArgumentException | SecurityException e) {
			problem = "No speaker available";
			return;
		}
		byte[] out = new byte[FRAME_BYTES];
		int[] mix = new int[VoiceCodec.FRAME_SAMPLES];
		while (running) {
			java.util.Arrays.fill(mix, 0);
			long now = System.currentTimeMillis();
			for (Map.Entry<String, Speaker> e : speakers.entrySet()) {
				Speaker s = e.getValue();
				if (now - s.lastPacket > IDLE_DROP_MS) {
					speakers.remove(e.getKey());
					continue;
				}
				short[] pcm = null;
				try {
					if (s.codec == null) s.codec = new VoiceCodec(false);
					JitterBuffer.Result<byte[]> r = s.jitter.poll();
					switch (r.state()) {
						case DATA -> pcm = s.codec.decode(r.packet());
						case LOST -> pcm = s.codec.conceal();
						case WAIT -> { }
					}
				} catch (io.github.jaredmdobson.concentus.OpusException ex) {
					pcm = null;
				}
				if (pcm == null) {
					s.level = 0;
					continue;
				}
				double sum = 0;
				for (int i = 0; i < pcm.length; i++) {
					mix[i] += pcm[i];
					sum += (double) pcm[i] * pcm[i];
				}
				s.level = (float) Math.min(1.0, Math.sqrt(sum / pcm.length) / 8000.0);
			}
			float vol = Settings.get().volume / 10f;
			for (int i = 0; i < mix.length; i++) {
				int v = Math.max(-32768, Math.min(32767, Math.round(mix[i] * vol)));
				out[2 * i] = (byte) v;
				out[2 * i + 1] = (byte) (v >> 8);
			}
			speaker.write(out, 0, out.length); // blocks when the device buffer is full, which paces the loop
		}
	}
}
