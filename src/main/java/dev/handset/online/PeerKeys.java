package dev.handset.online;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Trust-on-first-use key pinning. The relay hands out public keys, so on its own it could swap in its own.
 * We remember the first keys we see for each friend and refuse to talk to different ones until the player
 * explicitly accepts the change (ideally after comparing safety numbers).
 */
public final class PeerKeys {
	public enum Status { NEW, OK, CHANGED }

	public record Peer(String ed, String x, boolean verified) {
	}

	private final Map<String, Peer> peers = new LinkedHashMap<>();
	private final Path file; // may be null (memory only)

	public PeerKeys(Path file) {
		this.file = file;
		if (file != null && Files.exists(file)) {
			try {
				Map<String, Object> root = Json.parseObject(Files.readString(file, StandardCharsets.UTF_8));
				for (Map.Entry<String, Object> e : root.entrySet()) {
					@SuppressWarnings("unchecked")
					Map<String, Object> p = (Map<String, Object>) e.getValue();
					peers.put(e.getKey(), new Peer((String) p.get("ed"), (String) p.get("x"), Boolean.TRUE.equals(p.get("verified"))));
				}
			} catch (IOException | RuntimeException ignored) {
				// A damaged pin file means we re-pin on next contact. That is the safe direction to fail in
				// only if the player is told; the caller treats everything as NEW and shows that.
			}
		}
	}

	public synchronized Status check(String uuid, String ed, String x) {
		Peer p = peers.get(uuid);
		if (p == null) return Status.NEW;
		return p.ed().equals(ed) && p.x().equals(x) ? Status.OK : Status.CHANGED;
	}

	public synchronized Peer get(String uuid) {
		return peers.get(uuid);
	}

	/** Pin keys for a peer we have not seen before. Does nothing if already pinned. */
	public synchronized void pinIfNew(String uuid, String ed, String x) {
		if (!peers.containsKey(uuid)) {
			peers.put(uuid, new Peer(ed, x, false));
			save();
		}
	}

	/** The player has looked at the change and accepts the new keys. They are unverified again. */
	public synchronized void acceptChange(String uuid, String ed, String x) {
		peers.put(uuid, new Peer(ed, x, false));
		save();
	}

	public synchronized void setVerified(String uuid, boolean verified) {
		Peer p = peers.get(uuid);
		if (p != null) {
			peers.put(uuid, new Peer(p.ed(), p.x(), verified));
			save();
		}
	}

	private void save() {
		if (file == null) return;
		Map<String, Object> root = new LinkedHashMap<>();
		for (Map.Entry<String, Peer> e : peers.entrySet()) {
			root.put(e.getKey(), Json.map("ed", e.getValue().ed(), "x", e.getValue().x(), "verified", e.getValue().verified()));
		}
		try {
			Identity.writeAtomic(file, Json.stringify(root));
		} catch (IOException ignored) {
			// Not fatal; pins just will not survive a restart.
		}
	}
}
