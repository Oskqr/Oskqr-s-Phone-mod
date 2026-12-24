package dev.handset.online;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Encrypts and decrypts call media frames. Each direction has its own key, nonces come from a counter that is
 * never reused, and a sliding window rejects replayed or duplicated frames.
 *
 * Frame: [1 byte version = 1][16 byte call id][4 byte sequence][ciphertext + 16 byte tag]
 * The header is authenticated but not encrypted. The relay needs the call id to route the frame.
 * Plaintext inside is: [1 byte kind][payload]. Kind 0 = audio, 1 = video.
 */
public final class CallCrypto {
	public static final byte KIND_AUDIO = 0;
	public static final byte KIND_VIDEO = 1;
	private static final int HEADER = 1 + 16 + 4;
	private static final int WINDOW = 64;

	public record Frame(byte kind, byte[] data) {
	}

	private final byte[] callId;
	private final byte[] sendKey;
	private final byte[] recvKey;
	private long sendSeq;
	private long maxSeq = -1;
	private long bitmap; // bit i set = (maxSeq - i) was seen

	public CallCrypto(byte[] sharedSecret, String callIdHex, String callerUuid, String calleeUuid, boolean iAmCaller) {
		this.callId = hexToBytes(callIdHex);
		byte[] okm = Crypto.hkdf(sharedSecret, callId, Crypto.utf8("hs-call-v1|" + callerUuid + "|" + calleeUuid), 64);
		byte[] callerToCallee = Arrays.copyOfRange(okm, 0, 32);
		byte[] calleeToCaller = Arrays.copyOfRange(okm, 32, 64);
		this.sendKey = iAmCaller ? callerToCallee : calleeToCaller;
		this.recvKey = iAmCaller ? calleeToCaller : callerToCallee;
	}

	public static byte[] hexToBytes(String hex) {
		if (hex.length() % 2 != 0) throw new IllegalArgumentException("bad hex");
		byte[] out = new byte[hex.length() / 2];
		for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
		return out;
	}

	private static byte[] nonce(long seq) {
		return ByteBuffer.allocate(12).putInt(0).putLong(seq).array();
	}

	public synchronized byte[] seal(byte kind, byte[] data) {
		if (sendSeq >= 0xFFFFFFFFL) throw new IllegalStateException("call too long, rekey needed");
		long seq = sendSeq++;
		byte[] header = ByteBuffer.allocate(HEADER).put((byte) 1).put(callId).putInt((int) seq).array();
		byte[] plain = new byte[1 + data.length];
		plain[0] = kind;
		System.arraycopy(data, 0, plain, 1, data.length);
		byte[] ct = Crypto.aeadSeal(sendKey, nonce(seq), header, plain);
		return Crypto.concat(header, ct);
	}

	/** Returns null for anything that is not a fresh, authentic frame for this call. */
	public synchronized Frame open(byte[] frame) {
		if (frame.length < HEADER + 16 + 1 || frame[0] != 1) return null;
		if (!Arrays.equals(Arrays.copyOfRange(frame, 1, 17), callId)) return null;
		long seq = ByteBuffer.wrap(frame, 17, 4).getInt() & 0xFFFFFFFFL;
		if (!fresh(seq)) return null;
		byte[] header = Arrays.copyOfRange(frame, 0, HEADER);
		byte[] plain = Crypto.aeadOpen(recvKey, nonce(seq), header, Arrays.copyOfRange(frame, HEADER, frame.length));
		if (plain == null || plain.length < 1) return null;
		markSeen(seq); // only after the tag verified, so forged frames cannot poison the window
		return new Frame(plain[0], Arrays.copyOfRange(plain, 1, plain.length));
	}

	private boolean fresh(long seq) {
		if (maxSeq < 0 || seq > maxSeq) return true;
		long behind = maxSeq - seq;
		return behind < WINDOW && (bitmap & (1L << behind)) == 0;
	}

	private void markSeen(long seq) {
		if (maxSeq < 0) {
			maxSeq = seq;
			bitmap = 1L;
		} else if (seq > maxSeq) {
			long shift = seq - maxSeq;
			bitmap = shift >= WINDOW ? 0 : bitmap << shift;
			bitmap |= 1L;
			maxSeq = seq;
		} else {
			bitmap |= 1L << (maxSeq - seq);
		}
	}
}
