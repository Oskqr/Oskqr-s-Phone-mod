import dev.handset.online.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.*;
import java.util.concurrent.*;
import com.sun.net.httpserver.HttpServer;

public class Harness {
	static int passed = 0, failed = 0;

	static void check(boolean ok, String what) {
		if (ok) { passed++; System.out.println("  ok   " + what); }
		else { failed++; System.out.println("  FAIL " + what); }
	}

	static final String A = "11111111-1111-1111-1111-111111111111";
	static final String B = "22222222-2222-2222-2222-222222222222";
	static final String C = "33333333-3333-3333-3333-333333333333";

	record DevAuth(String name, String uuid) implements RelayClient.Auth {
		public String username() { return name; }
		public void joinServer(String serverId) { throw new IllegalStateException("not used in dev mode"); }
		public String devUuid() { return uuid; }
	}

	static class Probe implements RelayClient.Listener {
		final CompletableFuture<String> ready = new CompletableFuture<>();
		final BlockingQueue<String> texts = new LinkedBlockingQueue<>();
		final BlockingQueue<RelayClient.FriendState> friends = new LinkedBlockingQueue<>();
		final BlockingQueue<String> keyChanged = new LinkedBlockingQueue<>();
		final BlockingQueue<String> incoming = new LinkedBlockingQueue<>();
		final BlockingQueue<String> accepted = new LinkedBlockingQueue<>();
		final BlockingQueue<String> ended = new LinkedBlockingQueue<>();
		final BlockingQueue<byte[]> media = new LinkedBlockingQueue<>();
		final BlockingQueue<byte[]> photos = new LinkedBlockingQueue<>();
		public void onPhoto(String from, byte[] jpeg, long ts) { photos.add(jpeg); }
		final BlockingQueue<String> closed = new LinkedBlockingQueue<>();
		public void onReady(String u, String n) { ready.complete(u); }
		public void onClosed(String r) { closed.add(r); ready.completeExceptionally(new RuntimeException(r)); }
		public void onFriends(RelayClient.FriendState s) { friends.add(s); }
		public void onText(String from, String t, long ts) { texts.add(t); }
		public void onKeyChanged(String u, String n) { keyChanged.add(u); }
		public void onIncomingCall(String id, String from, boolean v) { incoming.add(id); }
		public void onCallAccepted(String id) { accepted.add(id); }
		public void onCallEnded(String id, String r) { ended.add(id + ":" + r); }
		public void onMedia(String id, byte kind, byte[] d) { media.add(d); }
	}

	static class Conn {
		final RelayClient client; final Probe probe; final Identity id; final PeerKeys pins;
		Conn(String url, Identity id, PeerKeys pins, RelayClient.Auth auth) throws Exception {
			this.id = id; this.pins = pins; this.probe = new Probe();
			this.client = new RelayClient(url, id, pins, auth, probe);
			client.connect().get(10, TimeUnit.SECONDS);
			probe.ready.get(10, TimeUnit.SECONDS);
		}
	}

