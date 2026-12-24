package dev.handset.online;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.util.Map;

/**
 * The player's long-term keys: Ed25519 for signing, X25519 for receiving encrypted messages.
 * Stored on disk, optionally encrypted with a passphrase (PBKDF2 + AES-GCM). Without a passphrase the file
 * is at least created owner-only on systems that support it.
 */
public final class Identity {
	public static final class PassphraseRequired extends IOException {
		public PassphraseRequired() {
			super("This identity file is passphrase protected");
		}
	}

	public final KeyPair ed;
	public final KeyPair x;

	private Identity(KeyPair ed, KeyPair x) {
		this.ed = ed;
		this.x = x;
	}

	public byte[] edPub() {
		return ed.getPublic().getEncoded();
	}

	public byte[] xPub() {
		return x.getPublic().getEncoded();
	}

	public static Identity generate() {
		return new Identity(Crypto.newEd25519(), Crypto.newX25519());
	}

	public static Identity loadOrCreate(Path file, char[] passphrase) throws IOException {
		if (Files.exists(file)) return load(file, passphrase);
		Identity id = generate();
		id.save(file, passphrase);
		return id;
	}

	public static Identity load(Path file, char[] passphrase) throws IOException {
		try {
			Map<String, Object> outer = Json.parseObject(Files.readString(file, StandardCharsets.UTF_8));
			String inner;
			if (Boolean.TRUE.equals(outer.get("enc"))) {
				if (passphrase == null) throw new PassphraseRequired();
				byte[] salt = Crypto.unb64((String) outer.get("salt"));
				byte[] iv = Crypto.unb64((String) outer.get("iv"));
				byte[] data = Crypto.unb64((String) outer.get("data"));
				Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
				c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(derive(passphrase, salt), "AES"), new GCMParameterSpec(128, iv));
				inner = new String(c.doFinal(data), StandardCharsets.UTF_8);
			} else {
				inner = (String) outer.get("data");
			}
			Map<String, Object> k = Json.parseObject(inner);
			KeyPair ed = new KeyPair(Crypto.edPublic(Crypto.unb64((String) k.get("edPub"))), Crypto.edPrivate(Crypto.unb64((String) k.get("edPriv"))));
			KeyPair x = new KeyPair(Crypto.xPublic(Crypto.unb64((String) k.get("xPub"))), Crypto.xPrivate(Crypto.unb64((String) k.get("xPriv"))));
			return new Identity(ed, x);
		} catch (GeneralSecurityException e) {
			throw new IOException("Wrong passphrase or damaged identity file", e);
		} catch (RuntimeException e) {
			throw new IOException("Damaged identity file", e);
		}
	}

	public void save(Path file, char[] passphrase) throws IOException {
		try {
			String inner = Json.stringify(Json.map(
					"edPub", Crypto.b64(edPub()), "edPriv", Crypto.b64(ed.getPrivate().getEncoded()),
					"xPub", Crypto.b64(xPub()), "xPriv", Crypto.b64(x.getPrivate().getEncoded())));
			Map<String, Object> outer;
			if (passphrase != null && passphrase.length > 0) {
				byte[] salt = Crypto.random(16);
				byte[] iv = Crypto.random(12);
				Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
				c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(derive(passphrase, salt), "AES"), new GCMParameterSpec(128, iv));
				byte[] data = c.doFinal(inner.getBytes(StandardCharsets.UTF_8));
				outer = Json.map("v", 1L, "enc", Boolean.TRUE, "salt", Crypto.b64(salt), "iv", Crypto.b64(iv), "data", Crypto.b64(data));
			} else {
				outer = Json.map("v", 1L, "enc", Boolean.FALSE, "data", inner);
			}
			writeAtomic(file, Json.stringify(outer));
		} catch (GeneralSecurityException e) {
			throw new IOException("Could not encrypt identity", e);
		}
	}

	private static byte[] derive(char[] pass, byte[] salt) throws GeneralSecurityException {
		return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(new PBEKeySpec(pass, salt, 210_000, 256)).getEncoded();
	}

	/** Write via a temp file (owner-only where the OS supports it) and rename into place. */
	static void writeAtomic(Path file, String content) throws IOException {
		Path dir = file.toAbsolutePath().getParent();
		Files.createDirectories(dir);
		Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp");
		try {
			Files.writeString(tmp, content, StandardCharsets.UTF_8);
			try {
				Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} finally {
			Files.deleteIfExists(tmp);
		}
	}
}
