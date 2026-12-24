package dev.handset.client;

import dev.handset.online.CallCrypto;
import dev.handset.online.Identity;
import dev.handset.online.PeerKeys;
import dev.handset.online.RelayClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Owns the relay connection and everything that depends on it: friends, messages, calls.
 * It never connects unless the player has switched online features on and entered a relay address.
 * All state below is touched on the game's main thread; relay callbacks hop over with Minecraft.execute.
 */
final class OnlineManager {
	enum Status { OFF, LOCKED, CONNECTING, ONLINE, ERROR }

	enum CallPhase { RINGING_OUT, RINGING_IN, ACTIVE }

	static final class Call {
		final String id;
		final String peerUuid;
		final String peerName;
		final boolean video;
		final boolean outgoing;
		final boolean group;
		volatile CallPhase phase;
		long startedAt;
		boolean muted;
		volatile VoiceEngine voice;
		volatile VideoEngine videoEngine;
		/** Group calls: everyone currently in the call (including us). Empty for one-to-one calls. */
		volatile List<String> members = List.of();

		Call(String id, String peerUuid, String peerName, boolean video, boolean outgoing, CallPhase phase) {
			this(id, peerUuid, peerName, video, outgoing, phase, false);
		}

		Call(String id, String peerUuid, String peerName, boolean video, boolean outgoing, CallPhase phase, boolean group) {
			this.id = id;
			this.peerUuid = peerUuid;
			this.peerName = peerName;
			this.video = video;
			this.outgoing = outgoing;
			this.phase = phase;
			this.group = group;
		}

		int seconds() {
			return startedAt == 0 ? 0 : (int) ((System.currentTimeMillis() - startedAt) / 1000);
		}
	}

	private static OnlineManager instance;

	static OnlineManager get() {
		if (instance == null) instance = new OnlineManager();
		return instance;
	}

	private final Minecraft mc = Minecraft.getInstance();
	private RelayClient client;
	private Identity identity;
	private PeerKeys pins;
	private char[] passphrase;
	private int generation;
	private String selfUuid = "";

	private Status status = Status.OFF;
	private String statusText = "Online features are off";
	private boolean retryable;
	private int retryTicks;
	private int retryDelay = 100;

	private RelayClient.FriendState friends = new RelayClient.FriendState(List.of(), List.of(), List.of());
	private volatile Call call;
	private int ringTimer;
	private int saveTimer;
	private String toast = "";
	private long toastUntil;

	/** Name of the conversation currently on screen, so incoming messages in it count as read. */
	String viewingThread = null;

	Status status() {
		return status;
	}

	String statusText() {
		return statusText;
	}

	RelayClient.FriendState friends() {
		return friends;
	}

	Call call() {
		return call;
	}

	String selfUuid() {
		return selfUuid;
	}

	boolean isOnline() {
		return status == Status.ONLINE;
	}

	String toast() {
		return System.currentTimeMillis() < toastUntil ? toast : "";
	}

	void toast(String s) {
		toast = s;
		toastUntil = System.currentTimeMillis() + 4000;
	}

	// ------------------------------------------------------------ connection

	/** Starts (or restarts) the connection. passphraseOrNull is only needed for a protected identity or when creating one. */
	void connect(char[] passphraseOrNull) {
		Settings s = Settings.get();
		shutdownQuiet();
		if (!s.online) {
			status = Status.OFF;
			statusText = "Online features are off";
			return;
		}
		if (s.relay.isBlank()) {
			fail("Enter a relay address in Settings", false);
			return;
		}
		if (passphraseOrNull != null) passphrase = passphraseOrNull;
		try {
			Files.createDirectories(Settings.dir());
			Path idFile = Settings.dir().resolve("identity.json");
			if (identity == null) { // reuse the unlocked keys on reconnects instead of re-deriving them
				identity = Identity.loadOrCreate(idFile, passphrase != null && passphrase.length > 0 ? passphrase : null);
			}
		} catch (Identity.PassphraseRequired e) {
			status = Status.LOCKED;
			statusText = "Enter your passphrase to unlock";
			return;
		} catch (IOException e) {
			fail("Could not open your keys: " + e.getMessage(), false);
			return;
		}
		pins = new PeerKeys(Settings.dir().resolve("peers.json"));
		status = Status.CONNECTING;
		statusText = "Connecting...";
		int gen = ++generation;
		RelayClient created;
		try {
			created = new RelayClient(s.relay.trim(), identity, pins, new SessionAuth(), new Bridge(gen));
		} catch (IllegalArgumentException e) {
			fail(e.getMessage(), false);
			return;
		}
		client = created;
		created.connect().exceptionally(t -> {
			mc.execute(() -> {
				if (gen == generation) fail("Could not reach the relay", true);
			});
			return null;
		});
	}

