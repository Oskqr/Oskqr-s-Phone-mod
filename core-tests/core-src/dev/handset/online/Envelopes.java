package dev.handset.online;

import java.security.KeyPair;
import java.util.Map;

/**
 * Wire formats for encrypted text messages and call setup.
 *
 * Messages: sealed to the recipient's X25519 key using a fresh ephemeral key (so every message has its own key),
 * then the ciphertext and routing fields are signed with the sender's Ed25519 key.
 * Call setup: each side signs a fresh ephemeral X25519 key; the call key comes from the ephemeral agreement.
 */
public final class Envelopes {
	private Envelopes() {
	}

	// ------------------------------------------------------------ messages

	public static Map<String, Object> sealMessage(Identity me, String from, String to, byte[] recipientXSpki, byte[] plaintext, long ts) {
		return sealLabeled("hs-msg-v1|" + from + "|" + to, me, from, to, recipientXSpki, plaintext, ts);
	}

	/** Shared by messages and group keys. The label separates the two uses so one can never be replayed as the other. */
	private static Map<String, Object> sealLabeled(String label, Identity me, String from, String to, byte[] recipientXSpki, byte[] plaintext, long ts) {
		KeyPair eph = Crypto.newX25519();
		byte[] ephPub = eph.getPublic().getEncoded();
		byte[] shared = Crypto.ecdh(eph.getPrivate(), Crypto.xPublic(recipientXSpki));
		byte[] key = Crypto.hkdf(shared, ephPub, Crypto.utf8(label), 32);
		byte[] nonce = Crypto.random(12);
		byte[] aad = Crypto.utf8(label + "|" + ts);
		byte[] ct = Crypto.aeadSeal(key, nonce, aad, plaintext);
		byte[] sig = Crypto.sign(me.ed.getPrivate(), Crypto.concat(aad, ephPub, nonce, ct));
		return Json.map("v", 1L, "from", from, "to", to, "ts", ts,
				"eph", Crypto.b64(ephPub), "n", Crypto.b64(nonce), "ct", Crypto.b64(ct), "sig", Crypto.b64(sig));
	}

	/** Returns the plaintext, or null if the signature or encryption does not check out. */
	public static byte[] openMessage(Identity me, String myUuid, Map<String, Object> env, byte[] senderEdSpki) {
		try {
			return openLabeled(null, me, myUuid, env, senderEdSpki);
		} catch (RuntimeException e) {
			return null; // ClassCast, NPE, bad base64, bad key: all just "not a valid message"
		}
	}

	/** If labelPrefix is null this is a normal message; otherwise the label is "<prefix>|from|to". */
	private static byte[] openLabeled(String labelPrefix, Identity me, String myUuid, Map<String, Object> env, byte[] senderEdSpki) {
		if (!(env.get("v") instanceof Long v) || v != 1L) return null;
		String from = (String) env.get("from");
		String to = (String) env.get("to");
		long ts = (Long) env.get("ts");
		if (!myUuid.equals(to)) return null;
		String label = (labelPrefix == null ? "hs-msg-v1" : labelPrefix) + "|" + from + "|" + to;
		byte[] ephPub = Crypto.unb64((String) env.get("eph"));
		byte[] nonce = Crypto.unb64((String) env.get("n"));
		byte[] ct = Crypto.unb64((String) env.get("ct"));
		byte[] sig = Crypto.unb64((String) env.get("sig"));
		if (nonce.length != 12) return null;
		byte[] aad = Crypto.utf8(label + "|" + ts);
		if (!Crypto.verify(Crypto.edPublic(senderEdSpki), Crypto.concat(aad, ephPub, nonce, ct), sig)) return null;
		byte[] shared = Crypto.ecdh(me.x.getPrivate(), Crypto.xPublic(ephPub));
		byte[] key = Crypto.hkdf(shared, ephPub, Crypto.utf8(label), 32);
		return Crypto.aeadOpen(key, nonce, aad, ct);
	}

	// ------------------------------------------------------------ group call keys

	public record GroupKey(int epoch, byte[] root) {
	}

