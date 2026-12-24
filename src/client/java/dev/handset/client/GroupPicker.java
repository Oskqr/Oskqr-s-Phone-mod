package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Pick two to five online friends and start a group call. */
final class GroupPicker {
	static final int MIN = 2;
	static final int MAX = 5;
	private static final int ROW = 17;

	private final Set<String> picked = new LinkedHashSet<>();
	private int scroll;

	void reset() {
		picked.clear();
		scroll = 0;
	}

	void scroll(double dy) {
		scroll = Math.max(0, scroll - (int) Math.signum(dy) * 14);
	}

	void render(GuiGraphicsExtractor g, Hits hits, PhoneScreen host, int x, int y, int w, int h, int mx, int my, boolean video) {
		OnlineManager online = OnlineManager.get();
		Ui.text(g, video ? "Group video call" : "Group call", x + 4, y + 4, Ui.WHITE);
		Ui.text(g, "Pick " + MIN + " to " + MAX + " friends (" + picked.size() + " picked)", x + 4, y + 15, Ui.GRAY);
		Ui.text(g, "They must all be friends with each other.", x + 4, y + 25, Ui.DIM);

		List<RelayClient.Friend> list = online.sortedFriends();
		int top = y + 38;
		int vh = h - 38 - 38;
		scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() * ROW - vh)));
		for (int i = 0; i < list.size(); i++) {
			RelayClient.Friend f = list.get(i);
			int ry = top + i * ROW - scroll;
			if (ry + ROW < top || ry > top + vh) continue;
			boolean on = picked.contains(f.uuid());
			boolean can = f.online();
			g.fill(x + 2, ry, x + w - 2, ry + ROW - 2, on ? 0xFF1B3A66 : Ui.PANEL);
			Ui.outline(g, x + 6, ry + 4, 8, 8, can ? Ui.GRAY : Ui.DIM);
			if (on) g.fill(x + 8, ry + 6, x + 12, ry + 10, Ui.GREEN);
			Ui.text(g, Ui.ellipsize(f.name(), w - 60), x + 19, ry + 4, can ? Ui.WHITE : Ui.DIM);
			if (!can) Ui.right(g, "offline", x + w - 6, ry + 4, Ui.DIM);
			hits.add(x + 2, ry, w - 4, ROW - 2, top, top + vh, () -> {
				if (!can) {
					online.toast(f.name() + " is offline");
				} else if (on) {
					picked.remove(f.uuid());
				} else if (picked.size() < MAX) {
					picked.add(f.uuid());
				} else {
					online.toast("At most " + MAX + " other people");
				}
			});
		}
		if (list.isEmpty()) Ui.text(g, "No friends yet", x + 6, top + 4, Ui.DIM);

		boolean ready = picked.size() >= MIN;
		hits.button(g, x + 2, y + h - 34, w - 4, 15, "Start " + (video ? "group video call" : "group call"), ready ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> {
			if (!ready) {
				online.toast("Pick at least " + MIN + " friends");
				return;
			}
			online.startGroupCall(new ArrayList<>(picked), video);
			picked.clear();
			host.focusCall();
		});
	}
}
