package dev.handset.client;

import dev.handset.online.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local message history and call log. Stored in config/handset/chats.json (plain text on your own disk). */
final class ChatStore {
	static final class Msg {
		boolean out;
		long ts;
		String kind = "text"; // "text" or "photo"
		String text = "";     // text body, or empty for photos
		String file = "";     // photo file name inside the photos folder
	}

	static final class CallRec {
		String uuid = "";
		String name = "";
		boolean out;
		boolean video;
		boolean missed;
		long ts;
		int seconds;
	}

	private static final int MAX_PER_THREAD = 300;
	private static final int MAX_CALLS = 60;
	private static ChatStore instance;

	final Map<String, List<Msg>> threads = new LinkedHashMap<>();
	final Map<String, Integer> unread = new HashMap<>();
	final Map<String, String> names = new HashMap<>();
	final List<CallRec> calls = new ArrayList<>();
	private boolean dirty;

	static ChatStore get() {
		if (instance == null) {
			instance = new ChatStore();
			instance.load();
		}
		return instance;
	}

	private Path file() {
		return Settings.dir().resolve("chats.json");
	}

	@SuppressWarnings("unchecked")
	private void load() {
		try {
			if (!Files.exists(file())) return;
			Map<String, Object> root = Json.parseObject(Files.readString(file(), StandardCharsets.UTF_8));
			if (root.get("names") instanceof Map<?, ?> n) for (Map.Entry<?, ?> e : n.entrySet()) names.put((String) e.getKey(), (String) e.getValue());
			if (root.get("unread") instanceof Map<?, ?> u) for (Map.Entry<?, ?> e : u.entrySet()) unread.put((String) e.getKey(), ((Long) e.getValue()).intValue());
			if (root.get("threads") instanceof Map<?, ?> t) {
				for (Map.Entry<?, ?> e : t.entrySet()) {
					List<Msg> list = new ArrayList<>();
					for (Object o : (List<Object>) e.getValue()) {
						Map<String, Object> m = (Map<String, Object>) o;
						Msg msg = new Msg();
						msg.out = Boolean.TRUE.equals(m.get("out"));
						msg.ts = (Long) m.get("ts");
						msg.kind = (String) m.get("kind");
						msg.text = (String) m.get("text");
						msg.file = (String) m.get("file");
						list.add(msg);
					}
					threads.put((String) e.getKey(), list);
				}
			}
			if (root.get("calls") instanceof List<?> cl) {
				for (Object o : cl) {
					Map<String, Object> m = (Map<String, Object>) o;
					CallRec c = new CallRec();
					c.uuid = (String) m.get("uuid");
					c.name = (String) m.get("name");
					c.out = Boolean.TRUE.equals(m.get("out"));
					c.video = Boolean.TRUE.equals(m.get("video"));
					c.missed = Boolean.TRUE.equals(m.get("missed"));
					c.ts = (Long) m.get("ts");
					c.seconds = ((Long) m.get("seconds")).intValue();
					calls.add(c);
				}
			}
		} catch (IOException | RuntimeException e) {
			threads.clear();
			calls.clear();
			unread.clear();
		}
	}

	void saveIfDirty() {
		if (!dirty) return;
		dirty = false;
		Map<String, Object> th = new LinkedHashMap<>();
		for (Map.Entry<String, List<Msg>> e : threads.entrySet()) {
			List<Object> l = new ArrayList<>();
			for (Msg m : e.getValue()) l.add(Json.map("out", m.out, "ts", m.ts, "kind", m.kind, "text", m.text, "file", m.file));
			th.put(e.getKey(), l);
		}
		List<Object> cl = new ArrayList<>();
		for (CallRec c : calls) cl.add(Json.map("uuid", c.uuid, "name", c.name, "out", c.out, "video", c.video, "missed", c.missed, "ts", c.ts, "seconds", (long) c.seconds));
		Map<String, Object> un = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> e : unread.entrySet()) un.put(e.getKey(), (long) e.getValue());
		try {
			Files.createDirectories(Settings.dir());
			Files.writeString(file(), Json.stringify(Json.map("names", new LinkedHashMap<String, Object>(names), "unread", un, "threads", th, "calls", cl)), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
			dirty = true;
		}
	}

	List<Msg> thread(String uuid) {
		return threads.computeIfAbsent(uuid, k -> new ArrayList<>());
	}

	void addMessage(String uuid, String name, Msg m, boolean markUnread) {
		names.put(uuid, name);
		List<Msg> t = thread(uuid);
		t.add(m);
		while (t.size() > MAX_PER_THREAD) t.remove(0);
		if (markUnread) unread.merge(uuid, 1, Integer::sum);
		dirty = true;
	}

	void markRead(String uuid) {
		if (unread.remove(uuid) != null) dirty = true;
	}

	int unreadTotal() {
		int n = 0;
		for (int v : unread.values()) n += v;
		return n;
	}

	int missedCalls() {
		int n = 0;
		for (CallRec c : calls) if (c.missed && c.ts > lastSeenCalls) n++;
		return n;
	}

	long lastSeenCalls = 0;

	void markCallsSeen() {
		lastSeenCalls = System.currentTimeMillis();
	}

	void addCall(CallRec c) {
		calls.add(0, c);
		while (calls.size() > MAX_CALLS) calls.remove(calls.size() - 1);
		names.put(c.uuid, c.name);
		dirty = true;
	}

	String nameOf(String uuid) {
		return names.getOrDefault(uuid, uuid.length() > 8 ? uuid.substring(0, 8) : uuid);
	}
}