	void disconnect() {
		shutdownQuiet();
		status = Status.OFF;
		statusText = "Online features are off";
	}

	private void shutdownQuiet() {
		generation++;
		endCallLocally("disconnected");
		RelayClient c = client;
		client = null;
		if (c != null) c.close();
		friends = new RelayClient.FriendState(List.of(), List.of(), List.of());
	}

	void shutdown() {
		shutdownQuiet();
		ChatStore.get().saveIfDirty();
	}

	private void fail(String why, boolean canRetry) {
		status = Status.ERROR;
		statusText = why;
		retryable = canRetry;
		if (canRetry) retryTicks = retryDelay;
	}

	/** Chooses or changes the passphrase protecting the identity file. Empty removes protection. */
	boolean setPassphrase(char[] newPass) {
		if (identity == null) return false;
		try {
			char[] p = newPass == null || newPass.length == 0 ? null : newPass;
			identity.save(Settings.dir().resolve("identity.json"), p);
			passphrase = p;
			return true;
		} catch (IOException e) {
			toast("Could not save keys: " + e.getMessage());
			return false;
		}
	}

	boolean hasIdentity() {
		return identity != null;
	}

	/** Mojang proof of account ownership. The access token goes to Mojang only, never to the relay. */
	private final class SessionAuth implements RelayClient.Auth {
		@Override
		public String username() {
			return mc.getUser().getName();
		}

		@Override
		public void joinServer(String serverId) throws Exception {
			var user = mc.getUser();
			String token = user.getAccessToken();
			if (token == null || token.isBlank() || token.equals("0")) {
				throw new IllegalStateException("A Minecraft account is required (offline mode cannot use online features)");
			}
			mc.services().sessionService().joinServer(user.getProfileId(), token, serverId);
		}
	}

	// ------------------------------------------------------------ relay events (hop to the main thread)

	private final class Bridge implements RelayClient.Listener {
		private final int gen;

		Bridge(int gen) {
			this.gen = gen;
		}

		private void run(Runnable r) {
			mc.execute(() -> {
				if (gen == generation) r.run();
			});
		}

		@Override
		public void onReady(String uuid, String name) {
			run(() -> {
				selfUuid = uuid;
				status = Status.ONLINE;
				statusText = "Connected as " + name;
				retryDelay = 100;
			});
		}

		@Override
		public void onClosed(String reason) {
			run(() -> {
				boolean authProblem = reason.startsWith("login failed");
				endCallLocally("connection lost");
				fail(reason, !authProblem && Settings.get().online);
				client = null;
			});
		}

		@Override
		public void onFriends(RelayClient.FriendState state) {
			run(() -> {
				friends = state;
				for (RelayClient.Friend f : state.friends()) ChatStore.get().names.put(f.uuid(), f.name());
			});
		}

		@Override
		public void onText(String from, String text, long ts) {
			run(() -> {
				ChatStore.Msg m = new ChatStore.Msg();
				m.out = false;
				m.ts = ts;
				m.text = text;
				incoming(from, m, text);
			});
		}

		@Override
		public void onPhoto(String from, byte[] jpeg, long ts) {
			run(() -> {
				try {
					ChatStore.Msg m = new ChatStore.Msg();
					m.out = false;
					m.ts = ts;
					m.kind = "photo";
					m.file = PhotoStore.saveReceived(jpeg);
					incoming(from, m, "sent you a photo");
				} catch (IOException e) {
					toast("Could not save a photo");
				}
			});
		}

		@Override
		public void onKeyChanged(String uuid, String name) {
			run(() -> {
				toast(name + "'s security keys changed");
				mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: " + name + "'s security keys changed. Open Contacts to compare safety numbers before continuing."));
			});
		}

		@Override
		public void onInvalidMessage(String claimedFrom) {
			run(() -> toast("Dropped a message that failed security checks"));
		}

		@Override
		public void onIncomingCall(String callId, String fromUuid, boolean video) {
			run(() -> {
				if (call != null) {
					RelayClient c = client;
					if (c != null) c.answerCall(callId, false);
					return;
				}
				String name = nameOf(fromUuid);
				call = new Call(callId, fromUuid, name, video, false, CallPhase.RINGING_IN);
				ringTimer = 0;
				mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: incoming " + (video ? "video " : "") + "call from " + name + ". Press P to answer."));
				if (!(mc.gui.screen() instanceof PhoneScreen)) mc.gui.setScreen(new PhoneScreen());
			});
		}

