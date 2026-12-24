package dev.handset.online;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * One connection to a Handset relay. Create a new instance per connection attempt.
 *
 * Nothing here connects on its own: the caller decides if and when, and the URL must be wss://
 * (plain ws:// is only accepted for localhost, for development).
 */
public final class RelayClient implements WebSocket.Listener {

	/** Proves to the relay that this connection belongs to the real Minecraft account. */
	public interface Auth {
		String username();

		/** Minecraft: call sessionService.joinServer(profile, accessToken, serverId). The token stays local. */
		void joinServer(String serverId) throws Exception;

		/** Only used against a relay running in dev mode (tests). Real auth returns null. */
		default String devUuid() {
			return null;
		}
	}

	public record Friend(String uuid, String name, String ed, String x, boolean online) {
	}

	public record FriendState(List<Friend> friends, List<Friend> incoming, List<Friend> outgoing) {
	}

	public interface Listener {
		default void onReady(String uuid, String name) {}

		default void onClosed(String reason) {}

		default void onFriends(FriendState state) {}

		default void onPresence(String uuid, boolean online) {}

		default void onText(String fromUuid, String text, long ts) {}

		/** A friend's keys differ from the ones we pinned. Messages and calls with them are blocked until accepted. */
		default void onKeyChanged(String uuid, String name) {}

		/** A message arrived that failed signature or decryption checks. It has been dropped. */
		default void onInvalidMessage(String claimedFrom) {}

		/** A friend sent a photo (JPEG bytes, already size- and header-checked; decode with VideoCodec.decode). */
		default void onPhoto(String fromUuid, byte[] jpeg, long ts) {}

		default void onIncomingCall(String callId, String fromUuid, boolean video) {}

		default void onCallAccepted(String callId) {}

		default void onCallEnded(String callId, String reason) {}

		default void onMedia(String callId, byte kind, byte[] data) {}

		/** Someone invited us to a group call. everyone = every uuid invited, including the caller. */
		default void onGroupInvite(String callId, String fromUuid, boolean video, List<String> everyone) {}

		/** The member list changed. event is created, joined, left or declined; uuid says who it was about. */
		default void onGroupMembers(String callId, List<String> memberUuids, String event, String uuid) {}

		default void onGroupMedia(String callId, String fromUuid, byte kind, byte[] data) {}

		default void onGroupEnded(String callId, String reason) {}
	}

	public static final class KeyChangedException extends Exception {
		public KeyChangedException(String name) {
			super(name + "'s security keys changed. Compare safety numbers, then accept the change to continue.");
		}
	}

	private static final class CallState {
		final String id;
		final String peer;
		final boolean caller;
		KeyPair eph;
		byte[] callerEph;
		boolean video;
		CallCrypto crypto;

		CallState(String id, String peer, boolean caller) {
			this.id = id;
			this.peer = peer;
			this.caller = caller;
		}
	}

	private static final class GroupState {
		final String id;
		final boolean video;
		final GroupCrypto crypto;
		boolean joined;
		final Map<String, Integer> slotByUuid = new HashMap<>();
		final Map<Integer, String> uuidBySlot = new HashMap<>();
		final Set<String> everyone = new LinkedHashSet<>();
		/** Keys that arrived before we knew which slot their sender holds. */
		final Map<String, List<EnvKey>> parked = new HashMap<>();

		GroupState(String id, boolean video, GroupCrypto crypto) {
			this.id = id;
			this.video = video;
			this.crypto = crypto;
		}
	}

	private record EnvKey(int epoch, byte[] root) {
	}

	private final URI uri;
	private final Identity identity;
	private final PeerKeys pins;
	private final Auth auth;
	private final Listener listener;

	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "handset-relay");
		t.setDaemon(true);
		return t;
	});
	private final Map<String, CompletableFuture<Map<String, Object>>> pending = new ConcurrentHashMap<>();
	private final Map<String, CallState> calls = new ConcurrentHashMap<>();
	private final Map<String, GroupState> groups = new ConcurrentHashMap<>();
	private final Map<String, Friend> friendsByUuid = new ConcurrentHashMap<>();
	private final Set<String> blockedByKeyChange = ConcurrentHashMap.newKeySet();
	private final Map<String, List<Map<String, Object>>> heldMessages = new HashMap<>();
	private final Set<String> seenNonces = Collections.synchronizedSet(new LinkedHashSet<>());
	private final StringBuilder textBuf = new StringBuilder();
	private final java.io.ByteArrayOutputStream binBuf = new java.io.ByteArrayOutputStream();
	private final AtomicInteger requestCounter = new AtomicInteger();
	private final AtomicInteger queuedMedia = new AtomicInteger();

	private volatile WebSocket ws;
	private volatile String myUuid;
	private volatile boolean closed;
	private CompletableFuture<?> sendTail = CompletableFuture.completedFuture(null);

	public RelayClient(String url, Identity identity, PeerKeys pins, Auth auth, Listener listener) {
		this.uri = checkUrl(url);
		this.identity = identity;
		this.pins = pins;
		this.auth = auth;
		this.listener = listener;
	}

	static URI checkUrl(String url) {
		URI u = URI.create(url);
		String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
		String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
		boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
		if (scheme.equals("wss") || (scheme.equals("ws") && local)) return u;
		throw new IllegalArgumentException("Relay address must start with wss:// (ws:// is only allowed for localhost)");
	}

	public String myUuid() {
		return myUuid;
	}

	// ------------------------------------------------------------------ connection

	public CompletableFuture<Void> connect() {
		HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
		return http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).buildAsync(uri, this).thenAccept(w -> ws = w);
	}

	public void close() {
		closed = true;
		WebSocket w = ws;
		if (w != null) w.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
		worker.shutdown();
		for (CompletableFuture<Map<String, Object>> f : pending.values()) f.completeExceptionally(new IllegalStateException("closed"));
	}

	@Override
	public void onOpen(WebSocket webSocket) {
		// Must be set before the first message is handled: the relay's greeting can arrive immediately,
		// and our reply to it needs a socket to go out on.
		ws = webSocket;
		webSocket.request(1);
	}

	@Override
	public java.util.concurrent.CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
		textBuf.append(data);
		if (textBuf.length() > 256 * 1024) {
			textBuf.setLength(0);
			webSocket.sendClose(1009, "too big");
			return java.util.concurrent.CompletableFuture.completedFuture(webSocket);
		}
		if (last) {
			String s = textBuf.toString();
			textBuf.setLength(0);
			submit(() -> handleText(s));
		}
		webSocket.request(1);
		return java.util.concurrent.CompletableFuture.completedFuture(null);
	}

	@Override
	public java.util.concurrent.CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
		byte[] chunk = new byte[data.remaining()];
		data.get(chunk);
		binBuf.write(chunk, 0, chunk.length);
		if (binBuf.size() > 128 * 1024) {
			binBuf.reset();
		} else if (last) {
			byte[] frame = binBuf.toByteArray();
			binBuf.reset();
			submit(() -> handleBinary(frame));
		}
		webSocket.request(1);
		return java.util.concurrent.CompletableFuture.completedFuture(null);
	}

	@Override
	public java.util.concurrent.CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
		finish("closed (" + statusCode + (reason == null || reason.isEmpty() ? "" : ": " + reason) + ")");
		return java.util.concurrent.CompletableFuture.completedFuture(null);
	}

	@Override
	public void onError(WebSocket webSocket, Throwable error) {
		finish("connection error: " + error.getMessage());
	}

	private void finish(String reason) {
		if (closed && worker.isShutdown()) return;
		closed = true;
		for (CompletableFuture<Map<String, Object>> f : pending.values()) f.completeExceptionally(new IllegalStateException(reason));
		listener.onClosed(reason);
		worker.shutdown();
	}

	private void submit(Runnable r) {
		try {
			worker.execute(() -> {
				try {
					r.run();
				} catch (RuntimeException e) {
					// One bad message must never kill the connection thread.
				}
			});
		} catch (RuntimeException ignored) {
			// executor already shut down
		}
	}

	// ------------------------------------------------------------------ sending

	private void sendText(Map<String, Object> msg) {
		String json = Json.stringify(msg);
		enqueue(() -> ws.sendText(json, true));
	}

	private void sendBinary(byte[] data, boolean droppable) {
		if (droppable && queuedMedia.get() > 40) return; // keep latency bounded: drop media when backed up
		queuedMedia.incrementAndGet();
		enqueue(() -> ws.sendBinary(ByteBuffer.wrap(data), true).whenComplete((w, e) -> queuedMedia.decrementAndGet()));
	}

	private synchronized void enqueue(java.util.function.Supplier<CompletableFuture<WebSocket>> op) {
		// WebSocket only allows one outstanding send at a time, so chain them.
		sendTail = sendTail.handle((r, e) -> null).thenCompose(x -> {
			if (closed || ws == null) return CompletableFuture.completedFuture(null);
			return op.get();
		});
	}

	private CompletableFuture<Map<String, Object>> request(Map<String, Object> msg) {
		String id = "r" + requestCounter.incrementAndGet();
		msg.put("id", id);
		CompletableFuture<Map<String, Object>> f = new CompletableFuture<Map<String, Object>>().orTimeout(15, TimeUnit.SECONDS);
		f.whenComplete((v, e) -> pending.remove(id));
		pending.put(id, f);
		sendText(msg);
		return f;
	}

	// ------------------------------------------------------------------ incoming

	@SuppressWarnings("unchecked")
	private void handleText(String raw) {
		Map<String, Object> m = Json.parseObject(raw);
		String t = (String) m.get("t");
		if (t == null) return;

		Object id = m.get("id");
		if (id instanceof String sid) {
			CompletableFuture<Map<String, Object>> f = pending.remove(sid);
			if (f != null) f.complete(m);
			if (!t.equals("friends")) return;
		}

		switch (t) {
			case "hello" -> onHello(m);
			case "ready" -> {
				myUuid = (String) m.get("uuid");
				listener.onReady(myUuid, (String) m.get("name"));
			}
			case "auth_failed" -> listener.onClosed("login failed: " + m.get("reason"));
			case "friends" -> onFriends(m);
			case "presence" -> {
				String u = (String) m.get("uuid");
				boolean on = Boolean.TRUE.equals(m.get("online"));
				Friend f = friendsByUuid.get(u);
				if (f != null) friendsByUuid.put(u, new Friend(f.uuid(), f.name(), f.ed(), f.x(), on));
				listener.onPresence(u, on);
			}
			case "msg" -> onMessage((String) m.get("mid"), (Map<String, Object>) m.get("env"));
			case "call_offer" -> onCallOffer(m);
			case "call_answer" -> onCallAnswer(m);
			case "call_end" -> {
				String cid = (String) m.get("callId");
				calls.remove(cid);
				listener.onCallEnded(cid, String.valueOf(m.get("reason")));
			}
			case "room_invite" -> onRoomInvite(m);
			case "room_members" -> onRoomMembers(m);
			case "room_key" -> onRoomKey(m);
			case "room_end" -> {
				String cid = (String) m.get("callId");
				if (groups.remove(cid) != null) listener.onGroupEnded(cid, String.valueOf(m.get("reason")));
				else listener.onGroupEnded(cid, String.valueOf(m.get("reason"))); // refused before we had any state
			}
			default -> { }
		}
	}

	private void onHello(Map<String, Object> m) {
		try {
			Map<String, Object> a = Json.map("t", "auth", "username", auth.username(),
					"ed", Crypto.b64(identity.edPub()), "x", Crypto.b64(identity.xPub()));
			if ("dev".equals(m.get("auth"))) {
				a.put("uuid", auth.devUuid());
			} else {
				// Ownership proof via Mojang's session server. The access token never goes to the relay.
				auth.joinServer("hs-" + m.get("challenge"));
			}
			sendText(a);
		} catch (Exception e) {
			listener.onClosed("login failed: " + e.getMessage());
			close();
		}
	}

	@SuppressWarnings("unchecked")
	private static List<Friend> readFriends(Object o, boolean withOnline) {
		List<Friend> out = new ArrayList<>();
		if (o instanceof List<?> l) {
			for (Object e : l) {
				Map<String, Object> f = (Map<String, Object>) e;
				out.add(new Friend((String) f.get("uuid"), (String) f.get("name"), (String) f.get("ed"), (String) f.get("x"),
						withOnline && Boolean.TRUE.equals(f.get("online"))));
			}
		}
		return out;
	}

	private void onFriends(Map<String, Object> m) {
		FriendState st = new FriendState(readFriends(m.get("friends"), true), readFriends(m.get("incoming"), false), readFriends(m.get("outgoing"), false));
		friendsByUuid.clear();
		List<String> changed = new ArrayList<>();
		for (Friend f : st.friends()) {
			friendsByUuid.put(f.uuid(), f);
			switch (pins.check(f.uuid(), f.ed(), f.x())) {
				case NEW -> pins.pinIfNew(f.uuid(), f.ed(), f.x());
				case CHANGED -> {
					if (blockedByKeyChange.add(f.uuid())) changed.add(f.uuid());
				}
				case OK -> blockedByKeyChange.remove(f.uuid());
			}
		}
		listener.onFriends(st);
		for (String u : changed) listener.onKeyChanged(u, friendsByUuid.get(u).name());
		for (String u : new ArrayList<>(heldMessages.keySet())) if (!blockedByKeyChange.contains(u)) releaseHeld(u);
	}

	private PeerKeys.Peer pinnedPeer(String uuid) {
		return pins.get(uuid);
	}

	private void onMessage(String mid, Map<String, Object> env) {
		if (mid == null || env == null) return;
		String from = String.valueOf(env.get("from"));
		Friend f = friendsByUuid.get(from);
		if (f == null) { // not a friend (any more): drop it and tell the relay we are done with it
			ack(mid);
			return;
		}
		if (blockedByKeyChange.contains(from)) { // keep it queued at the relay until the player decides
			heldMessages.computeIfAbsent(from, k -> new ArrayList<>()).add(Json.map("mid", mid, "env", env));
			return;
		}
		processMessage(mid, env, from);
	}

	@SuppressWarnings("unchecked")
	private void releaseHeld(String uuid) {
		List<Map<String, Object>> held = heldMessages.remove(uuid);
		if (held == null) return;
		for (Map<String, Object> h : held) processMessage((String) h.get("mid"), (Map<String, Object>) h.get("env"), uuid);
	}

	private void processMessage(String mid, Map<String, Object> env, String from) {
		PeerKeys.Peer peer = pinnedPeer(from);
		byte[] plain = peer == null ? null : Envelopes.openMessage(identity, myUuid, env, Crypto.unb64(peer.ed()));
		ack(mid); // acknowledged either way: a bad message would otherwise be redelivered forever
		if (plain == null) {
			listener.onInvalidMessage(from);
			return;
		}
		String nonce = from + ":" + env.get("n");
		synchronized (seenNonces) {
			if (!seenNonces.add(nonce)) return; // duplicate or replayed by the relay
			if (seenNonces.size() > 5000) seenNonces.remove(seenNonces.iterator().next());
		}
		try {
			Map<String, Object> body = Json.parseObject(new String(plain, StandardCharsets.UTF_8));
			Object kind = body.get("k");
			if ("text".equals(kind) && body.get("text") instanceof String text) {
				listener.onText(from, text, (Long) env.get("ts"));
			} else if ("photo".equals(kind) && body.get("jpg") instanceof String b64 && b64.length() <= VideoCodec.MAX_BYTES * 2) {
				byte[] jpeg = Crypto.unb64(b64);
				if (jpeg.length <= VideoCodec.MAX_BYTES && jpeg.length > 4 && (jpeg[0] & 0xFF) == 0xFF && (jpeg[1] & 0xFF) == 0xD8) {
					listener.onPhoto(from, jpeg, (Long) env.get("ts"));
				} else {
					listener.onInvalidMessage(from);
				}
			}
		} catch (RuntimeException e) {
			listener.onInvalidMessage(from);
		}
	}

	private void ack(String mid) {
		sendText(Json.map("t", "ack", "ids", List.of(mid)));
	}

	// ------------------------------------------------------------------ public API: social

	public CompletableFuture<Friend> lookup(String username) {
		return request(Json.map("t", "lookup", "username", username)).thenApply(r -> {
			if (!Boolean.TRUE.equals(r.get("found"))) return null;
			@SuppressWarnings("unchecked")
			Map<String, Object> u = (Map<String, Object>) r.get("user");
			return new Friend((String) u.get("uuid"), (String) u.get("name"), (String) u.get("ed"), (String) u.get("x"), false);
		});
	}

	public CompletableFuture<Boolean> friendRequest(String uuid) {
		return request(Json.map("t", "friend_request", "toUuid", uuid)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
	}

	public CompletableFuture<Boolean> friendRespond(String fromUuid, boolean accept) {
		return request(Json.map("t", "friend_respond", "fromUuid", fromUuid, "accept", accept)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
	}

	public CompletableFuture<Boolean> removeFriend(String uuid) {
		return request(Json.map("t", "friend_remove", "uuid", uuid)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
	}

	public CompletableFuture<Boolean> block(String uuid) {
		return request(Json.map("t", "block", "uuid", uuid)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
	}

	public CompletableFuture<FriendState> refreshFriends() {
		return request(Json.map("t", "friends")).thenApply(r -> {
			return new FriendState(readFriends(r.get("friends"), true), readFriends(r.get("incoming"), false), readFriends(r.get("outgoing"), false));
		});
	}

	// ------------------------------------------------------------------ public API: key trust

	public boolean isKeyBlocked(String uuid) {
		return blockedByKeyChange.contains(uuid);
	}

	public String safetyNumber(String uuid) {
		PeerKeys.Peer p = pins.get(uuid);
		if (p == null) return null;
		return Crypto.safetyNumber(identity.edPub(), identity.xPub(), Crypto.unb64(p.ed()), Crypto.unb64(p.x()));
	}

	/** The player accepts the friend's new keys (after comparing safety numbers). Held messages are then delivered. */
	public void acceptKeyChange(String uuid) {
		Friend f = friendsByUuid.get(uuid);
		if (f == null) return;
		pins.acceptChange(uuid, f.ed(), f.x());
		blockedByKeyChange.remove(uuid);
		submit(() -> releaseHeld(uuid));
	}

	// ------------------------------------------------------------------ public API: messages

	public CompletableFuture<Boolean> sendMessage(String toUuid, String text) {
		try {
			if (text.isBlank() || text.length() > 2000) return CompletableFuture.failedFuture(new IllegalArgumentException("Message must be 1-2000 characters"));
			if (blockedByKeyChange.contains(toUuid)) return CompletableFuture.failedFuture(new KeyChangedException(nameOf(toUuid)));
			PeerKeys.Peer peer = pins.get(toUuid);
			if (peer == null || !friendsByUuid.containsKey(toUuid)) return CompletableFuture.failedFuture(new IllegalStateException("Not friends with that player"));
			long ts = System.currentTimeMillis();
			byte[] body = Crypto.utf8(Json.stringify(Json.map("k", "text", "text", text)));
			Map<String, Object> env = Envelopes.sealMessage(identity, myUuid, toUuid, Crypto.unb64(peer.x()), body, ts);
			return request(Json.map("t", "msg", "toUuid", toUuid, "env", env)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
		} catch (RuntimeException e) {
			return CompletableFuture.failedFuture(e);
		}
	}

	public CompletableFuture<Boolean> sendPhoto(String toUuid, byte[] jpeg) {
		try {
			if (jpeg.length > VideoCodec.MAX_BYTES) return CompletableFuture.failedFuture(new IllegalArgumentException("Photo is too large to send"));
			if (blockedByKeyChange.contains(toUuid)) return CompletableFuture.failedFuture(new KeyChangedException(nameOf(toUuid)));
			PeerKeys.Peer peer = pins.get(toUuid);
			if (peer == null || !friendsByUuid.containsKey(toUuid)) return CompletableFuture.failedFuture(new IllegalStateException("Not friends with that player"));
			long ts = System.currentTimeMillis();
			byte[] body = Crypto.utf8(Json.stringify(Json.map("k", "photo", "jpg", Crypto.b64(jpeg))));
			Map<String, Object> env = Envelopes.sealMessage(identity, myUuid, toUuid, Crypto.unb64(peer.x()), body, ts);
			return request(Json.map("t", "msg", "toUuid", toUuid, "env", env)).thenApply(r -> Boolean.TRUE.equals(r.get("ok")));
		} catch (RuntimeException e) {
			return CompletableFuture.failedFuture(e);
		}
	}

	private String nameOf(String uuid) {
		Friend f = friendsByUuid.get(uuid);
		return f == null ? uuid : f.name();
	}

	// ------------------------------------------------------------------ public API: calls

	/** Starts a call. Returns the call id. Media can be sent once onCallAccepted fires. */
	public String startCall(String toUuid, boolean video) throws KeyChangedException {
		if (blockedByKeyChange.contains(toUuid)) throw new KeyChangedException(nameOf(toUuid));
		PeerKeys.Peer peer = pins.get(toUuid);
		if (peer == null || !friendsByUuid.containsKey(toUuid)) throw new IllegalStateException("Not friends with that player");
		String callId = Crypto.hex(Crypto.random(16));
		CallState c = new CallState(callId, toUuid, true);
		c.eph = Crypto.newX25519();
		c.video = video;
		calls.put(callId, c);
		Map<String, Object> env = Envelopes.makeOffer(identity, callId, myUuid, toUuid, video, c.eph.getPublic().getEncoded(), System.currentTimeMillis());
		sendText(Json.map("t", "call_offer", "callId", callId, "toUuid", toUuid, "env", env));
		return callId;
	}

	@SuppressWarnings("unchecked")
	private void onCallOffer(Map<String, Object> m) {
		String callId = (String) m.get("callId");
		String from = (String) m.get("fromUuid");
		Map<String, Object> env = (Map<String, Object>) m.get("env");
		PeerKeys.Peer peer = pins.get(from);
		if (callId == null || env == null || peer == null || !friendsByUuid.containsKey(from) || blockedByKeyChange.contains(from)) {
			sendText(Json.map("t", "call_answer", "callId", callId, "accept", false));
			return;
		}
		Envelopes.Offer offer = Envelopes.verifyOffer(env, callId, myUuid, from, Crypto.unb64(peer.ed()));
		if (offer == null || Math.abs(System.currentTimeMillis() - offer.ts()) > 120_000) {
			sendText(Json.map("t", "call_answer", "callId", callId, "accept", false));
			return;
		}
		CallState c = new CallState(callId, from, false);
		c.callerEph = offer.eph();
		c.video = offer.video();
		calls.put(callId, c);
		listener.onIncomingCall(callId, from, offer.video());
	}

	public void answerCall(String callId, boolean accept) {
		CallState c = calls.get(callId);
		if (c == null || c.caller) return;
		if (!accept) {
			calls.remove(callId);
			sendText(Json.map("t", "call_answer", "callId", callId, "accept", false));
			return;
		}
		PeerKeys.Peer peer = pins.get(c.peer);
		if (peer == null) return;
		c.eph = Crypto.newX25519();
		byte[] myEph = c.eph.getPublic().getEncoded();
		byte[] shared = Crypto.ecdh(c.eph.getPrivate(), Crypto.xPublic(c.callerEph));
		c.crypto = new CallCrypto(shared, callId, c.peer, myUuid, false);
		Map<String, Object> env = Envelopes.makeAnswer(identity, callId, myUuid, c.peer, myEph, c.callerEph, System.currentTimeMillis());
		sendText(Json.map("t", "call_answer", "callId", callId, "accept", true, "env", env));
	}

	@SuppressWarnings("unchecked")
	private void onCallAnswer(Map<String, Object> m) {
		String callId = (String) m.get("callId");
		CallState c = calls.get(callId);
		if (c == null || !c.caller) return;
		PeerKeys.Peer peer = pins.get(c.peer);
		Map<String, Object> env = (Map<String, Object>) m.get("env");
		byte[] theirEph = peer == null || env == null ? null
				: Envelopes.verifyAnswer(env, callId, myUuid, c.peer, Crypto.unb64(peer.ed()), c.eph.getPublic().getEncoded());
		if (theirEph == null) {
			calls.remove(callId);
			sendText(Json.map("t", "call_end", "callId", callId));
			listener.onCallEnded(callId, "invalid answer");
			return;
		}
		byte[] shared = Crypto.ecdh(c.eph.getPrivate(), Crypto.xPublic(theirEph));
		c.crypto = new CallCrypto(shared, callId, myUuid, c.peer, true);
		listener.onCallAccepted(callId);
	}

	public void endCall(String callId) {
		if (calls.remove(callId) != null) sendText(Json.map("t", "call_end", "callId", callId));
	}

	public boolean sendMedia(String callId, byte kind, byte[] data) {
		CallState c = calls.get(callId);
		if (c == null || c.crypto == null || data.length > 60_000) return false;
		sendBinary(c.crypto.seal(kind, data), true);
		return true;
	}

	private void handleBinary(byte[] frame) {
		if (frame.length >= GroupCrypto.HEADER + 17 && frame[0] == GroupCrypto.VERSION) {
			handleGroupBinary(frame);
			return;
		}
		if (frame.length < 40) return;
		String callId = Crypto.hex(Arrays.copyOfRange(frame, 1, 17));
		CallState c = calls.get(callId);
		if (c == null || c.crypto == null) return;
		CallCrypto.Frame f = c.crypto.open(frame);
		if (f != null) listener.onMedia(callId, f.kind(), f.data());
	}


	// ------------------------------------------------------------------ public API: group calls

	/**
	 * Starts a group call with two to five friends. Everyone must be friends with everyone else (the relay checks).
	 * Returns the call id. Listen for onGroupMembers / onGroupEnded.
	 */
	public String startGroupCall(List<String> invitees, boolean video) throws KeyChangedException {
		if (invitees.size() < 2) throw new IllegalArgumentException("A group call needs at least two other people");
		for (String u : invitees) {
			if (blockedByKeyChange.contains(u)) throw new KeyChangedException(nameOf(u));
			if (pins.get(u) == null || !friendsByUuid.containsKey(u)) throw new IllegalStateException("Not friends with " + nameOf(u));
		}
		String callId = Crypto.hex(Crypto.random(16));
		GroupState g = new GroupState(callId, video, new GroupCrypto(callId, myUuid));
		g.joined = true;
		g.everyone.add(myUuid);
		g.everyone.addAll(invitees);
		groups.put(callId, g);
		sendText(Json.map("t", "room_create", "callId", callId, "video", video, "invitees", new ArrayList<Object>(invitees)));
		return callId;
	}

	public void joinGroup(String callId, boolean accept) {
		GroupState g = groups.get(callId);
		if (g == null) return;
		if (!accept) {
			groups.remove(callId);
			sendText(Json.map("t", "room_join", "callId", callId, "accept", false));
			return;
		}
		g.joined = true;
		sendText(Json.map("t", "room_join", "callId", callId, "accept", true));
	}

	public void leaveGroup(String callId) {
		if (groups.remove(callId) != null) sendText(Json.map("t", "room_leave", "callId", callId));
	}

	public boolean sendGroupMedia(String callId, byte kind, byte[] data) {
		GroupState g = groups.get(callId);
		if (g == null || !g.joined || g.crypto.mySlot() < 0 || data.length > 60_000) return false;
		sendBinary(g.crypto.seal(kind, data), true);
		return true;
	}

	@SuppressWarnings("unchecked")
	private void onRoomInvite(Map<String, Object> m) {
		String callId = (String) m.get("callId");
		String from = (String) m.get("fromUuid");
		boolean video = Boolean.TRUE.equals(m.get("video"));
		List<String> everyone = new ArrayList<>();
		if (m.get("everyone") instanceof List<?> l) for (Object o : l) if (o instanceof String u) everyone.add(u);
		// Only accept invitations where we hold pinned keys for every guest: we need them to share keys safely.
		boolean ok = callId != null && from != null && everyone.contains(myUuid) && everyone.contains(from) && everyone.size() <= 6;
		for (String u : everyone) {
			if (u.equals(myUuid)) continue;
			if (!friendsByUuid.containsKey(u) || pins.get(u) == null || blockedByKeyChange.contains(u)) ok = false;
		}
		if (!ok || groups.size() > 0 || !calls.isEmpty()) {
			sendText(Json.map("t", "room_join", "callId", callId, "accept", false));
			return;
		}
		GroupState g = new GroupState(callId, video, new GroupCrypto(callId, myUuid));
		g.everyone.addAll(everyone);
		groups.put(callId, g);
		listener.onGroupInvite(callId, from, video, everyone);
	}

	@SuppressWarnings("unchecked")
	private void onRoomMembers(Map<String, Object> m) {
		String callId = (String) m.get("callId");
		GroupState g = groups.get(callId);
		if (g == null) return;
		String event = String.valueOf(m.get("event"));
		String who = (String) m.get("uuid");

		Map<String, Integer> now = new LinkedHashMap<>();
		if (m.get("members") instanceof List<?> l) {
			for (Object o : l) {
				Map<String, Object> e = (Map<String, Object>) o;
				now.put((String) e.get("uuid"), ((Long) e.get("slot")).intValue());
			}
		}
		Set<String> before = new HashSet<>(g.slotByUuid.keySet());
		g.slotByUuid.clear();
		g.uuidBySlot.clear();
		for (Map.Entry<String, Integer> e : now.entrySet()) {
			g.slotByUuid.put(e.getKey(), e.getValue());
			g.uuidBySlot.put(e.getValue(), e.getKey());
		}
		Integer mine = now.get(myUuid);
		if (mine != null) g.crypto.setMySlot(mine);

		// People who left: forget their keys, and start a new epoch so they cannot read what comes next.
		boolean someoneLeft = false;
		for (String u : before) {
			if (!now.containsKey(u) && !u.equals(myUuid)) someoneLeft = true;
		}
		if (someoneLeft && mine != null) g.crypto.rotate();

		// Apply keys that were waiting for a slot.
		for (Map.Entry<String, Integer> e : now.entrySet()) {
			List<EnvKey> parked = g.parked.remove(e.getKey());
			if (parked != null) for (EnvKey k : parked) g.crypto.addInbound(e.getValue(), e.getKey(), k.epoch(), k.root());
		}

		if (mine != null) {
			if (someoneLeft) {
				for (String u : now.keySet()) if (!u.equals(myUuid)) sendGroupKey(g, u);
			} else if (event.equals("joined") && myUuid.equals(who)) {
				for (String u : now.keySet()) if (!u.equals(myUuid)) sendGroupKey(g, u);
			} else if (event.equals("joined") && who != null) {
				sendGroupKey(g, who);
			}
		}
		listener.onGroupMembers(callId, new ArrayList<>(now.keySet()), event, who);
	}

	private void sendGroupKey(GroupState g, String toUuid) {
		PeerKeys.Peer peer = pins.get(toUuid);
		if (peer == null || blockedByKeyChange.contains(toUuid)) return;
		Map<String, Object> env = Envelopes.sealGroupKey(identity, g.id, myUuid, toUuid, Crypto.unb64(peer.x()), g.crypto.epoch(), g.crypto.rootKey(), System.currentTimeMillis());
		sendText(Json.map("t", "room_key", "callId", g.id, "toUuid", toUuid, "env", env));
	}

	@SuppressWarnings("unchecked")
	private void onRoomKey(Map<String, Object> m) {
		GroupState g = groups.get((String) m.get("callId"));
		String from = (String) m.get("fromUuid");
		Map<String, Object> env = (Map<String, Object>) m.get("env");
		if (g == null || from == null || env == null || !g.everyone.contains(from)) return;
		PeerKeys.Peer peer = pins.get(from);
		if (peer == null || blockedByKeyChange.contains(from)) return;
		Envelopes.GroupKey k = Envelopes.openGroupKey(identity, myUuid, g.id, env, Crypto.unb64(peer.ed()));
		if (k == null) {
			listener.onInvalidMessage(from);
			return;
		}
		Integer slot = g.slotByUuid.get(from);
		if (slot != null) g.crypto.addInbound(slot, from, k.epoch(), k.root());
		else g.parked.computeIfAbsent(from, x -> new ArrayList<>()).add(new EnvKey(k.epoch(), k.root()));
	}

	private void handleGroupBinary(byte[] frame) {
		String callId = Crypto.hex(Arrays.copyOfRange(frame, 1, 17));
		GroupState g = groups.get(callId);
		if (g == null) return;
		GroupCrypto.Frame f = g.crypto.open(frame);
		if (f == null) return;
		String from = g.uuidBySlot.get(f.slot());
		if (from != null) listener.onGroupMedia(callId, from, f.kind(), f.data());
	}

	/** Blocks until the connection is authenticated. For tests and simple callers. */
	public static void awaitReady(CompletableFuture<?> ready, long seconds) throws Exception {
		try {
			ready.get(seconds, TimeUnit.SECONDS);
		} catch (TimeoutException e) {
			throw new TimeoutException("relay did not respond in time");
		}
	}
}
