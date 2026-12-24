package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.lwjgl.glfw.GLFW;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Conversations, bubbles and a compose bar. Messages are end-to-end encrypted by the relay client. */
final class MessagesApp extends App {
	private static final int ROW = 24;
	private static final int THUMB_W = 76;
	private static final int THUMB_H = 43;
	private static final int MAX_THUMBS = 12;

	private final Hits hits = new Hits();
	private final TextField input = new TextField(1500, false, false, "Message");
	private final Map<String, ImageTexture> thumbs = new HashMap<>();
	private final List<String> thumbOrder = new ArrayList<>();
	private String thread;
	private int listScroll;
	private int threadScroll;

	MessagesApp(PhoneScreen host) {
		super(host, "messages", "Messages", "messages");
	}

	String openThread() {
		return thread;
	}

	@Override
	int badge() {
		return ChatStore.get().unreadTotal();
	}

	@Override
	void onOpen(String arg) {
		if (arg != null && !arg.isEmpty()) {
			thread = arg;
			threadScroll = 0;
		}
	}

	@Override
	void onClose() {
		for (ImageTexture t : thumbs.values()) t.close();
		thumbs.clear();
		thumbOrder.clear();
	}

	@Override
	boolean capturesTyping() {
		return thread != null;
	}

	@Override
	boolean back() {
		if (thread != null) {
			thread = null;
			input.clear();
			return true;
		}
		return false;
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		if (thread == null) renderList(g, x, y, w, h, mx, my);
		else renderThread(g, x, y, w, h, mx, my);
	}

	// ------------------------------------------------------------ conversation list

	private void renderList(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		OnlineManager online = OnlineManager.get();
		ChatStore store = ChatStore.get();
		Ui.text(g, "Messages", x + 4, y + 4, Ui.WHITE);
		if (online.status() != OnlineManager.Status.ONLINE) {
			Ui.text(g, Ui.ellipsize("Offline - " + online.statusText(), w - 8), x + 4, y + 15, Ui.DIM);
		}

		// Everyone we can talk to or have talked to, most recent conversation first.
		List<String> ids = new ArrayList<>();
		for (RelayClient.Friend f : online.friends().friends()) ids.add(f.uuid());
		for (String u : store.threads.keySet()) if (!ids.contains(u)) ids.add(u);
		ids.sort((a, b) -> Long.compare(lastTs(store, b), lastTs(store, a)));

		int top = y + 26;
		int vh = h - 26;
		if (ids.isEmpty()) {
			Ui.centered(g, "No conversations", x + w / 2, top + 20, Ui.DIM);
			Ui.centered(g, "Add friends in Contacts", x + w / 2, top + 32, Ui.DIM);
			return;
		}
		listScroll = Math.max(0, Math.min(listScroll, Math.max(0, ids.size() * ROW - vh)));
		for (int i = 0; i < ids.size(); i++) {
			String uuid = ids.get(i);
			int ry = top + i * ROW - listScroll;
			if (ry + ROW < top || ry > top + vh) continue;
			boolean hover = Ui.in(mx, my, x + 2, ry, w - 4, ROW - 2) && my >= top;
			g.fill(x + 2, ry, x + w - 2, ry + ROW - 2, hover ? Ui.PANEL_HI : Ui.PANEL);
			Ui.dot(g, x + 8, ry + 9, online.friendOnline(uuid) ? Ui.GREEN : Ui.DIM);
			Ui.text(g, Ui.ellipsize(online.nameOf(uuid), w - 50), x + 14, ry + 3, Ui.WHITE);
			List<ChatStore.Msg> t = store.threads.get(uuid);
			String preview = "";
			if (t != null && !t.isEmpty()) {
				ChatStore.Msg last = t.get(t.size() - 1);
				preview = (last.out ? "You: " : "") + (last.kind.equals("photo") ? "Photo" : last.text.replace('\n', ' '));
			}
			Ui.text(g, Ui.ellipsize(preview, w - 36), x + 14, ry + 13, Ui.GRAY);
			Ui.badge(g, x + w - 6, ry + 6, store.unread.getOrDefault(uuid, 0));
			hits.add(x + 2, ry, w - 4, ROW - 2, top, top + vh, () -> {
				thread = uuid;
				threadScroll = 0;
				input.clear();
			});
		}
	}

	private static long lastTs(ChatStore store, String uuid) {
		List<ChatStore.Msg> t = store.threads.get(uuid);
		return t == null || t.isEmpty() ? 0 : t.get(t.size() - 1).ts;
	}

	// ------------------------------------------------------------ one conversation

	private int msgHeight(ChatStore.Msg m, int maxTextW) {
		if (m.kind.equals("photo")) return THUMB_H + 8;
		return Ui.wrap(m.text, maxTextW).size() * 10 + 8;
	}