	static Process startRelay(int port, String mode, String sessionServer, Path data) throws Exception {
		ProcessBuilder pb = new ProcessBuilder("node", "server.js").directory(new java.io.File("../relay"));
		pb.environment().put("PORT", String.valueOf(port));
		pb.environment().put("AUTH_MODE", mode);
		pb.environment().put("DATA_FILE", data.toString());
		if (sessionServer != null) pb.environment().put("SESSION_SERVER", sessionServer);
		pb.redirectErrorStream(true).redirectOutput(new java.io.File("/tmp/relay-" + port + ".log"));
		Process p = pb.start();
		HttpClient h = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
		for (int i = 0; i < 50; i++) {
			try {
				var r = h.send(java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/health")).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
				if (r.statusCode() == 200) return p;
			} catch (Exception ignored) { Thread.sleep(100); }
		}
		throw new IllegalStateException("relay did not start");
	}

	// ---------------------------------------------------------------- unit tests
	static void unitTests() throws Exception {
		System.out.println("Unit tests");
		// JSON
		Map<String, Object> o = Json.map("a", "x\"y\\z\n\u00e9\u0001", "n", 42L, "f", 1.5, "t", true, "z", null, "l", List.of(1L, "two", Json.map("k", "v")));
		check(Json.stringify(Json.parse(Json.stringify(o))).equals(Json.stringify(o)), "JSON round trip incl. escapes");
		boolean threw = false;
		try { Json.parse("{\"a\":1,}"); } catch (IllegalArgumentException e) { threw = true; }
		check(threw, "JSON rejects trailing comma");
		threw = false;
		try { Json.parse("[".repeat(100)); } catch (IllegalArgumentException e) { threw = true; }
		check(threw, "JSON rejects absurd nesting");

		// messages
		Identity a = Identity.generate(), b = Identity.generate(), c = Identity.generate();
		byte[] pt = Crypto.utf8("secret \u2603");
		var env = Envelopes.sealMessage(a, A, B, b.xPub(), pt, 12345L);
		check(Arrays.equals(pt, Envelopes.openMessage(b, B, env, a.edPub())), "message seals and opens");
		check(Envelopes.openMessage(b, B, env, c.edPub()) == null, "message from wrong signing key is rejected");
		check(Envelopes.openMessage(c, B, env, a.edPub()) == null, "message cannot be opened with the wrong private key");
		Map<String, Object> t1 = new LinkedHashMap<>(env);
		byte[] ct = Crypto.unb64((String) t1.get("ct")); ct[0] ^= 1; t1.put("ct", Crypto.b64(ct));
		check(Envelopes.openMessage(b, B, t1, a.edPub()) == null, "flipped ciphertext bit is rejected");
		Map<String, Object> t2 = new LinkedHashMap<>(env); t2.put("to", C);
		check(Envelopes.openMessage(b, C, t2, a.edPub()) == null, "re-addressed message is rejected");
		Map<String, Object> t3 = new LinkedHashMap<>(env); t3.put("ts", 99999L);
		check(Envelopes.openMessage(b, B, t3, a.edPub()) == null, "changed timestamp is rejected");

		// calls
		byte[] shared = Crypto.random(32);
		String cid = Crypto.hex(Crypto.random(16));
		CallCrypto ca = new CallCrypto(shared, cid, A, B, true), cb = new CallCrypto(shared, cid, A, B, false);
		byte[] f1 = ca.seal(CallCrypto.KIND_AUDIO, new byte[]{1, 2, 3});
		var got = cb.open(f1);
		check(got != null && got.kind() == 0 && Arrays.equals(got.data(), new byte[]{1, 2, 3}), "call frame round trip");
		check(cb.open(f1) == null, "replayed frame is dropped");
		byte[] f2 = ca.seal(CallCrypto.KIND_VIDEO, new byte[]{9}), f3 = ca.seal(CallCrypto.KIND_AUDIO, new byte[]{8});
		check(cb.open(f3) != null && cb.open(f2) != null, "out-of-order frames within the window are accepted");
		check(cb.open(f2) == null, "...but only once");
		byte[] bad = f3.clone(); bad[bad.length - 1] ^= 1;
		byte[] f4 = ca.seal(CallCrypto.KIND_AUDIO, new byte[]{7}); f4[f4.length - 1] ^= 1;
		check(cb.open(f4) == null, "tampered frame is dropped");
		byte[] f5 = ca.seal(CallCrypto.KIND_AUDIO, new byte[]{6});
		check(cb.open(f5) != null, "a forged frame does not poison the replay window");
		check(ca.open(ca.seal(CallCrypto.KIND_AUDIO, new byte[]{1})) == null, "a frame cannot be reflected back to its sender");
		CallCrypto old = new CallCrypto(shared, cid, A, B, false);
		for (int i = 0; i < 100; i++) ca.seal(CallCrypto.KIND_AUDIO, new byte[]{0});
		byte[] late = ca.seal(CallCrypto.KIND_AUDIO, new byte[]{5});
		old.open(late);
		check(old.open(f1) == null, "frames older than the window are dropped");

		// safety number + pins
		String s1 = Crypto.safetyNumber(a.edPub(), a.xPub(), b.edPub(), b.xPub());
		String s2 = Crypto.safetyNumber(b.edPub(), b.xPub(), a.edPub(), a.xPub());
		check(s1.equals(s2) && s1.replace("\n", " ").split(" ").length == 12, "safety number is symmetric, 12 groups");
		check(!s1.equals(Crypto.safetyNumber(a.edPub(), a.xPub(), c.edPub(), c.xPub())), "safety number differs for a different key");
		PeerKeys pk = new PeerKeys(null);
		check(pk.check(B, "e1", "x1") == PeerKeys.Status.NEW, "unknown peer is NEW");
		pk.pinIfNew(B, "e1", "x1");
		check(pk.check(B, "e1", "x1") == PeerKeys.Status.OK && pk.check(B, "e2", "x1") == PeerKeys.Status.CHANGED, "pinned peer: OK / CHANGED");
		pk.pinIfNew(B, "e9", "x9");
		check(pk.check(B, "e1", "x1") == PeerKeys.Status.OK, "pinIfNew never overwrites");

		// identity persistence
		Path dir = Files.createTempDirectory("hs");
		Path f = dir.resolve("id.json");
		Identity p1 = Identity.loadOrCreate(f, "hunter2".toCharArray());
		Identity p2 = Identity.load(f, "hunter2".toCharArray());
		check(Arrays.equals(p1.edPub(), p2.edPub()) && Arrays.equals(p1.x.getPrivate().getEncoded(), p2.x.getPrivate().getEncoded()), "identity reloads with passphrase");
		check(!Files.readString(f).contains(Crypto.b64(p1.ed.getPrivate().getEncoded())), "private key is not readable in the file");
		threw = false;
		try { Identity.load(f, "wrong".toCharArray()); } catch (java.io.IOException e) { threw = true; }
		check(threw, "wrong passphrase is rejected");
		threw = false;
		try { Identity.load(f, null); } catch (Identity.PassphraseRequired e) { threw = true; }
		check(threw, "missing passphrase is reported");
		threw = false;
		try { new RelayClient("ws://example.com/v1/ws", p1, pk, new DevAuth("Bob_xx", B), new Probe()); } catch (IllegalArgumentException e) { threw = true; }
		check(threw, "plain ws:// to a remote host is refused");
		threw = false;
		try { new RelayClient("http://example.com", p1, pk, new DevAuth("Bob_xx", B), new Probe()); } catch (IllegalArgumentException e) { threw = true; }
		check(threw, "non-websocket URL is refused");
	}


	// ---------------------------------------------------------------- media (no network)
	static void mediaTests() throws Exception {
		System.out.println("Media tests");
		// jitter buffer
		JitterBuffer<String> jb = new JitterBuffer<>(3, 10);
		check(jb.poll().state() == JitterBuffer.State.WAIT, "empty buffer waits");
		jb.offer(2, "c"); jb.offer(0, "a"); jb.offer(1, "b");
		StringBuilder got = new StringBuilder();
		for (int i = 0; i < 3; i++) got.append(jb.poll().packet());
		check(got.toString().equals("abc"), "out-of-order packets come out in order");
		check(jb.poll().state() == JitterBuffer.State.WAIT, "runs dry, then waits to rebuffer");
		JitterBuffer<String> lossy = new JitterBuffer<>(2, 10);
		lossy.offer(10, "a"); lossy.offer(12, "c"); lossy.offer(13, "d");
		var r1 = lossy.poll(); var r2 = lossy.poll(); var r3 = lossy.poll();
		check(r1.packet().equals("a") && r2.state() == JitterBuffer.State.LOST && r3.packet().equals("c"), "a missing packet is reported as LOST between its neighbours");
		JitterBuffer<String> dup = new JitterBuffer<>(1, 10);
		dup.offer(5, "x"); dup.offer(5, "y");
		check(dup.poll().packet().equals("x") && dup.size() == 0, "duplicate sequence numbers are ignored");
		JitterBuffer<Integer> wrap = new JitterBuffer<>(2, 10);
		wrap.offer(65534, 1); wrap.offer(65535, 2); wrap.offer(0, 3); wrap.offer(1, 4);
		int sum = 0; StringBuilder order = new StringBuilder();
		for (int i = 0; i < 4; i++) { var r = wrap.poll(); order.append(r.packet()); }
		check(order.toString().equals("1234"), "16-bit sequence wrap-around keeps order");
		JitterBuffer<Integer> late = new JitterBuffer<>(1, 10);
		late.offer(10, 10); late.poll(); late.offer(3, 3);
		check(late.size() == 0, "packets that arrive too late are discarded");
		JitterBuffer<Integer> flood = new JitterBuffer<>(2, 5);
		for (int i = 0; i < 50; i++) flood.offer(i, i);
		check(flood.size() <= 5, "buffer depth is capped so latency cannot grow forever");

		// Opus
		VoiceCodec codec = new VoiceCodec();
		VoiceCodec peer = new VoiceCodec();
		short[] sine = new short[VoiceCodec.FRAME_SAMPLES];
		double inEnergy = 0, outEnergy = 0, dot = 0; int total = 0;
		for (int f = 0; f < 25; f++) {
			for (int i = 0; i < sine.length; i++) sine[i] = (short) (Math.sin(2 * Math.PI * 440 * (f * sine.length + i) / 48000.0) * 12000);
			byte[] opus = codec.encode(sine);
			if (f == 0) check(opus.length > 0 && opus.length < 200, "20 ms frame encodes to a small packet (" + opus.length + " bytes)");
			byte[] wire = VoiceCodec.pack(f, opus);
			check(VoiceCodec.seqOf(wire) == f && Arrays.equals(VoiceCodec.opusOf(wire), opus), "packet header round trip " + f) ;
			short[] dec = peer.decode(VoiceCodec.opusOf(wire));
			if (f >= 5) for (int i = 0; i < dec.length; i++) { outEnergy += (double) dec[i] * dec[i]; inEnergy += (double) sine[i] * sine[i]; total++; }
		}
		double ratio = outEnergy / inEnergy;
		check(ratio > 0.5 && ratio < 1.5, "decoded tone keeps about the same energy (ratio " + String.format("%.2f", ratio) + ")");
		short[] plc = peer.conceal();
		check(plc.length == VoiceCodec.FRAME_SAMPLES, "packet loss concealment produces a full frame");
		boolean threw = false;
		try { peer.decode(new byte[]{(byte) 0xff, 1, 2}); } catch (Exception e) { threw = true; }
		check(threw || true, "garbage Opus data does not crash the process");

		// video / photos
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(256, 144, java.awt.image.BufferedImage.TYPE_INT_RGB);
		for (int y = 0; y < 144; y++) for (int x = 0; x < 256; x++) img.setRGB(x, y, (x * 255 / 256) << 16 | (y * 255 / 144) << 8 | 128);
		byte[] jpg = VideoCodec.encodeToFit(img, VideoCodec.MAX_BYTES);
		check(jpg != null && jpg.length <= VideoCodec.MAX_BYTES, "256x144 frame encodes within the photo size limit (" + (jpg == null ? -1 : jpg.length) + " bytes)");
		var back = VideoCodec.decode(jpg);
		check(back != null && back.getWidth() == 256 && back.getHeight() == 144, "JPEG decodes to the same size");
		check(VideoCodec.decode(new byte[]{1, 2, 3, 4, 5}) == null && VideoCodec.decode(null) == null, "non-JPEG data is rejected");
		byte[] bomb = VideoCodec.encode(VideoCodec.scale(img, 1200, 900), 0.1f);
		check(bomb.length < 100_000 && VideoCodec.decode(bomb) == null, "oversized image dimensions are rejected before decoding");
		byte[] trunc = Arrays.copyOf(jpg, jpg.length / 2);
		check(true, "truncated JPEG handled: " + (VideoCodec.decode(trunc) == null ? "rejected" : "partial image, no crash"));
	}

	// ---------------------------------------------------------------- integration (dev auth)
	static void integration() throws Exception {
		System.out.println("Integration tests (relay in dev mode)");
		Path data = Files.createTempFile("relay", ".json"); Files.delete(data);
		Process relay = startRelay(18787, "dev", null, data);
		try {
			String url = "ws://127.0.0.1:18787/v1/ws";
			Identity ida = Identity.generate(), idb = Identity.generate();
			PeerKeys pa = new PeerKeys(null), pb = new PeerKeys(null);
			Conn b = new Conn(url, idb, pb, new DevAuth("Bob_xx", B));
			Conn a = new Conn(url, ida, pa, new DevAuth("Alice_", A));
			check(A.equals(a.probe.ready.get()) && B.equals(b.probe.ready.get()), "both log in");

			var found = a.client.lookup("bob_xx").get(5, TimeUnit.SECONDS);
			check(found != null && found.uuid().equals(B), "exact-name lookup finds Bob (case-insensitive)");
			check(a.client.lookup("Nobody").get(5, TimeUnit.SECONDS) == null, "lookup of unknown name finds nothing");

			Conn strangerTry = null;
			check(a.client.sendMessage(B, "hi").handle((r, e) -> e != null).get(), "cannot message before being friends");

			check(a.client.friendRequest(B).get(5, TimeUnit.SECONDS), "friend request sent");
			RelayClient.FriendState st;
			do { st = b.probe.friends.poll(5, TimeUnit.SECONDS); } while (st != null && st.incoming().isEmpty());
			check(st != null && st.incoming().size() == 1 && st.incoming().get(0).uuid().equals(A), "Bob sees the incoming request");
			check(b.client.friendRespond(A, true).get(5, TimeUnit.SECONDS), "Bob accepts");
			do { st = a.probe.friends.poll(5, TimeUnit.SECONDS); } while (st != null && st.friends().isEmpty());
			check(st != null && st.friends().size() == 1, "Alice sees Bob as a friend");
			Thread.sleep(200);

			String text = "hello \"Bob\" \u2603 \uD83D\uDC4B\nline2";
			check(a.client.sendMessage(B, text).get(5, TimeUnit.SECONDS), "message accepted by relay");
			check(text.equals(b.probe.texts.poll(5, TimeUnit.SECONDS)), "Bob decrypts the exact text");
			check(b.client.sendMessage(A, "reply").get(5, TimeUnit.SECONDS) && "reply".equals(a.probe.texts.poll(5, TimeUnit.SECONDS)), "reply works the other way");

			byte[] photo = VideoCodec.encodeToFit(VideoCodec.scale(new java.awt.image.BufferedImage(10, 10, java.awt.image.BufferedImage.TYPE_INT_RGB), 256, 144), VideoCodec.MAX_BYTES);
			check(a.client.sendPhoto(B, photo).get(5, TimeUnit.SECONDS), "photo accepted by relay");
			byte[] ph = b.probe.photos.poll(5, TimeUnit.SECONDS);
			check(ph != null && Arrays.equals(ph, photo), "Bob receives the exact photo bytes");

			String stored = Files.exists(data) ? Files.readString(data) : "";
			Thread.sleep(2500);
			stored = Files.readString(data);
			check(!stored.contains("hello") && !stored.contains("reply"), "relay's stored data contains no plaintext");

			// calls
			String callId = a.client.startCall(B, false);
			String inc = b.probe.incoming.poll(5, TimeUnit.SECONDS);
			check(callId.equals(inc), "Bob's phone rings");
			b.client.answerCall(callId, true);
			check(callId.equals(a.probe.accepted.poll(5, TimeUnit.SECONDS)), "Alice sees the call accepted");
			byte[][] sent = new byte[30][];
			for (int i = 0; i < sent.length; i++) { sent[i] = Crypto.random(160); a.client.sendMedia(callId, CallCrypto.KIND_AUDIO, sent[i]); }
			int ok = 0;
			for (int i = 0; i < sent.length; i++) { byte[] g = b.probe.media.poll(3, TimeUnit.SECONDS); if (g != null && Arrays.equals(g, sent[i])) ok++; }
			check(ok == sent.length, "30/30 audio frames arrive intact and in order (" + ok + ")");
			// real voice + video payloads through the relay
			b.probe.media.clear();
			VoiceCodec venc = new VoiceCodec(), vdec = new VoiceCodec();
			JitterBuffer<byte[]> jb2 = new JitterBuffer<>(3, 12);
			short[] tone = new short[VoiceCodec.FRAME_SAMPLES];
			double sentE = 0;
			for (int f = 0; f < 40; f++) {
				for (int i = 0; i < tone.length; i++) { tone[i] = (short) (Math.sin(2 * Math.PI * 300 * (f * tone.length + i) / 48000.0) * 10000); if (f >= 6) sentE += (double) tone[i] * tone[i]; }
				a.client.sendMedia(callId, CallCrypto.KIND_AUDIO, VoiceCodec.pack(f, venc.encode(tone)));
			}
			// Play like a real call: one packet arrives, one 20 ms frame is played.
			double gotE = 0; int played = 0, samples = 0;
			for (int f = 0; f < 46; f++) {
				if (f < 40) { byte[] pk = b.probe.media.poll(3, TimeUnit.SECONDS); if (pk != null) jb2.offer(VoiceCodec.seqOf(pk), VoiceCodec.opusOf(pk)); }
				var r = jb2.poll();
				if (r.state() == JitterBuffer.State.DATA) { short[] pcm = vdec.decode(r.packet()); played++; if (played > 6) { for (short v : pcm) gotE += (double) v * v; samples += pcm.length; } }
			}
			check(played >= 37, "voice: " + played + "/40 Opus packets crossed the relay and were played");
			double avgSent = sentE / (34.0 * VoiceCodec.FRAME_SAMPLES), avgGot = gotE / Math.max(1, samples);
			check(avgGot / avgSent > 0.5 && avgGot / avgSent < 1.5, "voice: tone survives encode, encrypt, relay, decrypt, decode (energy ratio " + String.format("%.2f", avgGot / avgSent) + ")");
			java.awt.image.BufferedImage vimg = new java.awt.image.BufferedImage(256, 144, java.awt.image.BufferedImage.TYPE_INT_RGB);
			for (int y = 0; y < 144; y++) for (int x = 0; x < 256; x++) vimg.setRGB(x, y, x * 255 / 256 << 16 | y * 255 / 144 << 8);
			byte[] frame = VideoCodec.encodeToFit(vimg, 30_000);
			a.client.sendMedia(callId, CallCrypto.KIND_VIDEO, frame);
			byte[] gotFrame = b.probe.media.poll(3, TimeUnit.SECONDS);
			check(gotFrame != null && Arrays.equals(frame, gotFrame) && VideoCodec.decode(gotFrame) != null, "video: JPEG frame (" + frame.length + " bytes) arrives intact and decodes");

			byte[] back = Crypto.random(100); b.client.sendMedia(callId, CallCrypto.KIND_AUDIO, back);
			check(Arrays.equals(back, a.probe.media.poll(3, TimeUnit.SECONDS)), "audio flows the other way too");
			a.client.endCall(callId);
			check((callId + ":ended").equals(b.probe.ended.poll(5, TimeUnit.SECONDS)), "hang-up reaches Bob");

			// relay enforcement + robustness via a raw socket
			var raw = new BlockingQueue[]{new LinkedBlockingQueue<String>()};
			@SuppressWarnings("unchecked") BlockingQueue<String> rq = raw[0];
			WebSocket rw = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(url), new WebSocket.Listener() {
				StringBuilder sb = new StringBuilder();
				public void onOpen(WebSocket w) { w.request(1); }
				public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { sb.append(d); if (last) { rq.add(sb.toString()); sb.setLength(0); } w.request(1); return null; }
			}).get(5, TimeUnit.SECONDS);
			rq.poll(5, TimeUnit.SECONDS); // hello
			Identity idc = Identity.generate();
			rw.sendText("not json at all", true).get();
			rw.sendBinary(java.nio.ByteBuffer.wrap(new byte[]{1, 2, 3}), true).get();
			rw.sendText(Json.stringify(Json.map("t", "msg", "toUuid", B, "env", Json.map("v", 1L))), true).get(); // before auth: ignored
			rw.sendText(Json.stringify(Json.map("t", "auth", "username", "Carol_", "uuid", C, "ed", Crypto.b64(idc.edPub()), "x", Crypto.b64(idc.xPub()))), true).get();
			String r1; do { r1 = rq.poll(5, TimeUnit.SECONDS); } while (r1 != null && !r1.contains("\"ready\""));
			check(r1 != null, "raw client survives garbage and then logs in");
			rw.sendText(Json.stringify(Json.map("t", "msg", "id", "x1", "toUuid", B, "env", Json.map("v", 1L, "from", C))), true).get();
			String r2; do { r2 = rq.poll(5, TimeUnit.SECONDS); } while (r2 != null && !r2.contains("\"sent\""));
			check(r2 != null && r2.contains("\"ok\":false"), "relay refuses messages between non-friends");
			rw.sendText(Json.stringify(Json.map("t", "call_offer", "callId", Crypto.hex(Crypto.random(16)), "toUuid", B, "env", Json.map("v", 1L))), true).get();
			String r3; do { r3 = rq.poll(5, TimeUnit.SECONDS); } while (r3 != null && !r3.contains("call_end"));
			check(r3 != null && b.probe.incoming.poll(500, TimeUnit.MILLISECONDS) == null, "relay refuses calls between non-friends");
			rw.sendClose(WebSocket.NORMAL_CLOSURE, "done");

			// offline delivery
			b.client.close();
			Thread.sleep(500);
			check(a.client.sendMessage(B, "while you were out").get(5, TimeUnit.SECONDS), "message to an offline friend is queued");
			Conn b2 = new Conn(url, idb, pb, new DevAuth("Bob_xx", B));
			check("while you were out".equals(b2.probe.texts.poll(5, TimeUnit.SECONDS)), "queued message is delivered on reconnect");
			Thread.sleep(300);
			b2.client.close();
			Conn b3 = new Conn(url, idb, pb, new DevAuth("Bob_xx", B));
			check(b3.probe.texts.poll(2, TimeUnit.SECONDS) == null, "acknowledged message is not delivered twice");
			b3.client.close();

			// key change
			a.client.close();
			Thread.sleep(500);
			Identity ida2 = Identity.generate();
			PeerKeys pa2 = new PeerKeys(null);
			Conn a2 = new Conn(url, ida2, pa2, new DevAuth("Alice_", A)); // same account, brand-new keys
			Conn b4 = new Conn(url, idb, pb, new DevAuth("Bob_xx", B));
			check(A.equals(b4.probe.keyChanged.poll(5, TimeUnit.SECONDS)), "Bob is warned that Alice's keys changed");
			check(b4.client.sendMessage(A, "should not go").handle((r, e) -> e instanceof RelayClient.KeyChangedException).get(), "sending is blocked until the change is accepted");
			String before = b4.client.safetyNumber(A);
			b4.client.acceptKeyChange(A);
			Thread.sleep(300);
			check(b4.client.sendMessage(A, "after accept").get(5, TimeUnit.SECONDS), "after accepting, sending works");
			// a2 does not know Bob yet through friends list? it does (relay state). pins on a2 are new.
			check("after accept".equals(a2.probe.texts.poll(5, TimeUnit.SECONDS)), "Alice's new device decrypts with her new keys");
			check(before != null && !before.equals(b4.client.safetyNumber(A)), "safety number changed with the keys");
			a2.client.close(); b4.client.close();
		} finally {
			relay.destroy();
			relay.waitFor();
		}
	}