		@Override
		public void onCallAccepted(String callId) {
			run(() -> {
				Call c = call;
				if (c != null && c.id.equals(callId)) beginMedia(c);
			});
		}

		@Override
		public void onCallEnded(String callId, String reason) {
			run(() -> {
				Call c = call;
				if (c != null && c.id.equals(callId)) {
					finishCall(c, reason);
				}
			});
		}

		@Override
		public void onMedia(String callId, byte kind, byte[] data) {
			Call c = call; // called on the relay thread: only touch thread-safe things
			if (c == null || !c.id.equals(callId)) return;
			routeMedia(c, c.peerUuid, kind, data);
		}

		@Override
		public void onGroupInvite(String callId, String fromUuid, boolean video, List<String> everyone) {
			run(() -> {
				RelayClient rc = client;
				if (call != null || rc == null) {
					if (rc != null) rc.joinGroup(callId, false);
					return;
				}
				call = new Call(callId, fromUuid, groupTitle(everyone), video, false, CallPhase.RINGING_IN, true);
				call.members = List.of(fromUuid);
				ringTimer = 0;
				mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: " + nameOf(fromUuid) + " is inviting you to a group " + (video ? "video " : "") + "call. Press P to join."));
				if (!(mc.gui.screen() instanceof PhoneScreen)) mc.gui.setScreen(new PhoneScreen());
			});
		}

		@Override
		public void onGroupMembers(String callId, List<String> memberUuids, String event, String uuid) {
			run(() -> {
				Call c = call;
				if (c == null || !c.id.equals(callId)) return;
				c.members = memberUuids;
				String who = uuid == null ? "" : nameOf(uuid);
				if ("left".equals(event) && uuid != null) {
					VoiceEngine v = c.voice;
					VideoEngine ve = c.videoEngine;
					if (v != null) v.removeSpeaker(uuid);
					if (ve != null) ve.remove(uuid);
					toast(who + " left");
				} else if ("declined".equals(event) && uuid != null) {
					toast(who + " declined");
				} else if ("joined".equals(event) && uuid != null && !uuid.equals(selfUuid)) {
					toast(who + " joined");
					if (c.phase == CallPhase.RINGING_OUT) beginMedia(c); // the first person answered
				}
			});
		}

		@Override
		public void onGroupMedia(String callId, String fromUuid, byte kind, byte[] data) {
			Call c = call;
			if (c == null || !c.id.equals(callId)) return;
			routeMedia(c, fromUuid, kind, data);
		}

		@Override
		public void onGroupEnded(String callId, String reason) {
			run(() -> {
				Call c = call;
				if (c != null && c.id.equals(callId)) finishCall(c, reason);
			});
		}
	}

	private static void routeMedia(Call c, String from, byte kind, byte[] data) {
		if (kind == CallCrypto.KIND_AUDIO) {
			VoiceEngine v = c.voice;
			if (v != null) v.onAudio(from, data);
		} else if (kind == CallCrypto.KIND_VIDEO) {
			VideoEngine v = c.videoEngine;
			if (v != null) v.onRemote(from, data);
		}
	}

	private String groupTitle(List<String> everyone) {
		StringBuilder sb = new StringBuilder("Group: ");
		boolean first = true;
		for (String u : everyone) {
			if (u.equals(selfUuid)) continue;
			if (!first) sb.append(", ");
			sb.append(nameOf(u));
			first = false;
		}
		return sb.toString();
	}

	private void incoming(String from, ChatStore.Msg m, String notifyText) {
		ChatStore store = ChatStore.get();
		String name = nameOf(from);
		boolean looking = from.equals(viewingThread) && mc.gui.screen() instanceof PhoneScreen;
		store.addMessage(from, name, m, !looking);
		if (!looking) {
			Sfx.ding();
			String preview = m.kind.equals("photo") ? "sent you a photo" : Ui.ellipsize(m.text.replace('\n', ' '), 120);
			mc.gui.hud.getChat().addClientSystemMessage(Component.literal("Phone: " + name + ": " + preview));
		}
	}

	// ------------------------------------------------------------ lookups

	String nameOf(String uuid) {
		for (RelayClient.Friend f : friends.friends()) if (f.uuid().equals(uuid)) return f.name();
		for (RelayClient.Friend f : friends.incoming()) if (f.uuid().equals(uuid)) return f.name();
		for (RelayClient.Friend f : friends.outgoing()) if (f.uuid().equals(uuid)) return f.name();
		return ChatStore.get().nameOf(uuid);
	}

