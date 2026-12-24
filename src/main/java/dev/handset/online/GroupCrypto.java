package dev.handset.online;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Media encryption for group calls using per-sender keys.
 *
 * Every member has their own random root key and encrypts everything they send with a key derived from it. They hand
 * that root key privately to each other member (sealed to that member's public key, see Envelopes). The relay
 * only ever sees ciphertext. When someone leaves, every remaining member starts a new "epoch" with a fresh root
 * key, so the person who left cannot read anything sent afterwards.
 *
 * Frame: [3][16 byte call id][1 byte sender slot][1 byte epoch][4 byte sequence][ciphertext + 16 byte tag]
 * The header is authenticated. Plaintext inside is [1 byte kind][payload], kind 0 = audio, 1 = video.
 */
public final class GroupCrypto {
	public static final byte VERSION = 3;
	public static final int HEADER = 1 + 16 + 1 + 1 + 4;

	public record Frame(int slot, byte kind, byte[] data) {
	}

	private static final class Inbound {
		final String uuid;
		final int epoch;
		final byte[] key;
		final ReplayWindow window = new ReplayWindow();

		Inbound(String uuid, int epoch, byte[] key) {
			this.uuid = uuid;
			this.epoch = epoch;
			this.key = key;
		}
	}

	private final byte[] callId;
	private final String myUuid;
	private int mySlot = -1;
	private int epoch;
	private byte[] root;
	private byte[] sendKey;
	private long sendSeq;
	/** slot -> up to two newest epochs (the extra one covers frames still in flight during a key change). */
	private final Map<Integer, Map<Integer, Inbound>> inbound = new HashMap<>();

	public GroupCrypto(String callIdHex, String myUuid) {
		this.callId = CallCrypto.hexToBytes(callIdHex);
		this.myUuid = myUuid;
		this.epoch = 0;
		newRoot();
	}

	private void newRoot() {
		root = Crypto.random(32);
		sendKey = derive(root, myUuid, epoch);
		sendSeq = 0;
	}

	private byte[] derive(byte[] rootKey, String uuid, int ep) {
		return Crypto.hkdf(rootKey, callId, Crypto.utf8("hs-group-v1|" + uuid + "|" + ep), 32);
	}

	public synchronized void setMySlot(int slot) {
		this.mySlot = slot;
	}

	public synchronized int mySlot() {
		return mySlot;
	}

	public synchronized int epoch() {
		return epoch;
	}

	public synchronized byte[] rootKey() {
		return root.clone();
	}

	/** Start a new epoch with a fresh key. Call when membership shrinks, then redistribute rootKey(). */
	public synchronized void rotate() {
		epoch = (epoch + 1) & 0xFF;
		newRoot();
	}

	public synchronized void addInbound(int slot, String peerUuid, int peerEpoch, byte[] peerRoot) {
		Map<Integer, Inbound> byEpoch = inbound.computeIfAbsent(slot, k -> new HashMap<>());
		if (byEpoch.containsKey(peerEpoch) && byEpoch.get(peerEpoch).uuid.equals(peerUuid)) return; // already have it
		byEpoch.put(peerEpoch, new Inbound(peerUuid, peerEpoch, derive(peerRoot, peerUuid, peerEpoch)));
		while (byEpoch.size() > 2) {
			int oldest = -1;
			int newest = peerEpoch;
			for (int e : byEpoch.keySet()) {
				if (e == newest) continue;
				if (oldest < 0 || ((newest - e) & 0xFF) > ((newest - oldest) & 0xFF)) oldest = e;
			}
			byEpoch.remove(oldest);
		}
	}

	public synchronized void removeSlot(int slot) {
		inbound.remove(slot);
	}

	public synchronized byte[] seal(byte kind, byte[] data) {
		if (mySlot < 0) throw new IllegalStateException("not in the call yet");
		if (sendSeq >= 0xFFFFFFFFL) throw new IllegalStateException("sequence exhausted, rotate");
		long seq = sendSeq++;
		byte[] header = ByteBuffer.allocate(HEADER).put(VERSION).put(callId).put((byte) mySlot).put((byte) epoch).putInt((int) seq).array();
		byte[] plain = new byte[1 + data.length];
		plain[0] = kind;
		System.arraycopy(data, 0, plain, 1, data.length);
		return Crypto.concat(header, Crypto.aeadSeal(sendKey, nonce(seq), header, plain));
	}

	/** Returns null for anything that is not a fresh, authentic frame from a member whose key we hold. */
	public synchronized Frame open(byte[] frame) {
		if (frame.length < HEADER + 17 || frame[0] != VERSION) return null;
		if (!Arrays.equals(Arrays.copyOfRange(frame, 1, 17), callId)) return null;
		int slot = frame[17] & 0xFF;
		int ep = frame[18] & 0xFF;
		long seq = ByteBuffer.wrap(frame, 19, 4).getInt() & 0xFFFFFFFFL;
		Map<Integer, Inbound> byEpoch = inbound.get(slot);
		Inbound in = byEpoch == null ? null : byEpoch.get(ep);
		if (in == null || !in.window.fresh(seq)) return null;
		byte[] header = Arrays.copyOfRange(frame, 0, HEADER);
		byte[] plain = Crypto.aeadOpen(in.key, nonce(seq), header, Arrays.copyOfRange(frame, HEADER, frame.length));
		if (plain == null || plain.length < 1) return null;
		in.window.markSeen(seq);
		return new Frame(slot, plain[0], Arrays.copyOfRange(plain, 1, plain.length));
	}

	private static byte[] nonce(long seq) {
		return ByteBuffer.allocate(12).putInt(0).putLong(seq).array();
	}
}