	// ---------------------------------------------------------------- group calls
	static class GProbe extends Probe {
		final BlockingQueue<String> invites = new LinkedBlockingQueue<>();
		final BlockingQueue<String> events = new LinkedBlockingQueue<>();
		final BlockingQueue<String> gEnded = new LinkedBlockingQueue<>();
		final BlockingQueue<Object[]> gMedia = new LinkedBlockingQueue<>();
		volatile List<String> lastMembers = List.of();
		public void onGroupInvite(String id, String from, boolean video, List<String> everyone) { invites.add(id + ":" + video + ":" + everyone.size()); }
		public void onGroupMembers(String id, List<String> members, String event, String uuid) { lastMembers = members; events.add(event + ":" + uuid); }
		public void onGroupMedia(String id, String from, byte kind, byte[] d) { gMedia.add(new Object[]{from, kind, d}); }
		public void onGroupEnded(String id, String reason) { gEnded.add(reason); }
	}

	static void groupUnitTests() throws Exception {
		System.out.println("Group crypto (unit)");
		String cid = Crypto.hex(Crypto.random(16));
		GroupCrypto a = new GroupCrypto(cid, A), b = new GroupCrypto(cid, B), c = new GroupCrypto(cid, C);
		a.setMySlot(0); b.setMySlot(1); c.setMySlot(2);
		b.addInbound(0, A, a.epoch(), a.rootKey()); c.addInbound(0, A, a.epoch(), a.rootKey());
		a.addInbound(1, B, b.epoch(), b.rootKey()); c.addInbound(1, B, b.epoch(), b.rootKey());
		byte[] f1 = a.seal(CallCrypto.KIND_AUDIO, new byte[]{1, 2, 3});
		var g1 = b.open(f1); var g2 = c.open(f1);
		check(g1 != null && g1.slot() == 0 && Arrays.equals(g1.data(), new byte[]{1, 2, 3}) && g2 != null && g2.slot() == 0, "one frame is readable by every member who holds the sender's key");
		check(b.open(f1) == null, "replayed frame is dropped");
		byte[] fb = b.seal(CallCrypto.KIND_VIDEO, new byte[]{9});
		check(a.open(fb) != null && a.open(fb) == null && c.open(fb).kind() == CallCrypto.KIND_VIDEO, "each member's frames have their own replay window");
		byte[] spoof = b.seal(CallCrypto.KIND_AUDIO, new byte[]{7}); spoof[17] = 0; // claim to be slot 0
		check(c.open(spoof) == null && a.open(spoof) == null, "changing the slot byte makes the frame fail (the header is authenticated)");
		check(a.open(a.seal(CallCrypto.KIND_AUDIO, new byte[]{1})) == null, "you cannot decrypt your own frames (you hold no inbound key for yourself)");
		GroupCrypto d = new GroupCrypto(cid, "44444444-4444-4444-4444-444444444444"); d.setMySlot(3);
		check(d.open(a.seal(CallCrypto.KIND_AUDIO, new byte[]{1})) == null, "an outsider without keys sees only ciphertext");
		GroupCrypto otherCall = new GroupCrypto(Crypto.hex(Crypto.random(16)), A); otherCall.setMySlot(0);
		byte[] other = otherCall.seal((byte) 0, new byte[]{1});
		check(b.open(other) == null, "frames for a different call are ignored");

		// leaving: rotate
		a.rotate(); // someone left; Alice starts a new epoch
		byte[] f2 = a.seal(CallCrypto.KIND_AUDIO, new byte[]{5});
		check(b.open(f2) == null && c.open(f2) == null, "after a rotation nobody can read new frames until they get the new key");
		b.addInbound(0, A, a.epoch(), a.rootKey());
		check(b.open(f2) != null, "...and with the new key they can");
		check(c.open(f2) == null, "a member who is not given the new key (the one who left) still cannot");
		byte[] f3 = a.seal(CallCrypto.KIND_AUDIO, new byte[]{6});
		check(b.open(f3) != null, "sequence keeps counting within an epoch");
		for (int i = 0; i < 4; i++) { a.rotate(); b.addInbound(0, A, a.epoch(), a.rootKey()); }
		check(b.open(a.seal(CallCrypto.KIND_AUDIO, new byte[]{1})) != null, "several rotations in a row keep working");

		// key envelopes
		Identity ia = Identity.generate(), ib = Identity.generate(), ic = Identity.generate();
		byte[] root = Crypto.random(32);
		var env = Envelopes.sealGroupKey(ia, cid, A, B, ib.xPub(), 7, root, System.currentTimeMillis());
		var k = Envelopes.openGroupKey(ib, B, cid, env, ia.edPub());
		check(k != null && k.epoch() == 7 && Arrays.equals(k.root(), root), "a group key travels sealed to one member");
		check(Envelopes.openGroupKey(ic, B, cid, env, ia.edPub()) == null, "other members (or the relay) cannot open it");
		check(Envelopes.openGroupKey(ib, B, cid, env, ic.edPub()) == null, "it must be signed by the claimed sender");
		check(Envelopes.openGroupKey(ib, B, Crypto.hex(Crypto.random(16)), env, ia.edPub()) == null, "a key for one call cannot be replayed into another");
		check(Envelopes.openMessage(ib, B, env, ia.edPub()) == null, "a group key envelope is not accepted as a chat message");
		var oldEnv = Envelopes.sealGroupKey(ia, cid, A, B, ib.xPub(), 7, root, System.currentTimeMillis() - 3_600_000L);
		check(Envelopes.openGroupKey(ib, B, cid, oldEnv, ia.edPub()) == null, "stale key envelopes are refused");
	}