	boolean friendOnline(String uuid) {
		for (RelayClient.Friend f : friends.friends()) if (f.uuid().equals(uuid)) return f.online();
		return false;
	}

	// ------------------------------------------------------------ social actions

	/** Looks the player up by exact name and sends a friend request. Result text is shown to the player. */
	CompletableFuture<String> addFriend(String username) {
		RelayClient c = client;
		if (c == null || status != Status.ONLINE) return CompletableFuture.completedFuture("Not connected");
		return c.lookup(username.trim()).thenCompose(found -> {
			if (found == null) return CompletableFuture.completedFuture("No player with that name uses this relay");
			return c.friendRequest(found.uuid()).thenApply(ok -> ok ? "Request sent to " + found.name() : "Could not send request");
		}).exceptionally(t -> "Failed: " + rootMessage(t));
	}

	void respond(String uuid, boolean accept) {
		RelayClient c = client;
		if (c != null) c.friendRespond(uuid, accept);
	}

	void removeFriend(String uuid) {
		RelayClient c = client;
		if (c != null) c.removeFriend(uuid);
	}

	void block(String uuid) {
		RelayClient c = client;
		if (c != null) c.block(uuid);
	}

	boolean keyBlocked(String uuid) {
		RelayClient c = client;
		return c != null && c.isKeyBlocked(uuid);
	}

	String safetyNumber(String uuid) {
		RelayClient c = client;
		return c == null ? null : c.safetyNumber(uuid);
	}

	boolean verified(String uuid) {
		PeerKeys p = pins;
		return p != null && p.get(uuid) != null && p.get(uuid).verified();
	}

	void setVerified(String uuid, boolean v) {
		if (pins != null) pins.setVerified(uuid, v);
	}

	void acceptKeyChange(String uuid) {
		RelayClient c = client;
		if (c != null) c.acceptKeyChange(uuid);
	}

	// ------------------------------------------------------------ messages

	void sendText(String uuid, String text) {
		RelayClient c = client;
		if (c == null || status != Status.ONLINE) {
			toast("Not connected");
			return;
		}
		String name = nameOf(uuid);
		c.sendMessage(uuid, text).whenComplete((ok, err) -> mc.execute(() -> {
			if (Boolean.TRUE.equals(ok)) {
				ChatStore.Msg m = new ChatStore.Msg();
				m.out = true;
				m.ts = System.currentTimeMillis();
				m.text = text;
				ChatStore.get().addMessage(uuid, name, m, false);
			} else {
				toast(err != null ? rootMessage(err) : "Message was not delivered");
			}
		}));
	}

	void sendPhoto(String uuid, String fileName) {
		RelayClient c = client;
		if (c == null || status != Status.ONLINE) {
			toast("Not connected");
			return;
		}
		byte[] jpeg = PhotoStore.forSending(fileName);
		if (jpeg == null) {
			toast("That photo could not be prepared for sending");
			return;
		}
		String name = nameOf(uuid);
		c.sendPhoto(uuid, jpeg).whenComplete((ok, err) -> mc.execute(() -> {
			if (Boolean.TRUE.equals(ok)) {
				ChatStore.Msg m = new ChatStore.Msg();
				m.out = true;
				m.ts = System.currentTimeMillis();
				m.kind = "photo";
				m.file = fileName;
				ChatStore.get().addMessage(uuid, name, m, false);
				toast("Photo sent");
			} else {
				toast(err != null ? rootMessage(err) : "Photo was not delivered");
			}
		}));
	}

	private static String rootMessage(Throwable t) {
		while (t.getCause() != null && t.getMessage() != null && (t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException)) t = t.getCause();
		String m = t.getMessage();
		return m == null ? t.getClass().getSimpleName() : m;
	}

	// ------------------------------------------------------------ calls

	void startCall(String uuid, boolean video) {
		RelayClient c = client;
		if (c == null || status != Status.ONLINE) {
			toast("Not connected");
			return;
		}
		if (call != null) {
			toast("Already in a call");
			return;
		}
		try {
			String id = c.startCall(uuid, video);
			call = new Call(id, uuid, nameOf(uuid), video, true, CallPhase.RINGING_OUT);
			ringTimer = 0;
		} catch (RelayClient.KeyChangedException e) {
			toast(e.getMessage());
		} catch (RuntimeException e) {
			toast(rootMessage(e));
		}
	}

