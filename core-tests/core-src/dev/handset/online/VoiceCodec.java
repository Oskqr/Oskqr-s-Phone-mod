package dev.handset.online;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusDecoder;
import io.github.jaredmdobson.concentus.OpusEncoder;
import io.github.jaredmdobson.concentus.OpusException;
import io.github.jaredmdobson.concentus.OpusSignal;

import java.util.Arrays;

/** 48 kHz mono Opus in 20 ms frames, plus the tiny packet header (16-bit sequence number) we put in front. */
public final class VoiceCodec {
	public static final int SAMPLE_RATE = 48000;
	public static final int FRAME_SAMPLES = 960; // 20 ms

	private final OpusEncoder encoder;
	private final OpusDecoder decoder;
	private final byte[] scratch = new byte[1275];

	public VoiceCodec() throws OpusException {
		this(true);
	}

	/** withEncoder=false makes a decode-only instance (used for each remote speaker in a group call). */
	public VoiceCodec(boolean withEncoder) throws OpusException {
		if (withEncoder) {
			encoder = new OpusEncoder(SAMPLE_RATE, 1, OpusApplication.OPUS_APPLICATION_VOIP);
			encoder.setBitrate(24_000);
			encoder.setSignalType(OpusSignal.OPUS_SIGNAL_VOICE);
			encoder.setComplexity(5);
		} else {
			encoder = null;
		}
		decoder = new OpusDecoder(SAMPLE_RATE, 1);
	}

	public synchronized byte[] encode(short[] pcm) throws OpusException {
		if (encoder == null) throw new IllegalStateException("decode-only codec");
		if (pcm.length != FRAME_SAMPLES) throw new IllegalArgumentException("need exactly " + FRAME_SAMPLES + " samples");
		int n = encoder.encode(pcm, 0, FRAME_SAMPLES, scratch, 0, scratch.length);
		return Arrays.copyOf(scratch, n);
	}

	public synchronized short[] decode(byte[] opus) throws OpusException {
		short[] out = new short[FRAME_SAMPLES];
		decoder.decode(opus, 0, opus.length, out, 0, FRAME_SAMPLES, false);
		return out;
	}

	/** Fills in for a packet that never arrived. */
	public synchronized short[] conceal() throws OpusException {
		short[] out = new short[FRAME_SAMPLES];
		decoder.decode(null, 0, 0, out, 0, FRAME_SAMPLES, false);
		return out;
	}

	public static byte[] pack(int seq16, byte[] opus) {
		byte[] out = new byte[2 + opus.length];
		out[0] = (byte) (seq16 >> 8);
		out[1] = (byte) seq16;
		System.arraycopy(opus, 0, out, 2, opus.length);
		return out;
	}

	public static int seqOf(byte[] packet) {
		return ((packet[0] & 0xFF) << 8) | (packet[1] & 0xFF);
	}

	public static byte[] opusOf(byte[] packet) {
		return Arrays.copyOfRange(packet, 2, packet.length);
	}
}