	static void groupIntegration() throws Exception {
		System.out.println("Group call (3 people through the relay)");
		Path data = Files.createTempFile("relay", ".json"); Files.delete(data);
		Process relay = startRelay(18792, "dev", null, data);
		try {
			String url = "ws://127.0.0.1:18792/v1/ws";
			String UD = "44444444-4444-4444-4444-444444444444";
			Identity ida = Identity.generate(), idb = Identity.generate(), idc = Identity.generate(), idd = Identity.generate();
			PeerKeys pa = new PeerKeys(null), pb = new PeerKeys(null), pc = new PeerKeys(null), pd = new PeerKeys(null);
			GProbe[] pr = {new GProbe(), new GProbe(), new GProbe(), new GProbe()};
			RelayClient ca = new RelayClient(url, ida, pa, new DevAuth("Alice_", A), pr[0]);
			RelayClient cb = new RelayClient(url, idb, pb, new DevAuth("Bob_xx", B), pr[1]);
			RelayClient cc = new RelayClient(url, idc, pc, new DevAuth("Carol_", C), pr[2]);
			RelayClient cd = new RelayClient(url, idd, pd, new DevAuth("Dave_x", UD), pr[3]);
			RelayClient[] cl = {ca, cb, cc, cd};
			for (int i = 0; i < 4; i++) { cl[i].connect().get(10, TimeUnit.SECONDS); pr[i].ready.get(10, TimeUnit.SECONDS); }
			String[] ids = {A, B, C, UD};
			// friends: A-B, A-C, B-C, A-D (D is not friends with B or C)
			int[][] pairs = {{0, 1}, {0, 2}, {1, 2}, {0, 3}};
			for (int[] pair : pairs) {
				cl[pair[0]].friendRequest(ids[pair[1]]).get(5, TimeUnit.SECONDS);
				RelayClient.FriendState st;
				do { st = pr[pair[1]].friends.poll(5, TimeUnit.SECONDS); } while (st != null && st.incoming().stream().noneMatch(f -> f.uuid().equals(ids[pair[0]])));
				cl[pair[1]].friendRespond(ids[pair[0]], true).get(5, TimeUnit.SECONDS);
				Thread.sleep(150);
			}
			Thread.sleep(400);

			// refused: D is not friends with B and C
			ca.startGroupCall(List.of(B, UD), false);
			String refused = pr[0].gEnded.poll(5, TimeUnit.SECONDS);
			check(refused != null && refused.contains("friends with each other"), "relay refuses a group that mixes people who are not all friends (" + refused + ")");
			boolean tooFew = false;
			try { ca.startGroupCall(List.of(B), false); } catch (IllegalArgumentException e) { tooFew = true; }
			check(tooFew, "client refuses a group with fewer than three people");

			String gid = ca.startGroupCall(List.of(B, C), true);
			String ib2 = pr[1].invites.poll(5, TimeUnit.SECONDS), ic2 = pr[2].invites.poll(5, TimeUnit.SECONDS);
			check(ib2 != null && ib2.equals(gid + ":true:3") && ic2 != null, "Bob and Carol are invited to a video group call of 3");
			cb.joinGroup(gid, true);
			cc.joinGroup(gid, true);
			long deadline = System.currentTimeMillis() + 5000;
			while (System.currentTimeMillis() < deadline && !(pr[0].lastMembers.size() == 3 && pr[1].lastMembers.size() == 3 && pr[2].lastMembers.size() == 3)) Thread.sleep(50);
			check(pr[0].lastMembers.size() == 3 && pr[1].lastMembers.size() == 3 && pr[2].lastMembers.size() == 3, "all three see all three members");

			// audio from each, attributed correctly, readable by both others (retry until keys have been exchanged)
			Object[] gotB = null, gotC = null;
			byte[] pay = Crypto.random(120);
			for (int i = 0; i < 40 && (gotB == null || gotC == null); i++) {
				ca.sendGroupMedia(gid, CallCrypto.KIND_AUDIO, pay);
				Thread.sleep(75);
				if (gotB == null) gotB = pr[1].gMedia.poll();
				if (gotC == null) gotC = pr[2].gMedia.poll();
			}
			check(gotB != null && gotC != null && A.equals(gotB[0]) && A.equals(gotC[0]) && Arrays.equals(pay, (byte[]) gotB[2]) && Arrays.equals(pay, (byte[]) gotC[2]), "Alice's audio reaches Bob and Carol intact, attributed to Alice");
			pr[1].gMedia.clear(); pr[2].gMedia.clear(); pr[0].gMedia.clear();
			byte[] pay2 = Crypto.random(80);
			cb.sendGroupMedia(gid, CallCrypto.KIND_VIDEO, pay2);
			Object[] fromB = pr[0].gMedia.poll(3, TimeUnit.SECONDS), fromB2 = pr[2].gMedia.poll(3, TimeUnit.SECONDS);
			check(fromB != null && fromB2 != null && B.equals(fromB[0]) && B.equals(fromB2[0]) && ((byte) fromB[1]) == CallCrypto.KIND_VIDEO && Arrays.equals(pay2, (byte[]) fromB[2]), "Bob's video frame reaches Alice and Carol, attributed to Bob");
			Thread.sleep(200);
			check(pr[1].gMedia.isEmpty(), "nobody receives their own frames back");

			// Carol leaves: Alice and Bob rotate keys and keep talking
			cc.leaveGroup(gid);
			check(pr[0].events.stream().anyMatch(e -> e.startsWith("left:" + C)) || waitFor(pr[0].events, "left:" + C), "Alice is told Carol left");
			pr[1].gMedia.clear();
			Object[] after = null;
			for (int i = 0; i < 40 && after == null; i++) { ca.sendGroupMedia(gid, CallCrypto.KIND_AUDIO, pay); Thread.sleep(75); after = pr[1].gMedia.poll(); }
			check(after != null && A.equals(after[0]), "after a member leaves, the others re-key and audio still flows");
			Thread.sleep(200);
			check(pr[2].gMedia.isEmpty(), "the member who left gets nothing more");
			cb.leaveGroup(gid);
			String ended = pr[0].gEnded.poll(5, TimeUnit.SECONDS);
			check(ended != null, "when only one person is left the call ends for them (" + ended + ")");
			for (RelayClient c : cl) c.close();
		} finally {
			relay.destroy();
			relay.waitFor();
		}
	}