	/** Starts a group call with two to five friends. They must all be friends with each other. */
	void startGroupCall(List<String> uuids, boolean video) {
		RelayClient c = client;
		if (c == null || status != Status.ONLINE) {
			toast("Not connected");
			return;
		}
		if (call != null) {
			toast("Already in a call");
			return;
		}
		try {
			String id = c.startGroupCall(uuids, video);
			List<String> everyone = new ArrayList<>(uuids);
			everyone.add(0, selfUuid);
			call = new Call(id, "", groupTitle(everyone), video, true, CallPhase.RINGING_OUT, true);
			call.members = List.of(selfUuid);
			ringTimer = 0;
		} catch (RelayClient.KeyChangedException e) {
			toast(e.getMessage());
		} catch (RuntimeException e) {
			toast(rootMessage(e));
		}
	}

	void acceptCall() {
		Call c = call;
		RelayClient rc = client;
		if (c == null || rc == null || c.phase != CallPhase.RINGING_IN) return;
		if (c.group) rc.joinGroup(c.id, true);
		else rc.answerCall(c.id, true);
		beginMedia(c);
	}

	void declineCall() {
		Call c = call;
		RelayClient rc = client;
		if (c == null || rc == null) return;
		if (c.group) {
			if (c.phase == CallPhase.RINGING_IN) rc.joinGroup(c.id, false);
			else rc.leaveGroup(c.id);
		} else if (c.phase == CallPhase.RINGING_IN) {
			rc.answerCall(c.id, false);
		} else {
			rc.endCall(c.id);
		}
		finishCall(c, "declined");
	}

	void hangUp() {
		Call c = call;
		RelayClient rc = client;
		if (c == null) return;
		if (rc != null) {
			if (c.group) {
				if (c.phase == CallPhase.RINGING_IN) rc.joinGroup(c.id, false);
				else rc.leaveGroup(c.id);
			} else if (c.phase == CallPhase.RINGING_IN) {
				rc.answerCall(c.id, false);
			} else {
				rc.endCall(c.id);
			}
		}
		finishCall(c, "ended");
	}

	void setMuted(boolean m) {
		Call c = call;
		if (c == null) return;
		c.muted = m;
		VoiceEngine v = c.voice;
		if (v != null) v.setMuted(m);
	}

	private void beginMedia(Call c) {
		RelayClient rc = client;
		if (rc == null) return;
		c.phase = CallPhase.ACTIVE;
		c.startedAt = System.currentTimeMillis();
		MediaSender sender = c.group ? (kind, data) -> rc.sendGroupMedia(c.id, kind, data) : (kind, data) -> rc.sendMedia(c.id, kind, data);
		VoiceEngine v = new VoiceEngine(sender);
		v.setMuted(c.muted);
		c.voice = v;
		v.start();
		if (c.video) {
			VideoEngine ve = new VideoEngine(sender, c.group ? 16_000 : 30_000);
			c.videoEngine = ve;
			ve.start();
		}
	}

	private void finishCall(Call c, String reason) {
		if (call != c) return;
		VoiceEngine v = c.voice;
		VideoEngine ve = c.videoEngine;
		if (v != null) v.stop();
		if (ve != null) ve.stop();
		CaptureService.setSelfieVideo(false);
		ChatStore.CallRec rec = new ChatStore.CallRec();
		rec.uuid = c.group ? "" : c.peerUuid;
		rec.name = c.peerName;
		rec.out = c.outgoing;
		rec.video = c.video;
		rec.ts = System.currentTimeMillis();
		rec.seconds = c.seconds();
		rec.missed = !c.outgoing && c.startedAt == 0;
		ChatStore.get().addCall(rec);
		call = null;
		if (!reason.equals("ended") && !reason.equals("declined")) toast("Call: " + reason);
	}

	private void endCallLocally(String reason) {
		Call c = call;
		if (c != null) finishCall(c, reason);
	}

	// ------------------------------------------------------------ per-tick

	void tick() {
		Call c = call;
		if (c != null && c.phase == CallPhase.RINGING_IN && ringTimer++ % 20 == 0) {
			Sfx.ring(ringTimer / 20);
		}
		if (status == Status.ERROR && retryable && Settings.get().online && --retryTicks <= 0) {
			retryDelay = Math.min(1200, retryDelay * 2);
			connect(null);
		}
		if (++saveTimer >= 100) {
			saveTimer = 0;
			ChatStore.get().saveIfDirty();
		}
	}

	/** Called from the Settings "Retry" button. */
	void retryNow() {
		retryDelay = 100;
		connect(null);
	}

	List<RelayClient.Friend> sortedFriends() {
		List<RelayClient.Friend> l = new ArrayList<>(friends.friends());
		l.sort((a, b) -> a.online() != b.online() ? (a.online() ? -1 : 1) : a.name().compareToIgnoreCase(b.name()));
		return l;
	}
}
