package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/** Recent calls and a quick-dial friends list. */
final class PhoneApp extends App {
	private static final int ROW = 22;

	private final Hits hits = new Hits();
	private final GroupPicker picker = new GroupPicker();
	private int tab; // 0 recents, 1 friends, 2 group
	private int scroll;

	PhoneApp(PhoneScreen host) {
		super(host, "phone", "Phone", "phone");
	}

	@Override
	int badge() {
		return ChatStore.get().missedCalls();
	}

	@Override
	void onOpen(String arg) {
		scroll = 0;
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		OnlineManager online = OnlineManager.get();
		int third = (w - 8) / 3;
		String[] names = {"Recents", "Friends", "Group"};
		for (int i = 0; i < 3; i++) {
			final int idx = i;
			hits.button(g, x + 2 + i * (third + 2), y + 2, third, 13, names[i], tab == i ? Ui.BLUE : Ui.PANEL_HI, mx, my, () -> {
				tab = idx;
				scroll = 0;
				picker.reset();
			});
		}

		if (online.status() != OnlineManager.Status.ONLINE) {
			Ui.centered(g, "Not connected", x + w / 2, y + 40, Ui.GRAY);
			Ui.centered(g, online.statusText().length() > 0 ? Ui.ellipsize(online.statusText(), w - 8) : "", x + w / 2, y + 52, Ui.DIM);
			hits.button(g, x + 12, y + 70, w - 24, 16, "Open Settings", Ui.BLUE, mx, my, () -> host.openApp("settings", null));
			if (tab == 0) listRecents(g, x, y + 96, w, h - 96, mx, my, online);
			return;
		}
		if (tab == 2) picker.render(g, hits, host, x, y + 18, w, h - 18, mx, my, false);
		else if (tab == 1) listFriends(g, x, y + 20, w, h - 20, mx, my, online);
		else listRecents(g, x, y + 20, w, h - 20, mx, my, online);
	}

	private void listRecents(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, OnlineManager online) {
		ChatStore.get().markCallsSeen();
		List<ChatStore.CallRec> calls = ChatStore.get().calls;
		if (calls.isEmpty()) {
			Ui.centered(g, "No recent calls", x + w / 2, y + 16, Ui.DIM);
			return;
		}
		scroll = Math.max(0, Math.min(scroll, Math.max(0, calls.size() * ROW - h)));
		for (int i = 0; i < calls.size(); i++) {
			ChatStore.CallRec c = calls.get(i);
			int ry = y + i * ROW - scroll;
			if (ry + ROW < y || ry > y + h) continue;
			g.fill(x + 2, ry, x + w - 2, ry + ROW - 2, Ui.PANEL);
			Ui.text(g, Ui.ellipsize(c.name, w - 40), x + 6, ry + 3, c.missed ? Ui.RED : Ui.WHITE);
			String kind = c.missed ? "Missed" : c.out ? "Outgoing" : "Incoming";
			String detail = kind + (c.video ? " video" : "") + (c.seconds > 0 ? "  " + Ui.duration(c.seconds) : "");
			Ui.text(g, Ui.ellipsize(detail, w - 40), x + 6, ry + 12, Ui.GRAY);
			Ui.right(g, Ui.ago(c.ts), x + w - 5, ry + 7, Ui.DIM);
			if (!c.uuid.isEmpty()) {
				hits.add(x + 2, ry, w - 4, ROW - 2, y, y + h, () -> {
					online.startCall(c.uuid, false);
					host.focusCall();
				});
			}
		}
	}

	private void listFriends(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, OnlineManager online) {
		List<RelayClient.Friend> list = online.sortedFriends();
		if (list.isEmpty()) {
			Ui.centered(g, "No friends yet", x + w / 2, y + 16, Ui.DIM);
			hits.button(g, x + 12, y + 32, w - 24, 16, "Open Contacts", Ui.BLUE, mx, my, () -> host.openApp("contacts", null));
			return;
		}
		scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() * ROW - h)));
		for (int i = 0; i < list.size(); i++) {
			RelayClient.Friend f = list.get(i);
			int ry = y + i * ROW - scroll;
			if (ry + ROW < y || ry > y + h) continue;
			g.fill(x + 2, ry, x + w - 2, ry + ROW - 2, Ui.PANEL);
			Ui.dot(g, x + 8, ry + 9, f.online() ? Ui.GREEN : Ui.DIM);
			Ui.text(g, Ui.ellipsize(f.name(), w - 70), x + 14, ry + 6, Ui.WHITE);
			boolean canCall = f.online();
			hits.add(x + w - 56, ry + 2, 26, ROW - 6, y, y + h, () -> {
				if (canCall) {
					online.startCall(f.uuid(), false);
					host.focusCall();
				} else {
					online.toast(f.name() + " is offline");
				}
			});
			Ui.button(g, x + w - 56, ry + 2, 26, ROW - 6, "Call", Ui.in(mx, my, x + w - 56, ry + 2, 26, ROW - 6), canCall ? Ui.GREEN : Ui.PANEL_HI);
			hits.add(x + w - 28, ry + 2, 24, ROW - 6, y, y + h, () -> {
				if (canCall) {
					online.startCall(f.uuid(), true);
					host.focusCall();
				} else {
					online.toast(f.name() + " is offline");
				}
			});
			Ui.button(g, x + w - 28, ry + 2, 24, ROW - 6, "Vid", Ui.in(mx, my, x + w - 28, ry + 2, 24, ROW - 6), canCall ? Ui.BLUE : Ui.PANEL_HI);
		}
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}

	@Override
	boolean scroll(double dy) {
		if (tab == 2) picker.scroll(dy);
		else scroll = Math.max(0, scroll - (int) Math.signum(dy) * 14);
		return true;
	}
}
