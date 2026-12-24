package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/** Start a video call. The "camera" is your view of the game. */
final class VideoApp extends App {
	private static final int ROW = 24;
	private final Hits hits = new Hits();
	private final GroupPicker picker = new GroupPicker();
	private boolean picking;
	private int scroll;

	VideoApp(PhoneScreen host) {
		super(host, "video", "Video", "video");
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		OnlineManager online = OnlineManager.get();
		if (picking) {
			hits.button(g, x + w - 38, y + 2, 36, 12, "Back", Ui.PANEL_HI, mx, my, () -> {
				picking = false;
				picker.reset();
			});
			picker.render(g, hits, host, x, y + 14, w, h - 14, mx, my, true);
			return;
		}
		Ui.text(g, "Video", x + 4, y + 4, Ui.WHITE);
		Ui.text(g, "Friends see your game view.", x + 4, y + 15, Ui.DIM);
		if (online.status() == OnlineManager.Status.ONLINE) {
			hits.button(g, x + w - 42, y + 2, 40, 12, "Group", Ui.BLUE, mx, my, () -> picking = true);
		}
		if (online.status() != OnlineManager.Status.ONLINE) {
			Ui.centered(g, "Not connected", x + w / 2, y + 50, Ui.GRAY);
			hits.button(g, x + 12, y + 66, w - 24, 16, "Open Settings", Ui.BLUE, mx, my, () -> host.openApp("settings", null));
			return;
		}
		List<RelayClient.Friend> list = online.sortedFriends();
		if (list.isEmpty()) {
			Ui.centered(g, "No friends yet", x + w / 2, y + 50, Ui.DIM);
			return;
		}
		int top = y + 28;
		int vh = h - 28;
		scroll = Math.max(0, Math.min(scroll, Math.max(0, list.size() * ROW - vh)));
		for (int i = 0; i < list.size(); i++) {
			RelayClient.Friend f = list.get(i);
			int ry = top + i * ROW - scroll;
			if (ry + ROW < top || ry > top + vh) continue;
			g.fill(x + 2, ry, x + w - 2, ry + ROW - 2, Ui.PANEL);
			Ui.dot(g, x + 8, ry + 10, f.online() ? Ui.GREEN : Ui.DIM);
			Ui.text(g, Ui.ellipsize(f.name(), w - 56), x + 14, ry + 7, Ui.WHITE);
			boolean canCall = f.online();
			Ui.button(g, x + w - 38, ry + 3, 34, ROW - 8, "Video", Ui.in(mx, my, x + w - 38, ry + 3, 34, ROW - 8), canCall ? Ui.GREEN : Ui.PANEL_HI);
			hits.add(x + w - 38, ry + 3, 34, ROW - 8, top, top + vh, () -> {
				if (canCall) {
					online.startCall(f.uuid(), true);
					host.focusCall();
				} else {
					online.toast(f.name() + " is offline");
				}
			});
		}
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}

	@Override
	boolean back() {
		if (picking) {
			picking = false;
			picker.reset();
			return true;
		}
		return false;
	}

	@Override
	boolean scroll(double dy) {
		if (picking) {
			picker.scroll(dy);
			return true;
		}
		scroll = Math.max(0, scroll - (int) Math.signum(dy) * 14);
		return true;
	}
}