	private void renderThread(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		OnlineManager online = OnlineManager.get();
		ChatStore store = ChatStore.get();
		String uuid = thread;
		store.markRead(uuid);

		hits.button(g, x + 2, y + 2, 16, 12, "<", Ui.BLUE, mx, my, () -> {
			thread = null;
			input.clear();
		});
		Ui.centered(g, Ui.ellipsize(online.nameOf(uuid), w - 70), x + w / 2, y + 4, Ui.WHITE);
		boolean friendOnline = online.friendOnline(uuid);
		hits.button(g, x + w - 26, y + 2, 24, 12, "Call", friendOnline ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> {
			if (friendOnline) {
				online.startCall(uuid, false);
				host.focusCall();
			} else {
				online.toast(online.nameOf(uuid) + " is offline");
			}
		});

		boolean blocked = online.keyBlocked(uuid);
		int composeH = 26;
		int areaTop = y + 17;
		int areaBottom = y + h - composeH - 2;
		int maxTextW = w - 36;
		List<ChatStore.Msg> msgs = store.thread(uuid);

		g.enableScissor(x, areaTop, x + w, areaBottom);
		int total = 0;
		for (ChatStore.Msg m : msgs) total += msgHeight(m, maxTextW) + 3;
		int visible = areaBottom - areaTop;
		threadScroll = Math.max(0, Math.min(threadScroll, Math.max(0, total - visible)));
		int cursor = areaBottom + threadScroll; // bottom edge of the newest message
		for (int i = msgs.size() - 1; i >= 0 && cursor > areaTop - 200; i--) {
			ChatStore.Msg m = msgs.get(i);
			int bh = msgHeight(m, maxTextW);
			int by = cursor - bh;
			cursor = by - 3;
			if (by + bh < areaTop || by > areaBottom) continue;
			drawBubble(g, x, by, w, bh, m, maxTextW, areaTop, areaBottom);
		}
		g.disableScissor();
		if (msgs.isEmpty()) Ui.centered(g, "No messages yet", x + w / 2, areaTop + 20, Ui.DIM);

		int cy = y + h - composeH;
		if (blocked) {
			g.fill(x + 2, cy, x + w - 2, cy + composeH - 2, 0xFF3A1C1C);
			Ui.text(g, "Security keys changed", x + 6, cy + 3, Ui.RED);
			hits.button(g, x + w - 44, cy + 11, 40, 11, "Review", Ui.RED, mx, my, () -> host.openApp("contacts", uuid));
			return;
		}
		if (online.status() != OnlineManager.Status.ONLINE) {
			Ui.centered(g, "Offline", x + w / 2, cy + 8, Ui.DIM);
			return;
		}
		input.draw(g, x + 2, cy, w - 4 - 52, composeH - 2, true);
		hits.button(g, x + w - 52, cy, 24, composeH - 2, "Pic", Ui.PANEL_HI, mx, my, () -> host.openApp("photos", "pick:" + uuid));
		hits.button(g, x + w - 26, cy, 24, composeH - 2, "Go", Ui.BLUE, mx, my, this::send);
	}

	private void drawBubble(GuiGraphicsExtractor g, int x, int by, int w, int bh, ChatStore.Msg m, int maxTextW, int clipTop, int clipBottom) {
		int bubbleW;
		List<String> lines = null;
		if (m.kind.equals("photo")) {
			bubbleW = THUMB_W + 6;
		} else {
			lines = Ui.wrap(m.text, maxTextW);
			int widest = 0;
			for (String l : lines) widest = Math.max(widest, Ui.width(l));
			bubbleW = widest + 10;
		}
		int bx = m.out ? x + w - 4 - bubbleW : x + 4;
		Ui.round(g, bx, by, bubbleW, bh, 5, m.out ? Ui.BLUE : Ui.BUBBLE_IN);
		if (lines != null) {
			for (int i = 0; i < lines.size(); i++) Ui.text(g, lines.get(i), bx + 5, by + 4 + i * 10, Ui.WHITE);
		} else {
			ImageTexture t = thumb(m.file);
			if (t != null && t.hasImage()) t.draw(g, bx + 3, by + 4);
			else Ui.text(g, "Photo", bx + 5, by + 4, Ui.GRAY);
			String file = m.file;
			hits.add(bx, by, bubbleW, bh, clipTop, clipBottom, () -> host.openApp("photos", file));
		}
	}

	private ImageTexture thumb(String file) {
		ImageTexture t = thumbs.get(file);
		if (t != null) return t;
		BufferedImage img = PhotoStore.load(file);
		if (img == null) return null;
		t = new ImageTexture(THUMB_W, THUMB_H);
		t.set(img);
		thumbs.put(file, t);
		thumbOrder.add(file);
		while (thumbOrder.size() > MAX_THUMBS) {
			ImageTexture old = thumbs.remove(thumbOrder.remove(0));
			if (old != null) old.close();
		}
		return t;
	}

	private void send() {
		String text = input.text().strip();
		if (text.isEmpty() || thread == null) return;
		OnlineManager.get().sendText(thread, text);
		input.clear();
		threadScroll = 0;
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}

	@Override
	boolean key(int key) {
		if (thread == null) return false;
		if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
			send();
			return true;
		}
		return input.key(key);
	}

	@Override
	boolean typed(String s) {
		if (thread == null) return false;
		input.type(s);
		return true;
	}

	@Override
	boolean scroll(double dy) {
		int d = (int) Math.signum(dy) * 16;
		if (thread == null) listScroll = Math.max(0, listScroll - d);
		else threadScroll = Math.max(0, threadScroll + d);
		return true;
	}
}