	/** Hands our sending key for a group call to one other member, readable only by them. */
	public static Map<String, Object> sealGroupKey(Identity me, String callId, String from, String to, byte[] recipientXSpki, int epoch, byte[] root, long ts) {
		byte[] plain = Crypto.concat(new byte[]{(byte) epoch}, root);
		return sealLabeled("hs-gkey-v1|" + callId + "|" + from + "|" + to, me, from, to, recipientXSpki, plain, ts);
	}

	public static GroupKey openGroupKey(Identity me, String myUuid, String callId, Map<String, Object> env, byte[] senderEdSpki) {
		try {
			byte[] plain = openLabeled("hs-gkey-v1|" + callId, me, myUuid, env, senderEdSpki);
			if (plain == null || plain.length != 33) return null;
			if (Math.abs(System.currentTimeMillis() - (Long) env.get("ts")) > 600_000) return null;
			return new GroupKey(plain[0] & 0xFF, java.util.Arrays.copyOfRange(plain, 1, 33));
		} catch (RuntimeException e) {
			return null;
		}
	}

	// ------------------------------------------------------------ calls

	private static byte[] offerBytes(String callId, String from, String to, long ts, long video, byte[] eph) {
		return Crypto.concat(Crypto.utf8("hs-call-offer-v1|" + callId + "|" + from + "|" + to + "|" + ts + "|" + video + "|"), eph);
	}

	private static byte[] answerBytes(String callId, String from, String to, long ts, byte[] eph, byte[] callerEph) {
		return Crypto.concat(Crypto.utf8("hs-call-answer-v1|" + callId + "|" + from + "|" + to + "|" + ts + "|"), eph, callerEph);
	}

	public static Map<String, Object> makeOffer(Identity me, String callId, String from, String to, boolean video, byte[] ephPub, long ts) {
		long v = video ? 1L : 0L;
		byte[] sig = Crypto.sign(me.ed.getPrivate(), offerBytes(callId, from, to, ts, v, ephPub));
		return Json.map("v", 1L, "from", from, "to", to, "ts", ts, "video", v, "eph", Crypto.b64(ephPub), "sig", Crypto.b64(sig));
	}

	public record Offer(byte[] eph, boolean video, long ts) {
	}

	public static Offer verifyOffer(Map<String, Object> env, String callId, String myUuid, String peerUuid, byte[] peerEdSpki) {
		try {
			if (!(env.get("v") instanceof Long v) || v != 1L) return null;
			String from = (String) env.get("from");
			String to = (String) env.get("to");
			long ts = (Long) env.get("ts");
			long video = (Long) env.get("video");
			if (!peerUuid.equals(from) || !myUuid.equals(to)) return null;
			byte[] eph = Crypto.unb64((String) env.get("eph"));
			byte[] sig = Crypto.unb64((String) env.get("sig"));
			if (!Crypto.verify(Crypto.edPublic(peerEdSpki), offerBytes(callId, from, to, ts, video, eph), sig)) return null;
			return new Offer(eph, video == 1L, ts);
		} catch (RuntimeException e) {
			return null;
		}
	}

	public static Map<String, Object> makeAnswer(Identity me, String callId, String from, String to, byte[] ephPub, byte[] callerEph, long ts) {
		byte[] sig = Crypto.sign(me.ed.getPrivate(), answerBytes(callId, from, to, ts, ephPub, callerEph));
		return Json.map("v", 1L, "from", from, "to", to, "ts", ts, "eph", Crypto.b64(ephPub), "sig", Crypto.b64(sig));
	}

	/** Returns the callee's ephemeral public key, or null if invalid. */
	public static byte[] verifyAnswer(Map<String, Object> env, String callId, String myUuid, String peerUuid, byte[] peerEdSpki, byte[] myEph) {
		try {
			if (!(env.get("v") instanceof Long v) || v != 1L) return null;
			String from = (String) env.get("from");
			String to = (String) env.get("to");
			long ts = (Long) env.get("ts");
			if (!peerUuid.equals(from) || !myUuid.equals(to)) return null;
			byte[] eph = Crypto.unb64((String) env.get("eph"));
			byte[] sig = Crypto.unb64((String) env.get("sig"));
			if (!Crypto.verify(Crypto.edPublic(peerEdSpki), answerBytes(callId, from, to, ts, eph, myEph), sig)) return null;
			return eph;
		} catch (RuntimeException e) {
			return null;
		}
	}

}