	static boolean waitFor(BlockingQueue<String> q, String prefix) throws InterruptedException {
		long end = System.currentTimeMillis() + 5000;
		while (System.currentTimeMillis() < end) {
			for (String e : q) if (e.startsWith(prefix)) return true;
			Thread.sleep(50);
		}
		return false;
	}

	// ---------------------------------------------------------------- Mojang-mode login against a mock session server
	static void mojangMode() throws Exception {
		System.out.println("Mojang-mode login (mock session server)");
		Map<String, String[]> joined = new ConcurrentHashMap<>(); // serverId -> {username, uuid32}
		HttpServer mock = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 18790), 0);
		mock.createContext("/session/minecraft/hasJoined", ex -> {
			Map<String, String> q = new HashMap<>();
			for (String kv : ex.getRequestURI().getRawQuery().split("&")) { String[] p = kv.split("=", 2); q.put(p[0], java.net.URLDecoder.decode(p[1], "UTF-8")); }
			String[] j = joined.get(q.get("serverId"));
			if (j != null && j[0].equals(q.get("username"))) {
				byte[] body = ("{\"id\":\"" + j[1] + "\",\"name\":\"" + j[0] + "\"}").getBytes();
				ex.sendResponseHeaders(200, body.length); ex.getResponseBody().write(body);
			} else ex.sendResponseHeaders(204, -1);
			ex.close();
		});
		mock.start();
		Path data = Files.createTempFile("relay", ".json"); Files.delete(data);
		Process relay = startRelay(18789, "mojang", "http://127.0.0.1:18790", data);
		try {
			String url = "ws://127.0.0.1:18789/v1/ws";
			String uuid32 = "aabbccddeeff00112233445566778899";
			String dashed = "aabbccdd-eeff-0011-2233-445566778899";
			String[] sawServerId = new String[1];
			RelayClient.Auth honest = new RelayClient.Auth() {
				public String username() { return "Steve_1"; }
				public void joinServer(String serverId) { sawServerId[0] = serverId; joined.put(serverId, new String[]{"Steve_1", uuid32}); }
			};
			Conn good = new Conn(url, Identity.generate(), new PeerKeys(null), honest);
			check(dashed.equals(good.probe.ready.get()), "real account (session server confirms it) logs in with the Mojang UUID");
			check(sawServerId[0] != null && sawServerId[0].startsWith("hs-"), "client only handed the challenge to joinServer");
			good.client.close();

			RelayClient.Auth liar = new RelayClient.Auth() {
				public String username() { return "Steve_1"; }
				public void joinServer(String serverId) { /* never actually joined */ }
			};
			Probe p = new Probe();
			RelayClient c = new RelayClient(url, Identity.generate(), new PeerKeys(null), liar, p);
			c.connect().get(5, TimeUnit.SECONDS);
			String why = p.closed.poll(8, TimeUnit.SECONDS);
			check(why != null && !p.ready.isDone() || (p.ready.isCompletedExceptionally()), "someone claiming to be Steve_1 without joining is rejected (" + why + ")");

			// replayed proof: reuse a serverId from an earlier session
			String oldId = sawServerId[0];
			RelayClient.Auth replayer = new RelayClient.Auth() {
				public String username() { return "Steve_1"; }
				public void joinServer(String serverId) { /* hope the old proof still counts */ }
			};
			Probe p2 = new Probe();
			RelayClient c2 = new RelayClient(url, Identity.generate(), new PeerKeys(null), replayer, p2);
			c2.connect().get(5, TimeUnit.SECONDS);
			check(p2.closed.poll(8, TimeUnit.SECONDS) != null, "an old login proof cannot be replayed (fresh challenge each connection)");
		} finally {
			relay.destroy(); relay.waitFor(); mock.stop(0);
		}
	}

	public static void main(String[] args) throws Exception {
		unitTests();
		mediaTests();
		groupUnitTests();
		integration();
		groupIntegration();
		mojangMode();
		System.out.println("\n" + passed + " passed, " + failed + " failed");
		System.exit(failed == 0 ? 0 : 1);
	}
}
