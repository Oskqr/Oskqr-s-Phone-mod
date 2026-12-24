package dev.handset.online;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.AEADBadTagException;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/** Thin, boring wrappers over the JDK's own crypto. Nothing here is home-made cryptography. */
public final class Crypto {
	public static final SecureRandom RNG = new SecureRandom();

	private Crypto() {
	}

	public static final class CryptoException extends RuntimeException {
		public CryptoException(String msg, Throwable cause) {
			super(msg, cause);
		}
	}

	public static KeyPair newEd25519() {
		return gen("Ed25519");
	}

	public static KeyPair newX25519() {
		return gen("X25519");
	}

	private static KeyPair gen(String alg) {
		try {
			return KeyPairGenerator.getInstance(alg).generateKeyPair();
		} catch (GeneralSecurityException e) {
			throw new CryptoException("key generation failed", e);
		}
	}

	public static PublicKey edPublic(byte[] spki) {
		return pub("Ed25519", spki);
	}

	public static PublicKey xPublic(byte[] spki) {
		return pub("X25519", spki);
	}

	public static PrivateKey edPrivate(byte[] pkcs8) {
		return priv("Ed25519", pkcs8);
	}

	public static PrivateKey xPrivate(byte[] pkcs8) {
		return priv("X25519", pkcs8);
	}

	private static PublicKey pub(String alg, byte[] spki) {
		try {
			return KeyFactory.getInstance(alg).generatePublic(new X509EncodedKeySpec(spki));
		} catch (GeneralSecurityException e) {
			throw new CryptoException("bad public key", e);
		}
	}

	private static PrivateKey priv(String alg, byte[] pkcs8) {
		try {
			return KeyFactory.getInstance(alg).generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
		} catch (GeneralSecurityException e) {
			throw new CryptoException("bad private key", e);
		}
	}

	public static byte[] sign(PrivateKey key, byte[] data) {
		try {
			Signature s = Signature.getInstance("Ed25519");
			s.initSign(key);
			s.update(data);
			return s.sign();
		} catch (GeneralSecurityException e) {
			throw new CryptoException("sign failed", e);
		}
	}

	public static boolean verify(PublicKey key, byte[] data, byte[] sig) {
		try {
			Signature s = Signature.getInstance("Ed25519");
			s.initVerify(key);
			s.update(data);
			return s.verify(sig);
		} catch (GeneralSecurityException e) {
			return false;
		}
	}

	public static byte[] ecdh(PrivateKey mine, PublicKey theirs) {
		try {
			KeyAgreement ka = KeyAgreement.getInstance("X25519");
			ka.init(mine);
			ka.doPhase(theirs, true);
			return ka.generateSecret();
		} catch (GeneralSecurityException e) {
			throw new CryptoException("key agreement failed", e);
		}
	}

	/** HKDF-SHA256 (RFC 5869). */
	public static byte[] hkdf(byte[] ikm, byte[] salt, byte[] info, int length) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(salt.length == 0 ? new byte[32] : salt, "HmacSHA256"));
			byte[] prk = mac.doFinal(ikm);
			mac.init(new SecretKeySpec(prk, "HmacSHA256"));
			byte[] out = new byte[length];
			byte[] t = new byte[0];
			int pos = 0;
			for (int counter = 1; pos < length; counter++) {
				mac.update(t);
				mac.update(info);
				mac.update((byte) counter);
				t = mac.doFinal();
				int n = Math.min(t.length, length - pos);
				System.arraycopy(t, 0, out, pos, n);
				pos += n;
			}
			return out;
		} catch (GeneralSecurityException e) {
			throw new CryptoException("hkdf failed", e);
		}
	}

	public static byte[] aeadSeal(byte[] key, byte[] nonce12, byte[] aad, byte[] plaintext) {
		try {
			Cipher c = Cipher.getInstance("ChaCha20-Poly1305");
			c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(nonce12));
			c.updateAAD(aad);
			return c.doFinal(plaintext);
		} catch (GeneralSecurityException e) {
			throw new CryptoException("encrypt failed", e);
		}
	}

	/** Returns null if the tag does not verify. */
	public static byte[] aeadOpen(byte[] key, byte[] nonce12, byte[] aad, byte[] ciphertext) {
		try {
			Cipher c = Cipher.getInstance("ChaCha20-Poly1305");
			c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "ChaCha20"), new IvParameterSpec(nonce12));
			c.updateAAD(aad);
			return c.doFinal(ciphertext);
		} catch (AEADBadTagException e) {
			return null;
		} catch (GeneralSecurityException e) {
			return null;
		}
	}

	public static byte[] random(int n) {
		byte[] b = new byte[n];
		RNG.nextBytes(b);
		return b;
	}

	public static byte[] utf8(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	public static byte[] concat(byte[]... parts) {
		int n = 0;
		for (byte[] p : parts) n += p.length;
		byte[] out = new byte[n];
		int pos = 0;
		for (byte[] p : parts) {
			System.arraycopy(p, 0, out, pos, p.length);
			pos += p.length;
		}
		return out;
	}

	public static String b64(byte[] b) {
		return Base64.getEncoder().encodeToString(b);
	}

	public static byte[] unb64(String s) {
		try {
			return Base64.getDecoder().decode(s);
		} catch (IllegalArgumentException e) {
			throw new CryptoException("bad base64", e);
		}
	}

	public static String hex(byte[] b) {
		StringBuilder sb = new StringBuilder(b.length * 2);
		for (byte x : b) sb.append(String.format("%02x", x & 0xff));
		return sb.toString();
	}

	/**
	 * 60-digit number two friends can read out loud or compare on screen to prove nobody (including the
	 * relay) swapped their keys. Identical on both sides regardless of who computes it.
	 */
	public static String safetyNumber(byte[] edA, byte[] xA, byte[] edB, byte[] xB) {
		byte[] a = concat(edA, xA);
		byte[] b = concat(edB, xB);
		byte[] first = Arrays.compareUnsigned(a, b) <= 0 ? a : b;
		byte[] second = first == a ? b : a;
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-512");
			byte[] h = concat(utf8("hs-safety-v1"), first, second);
			for (int i = 0; i < 2048; i++) h = md.digest(concat(h, first, second));
			StringBuilder sb = new StringBuilder();
			for (int g = 0; g < 12; g++) {
				long v = 0;
				for (int k = 0; k < 5; k++) v = (v << 8) | (h[g * 5 + k] & 0xffL);
				if (g > 0) sb.append(g % 4 == 0 ? '\n' : ' ');
				sb.append(String.format("%05d", v % 100000));
			}
			return sb.toString();
		} catch (GeneralSecurityException e) {
			throw new CryptoException("hash failed", e);
		}
	}
}
