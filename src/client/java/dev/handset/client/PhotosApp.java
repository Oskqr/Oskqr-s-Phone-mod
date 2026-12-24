package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Grid of photos, a full-size viewer, sharing to friends, and a picker used by Messages. */
final class PhotosApp extends App {
	private static final int COLS = 3;
	private static final int MAX_THUMBS = 30;

	private final Hits hits = new Hits();
	private final Map<String, ImageTexture> thumbs = new HashMap<>();
	private final List<String> thumbOrder = new ArrayList<>();
	private List<String> files = new ArrayList<>();
	private String viewing;
	private ImageTexture full;
	private String fullName = "";
	private String pickFor;     // when set, tapping a photo sends it to this friend
	private boolean sharing;
	private boolean confirmDelete;
	private int scroll;
	private int madeThisFrame;

	PhotosApp(PhoneScreen host) {
		super(host, "photos", "Photos", "photos");
	}

	@Override
	void onOpen(String arg) {
		files = PhotoStore.list();
		viewing = null;
		pickFor = null;
		sharing = false;
		confirmDelete = false;
		scroll = 0;
		if (arg != null) {
			if (arg.startsWith("pick:")) pickFor = arg.substring(5);
			else viewing = arg;
		}
	}

	@Override
	void onClose() {
		for (ImageTexture t : thumbs.values()) t.close();
		thumbs.clear();
		thumbOrder.clear();
		if (full != null) full.close();
		full = null;
		fullName = "";
	}

	@Override
	boolean back() {
		if (sharing) {
			sharing = false;
			return true;
		}
		if (viewing != null) {
			viewing = null;
			confirmDelete = false;
			return true;
		}
		if (pickFor != null) {
			String uuid = pickFor;
			pickFor = null;
			host.openApp("messages", uuid);
			return true;
		}
		return false;
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		madeThisFrame = 0;
		if (viewing != null) renderViewer(g, x, y, w, h, mx, my);
		else renderGrid(g, x, y, w, h, mx, my);
	}

	private ImageTexture thumb(String name, int tw, int th) {
		ImageTexture t = thumbs.get(name);
		if (t != null) return t;
		if (madeThisFrame >= 2) return null; // spread decoding over a few frames
		madeThisFrame++;
		BufferedImage img = PhotoStore.load(name);
		if (img == null) return null;
		t = new ImageTexture(tw, th);
		t.set(img);
		thumbs.put(name, t);
		thumbOrder.add(name);
		while (thumbOrder.size() > MAX_THUMBS) {
			ImageTexture old = thumbs.remove(thumbOrder.remove(0));
			if (old != null) old.close();
		}
		return t;
	}

	private void renderGrid(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		Ui.text(g, pickFor == null ? "Photos" : "Choose a photo", x + 4, y + 4, Ui.WHITE);
		if (pickFor != null) {
			hits.button(g, x + w - 38, y + 2, 36, 12, "Cancel", Ui.PANEL_HI, mx, my, () -> back());
		}
		if (files.isEmpty()) {
			Ui.centered(g, "No photos yet", x + w / 2, y + 40, Ui.DIM);
			Ui.centered(g, "Take one with Camera", x + w / 2, y + 52, Ui.DIM);
			return;
		}
		int cell = (w - 4) / COLS;
		int tw = cell - 2;
		int th = tw * 9 / 16;
		int rowH = th + 2;
		int top = y + 18;
		int vh = h - 18;
		int rows = (files.size() + COLS - 1) / COLS;
		scroll = Math.max(0, Math.min(scroll, Math.max(0, rows * rowH - vh)));
		for (int i = 0; i < files.size(); i++) {
			int rx = x + 2 + (i % COLS) * cell;
			int ry = top + (i / COLS) * rowH - scroll;
			if (ry + th < top || ry > top + vh) continue;
			String name = files.get(i);
			g.fill(rx, ry, rx + tw, ry + th, Ui.PANEL);
			ImageTexture t = thumb(name, tw, th);
			if (t != null && t.hasImage()) t.draw(g, rx, ry);
			if (Ui.in(mx, my, rx, ry, tw, th) && my >= top) Ui.outline(g, rx, ry, tw, th, Ui.WHITE);
			hits.add(rx, ry, tw, th, top, top + vh, () -> {
				if (pickFor != null) {
					OnlineManager.get().sendPhoto(pickFor, name);
					String uuid = pickFor;
					pickFor = null;
					host.openApp("messages", uuid);
				} else {
					viewing = name;
					confirmDelete = false;
				}
			});
		}
	}

	private void renderViewer(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		String name = viewing;
		hits.button(g, x + 2, y + 2, 16, 12, "<", Ui.BLUE, mx, my, () -> {
			viewing = null;
			sharing = false;
			confirmDelete = false;
		});
		if (!fullName.equals(name)) {
			fullName = name;
			if (full != null) full.close();
			full = null;
			BufferedImage img = PhotoStore.load(name);
			if (img != null) {
				int maxW = w - 4;
				int maxH = h - 52;
				float scale = Math.min(maxW / (float) img.getWidth(), maxH / (float) img.getHeight());
				full = new ImageTexture(Math.max(1, Math.round(img.getWidth() * scale)), Math.max(1, Math.round(img.getHeight() * scale)));
				full.set(img);
			}
		}
		if (full == null) {
			Ui.centered(g, "Could not open this photo", x + w / 2, y + 40, Ui.RED);
		} else {
			int fx = x + (w - full.w) / 2;
			g.fill(x + 2, y + 18, x + w - 2, y + 18 + full.h + 2, 0xFF000000);
			full.draw(g, fx, y + 19);
		}
		int by = y + h - 30;
		if (sharing) {
			renderShare(g, x, y + 18, w, h - 20, mx, my, name);
			return;
		}
		int bw = (w - 10) / 3;
		hits.button(g, x + 2, by, bw, 14, "Share", Ui.BLUE, mx, my, () -> {
			if (OnlineManager.get().status() == OnlineManager.Status.ONLINE) sharing = true;
			else OnlineManager.get().toast("Connect in Settings to share");
		});
		hits.button(g, x + 4 + bw, by, bw, 14, "Camera", Ui.PANEL_HI, mx, my, () -> host.openApp("camera", null));
		hits.button(g, x + 6 + 2 * bw, by, bw, 14, confirmDelete ? "Sure?" : "Delete", Ui.RED, mx, my, () -> {
			if (confirmDelete) {
				PhotoStore.delete(name);
				ImageTexture t = thumbs.remove(name);
				if (t != null) t.close();
				thumbOrder.remove(name);
				files = PhotoStore.list();
				viewing = null;
				confirmDelete = false;
			} else confirmDelete = true;
		});
		Ui.centered(g, Ui.ellipsize(name, w - 8), x + w / 2, by + 18, Ui.DIM);
	}

	private void renderShare(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, String name) {
		g.fill(x, y, x + w, y + h, Ui.BG);
		Ui.text(g, "Send to...", x + 4, y + 4, Ui.WHITE);
		List<RelayClient.Friend> friends = OnlineManager.get().sortedFriends();
		if (friends.isEmpty()) Ui.text(g, "No friends yet", x + 4, y + 20, Ui.DIM);
		int ry = y + 18;
		for (RelayClient.Friend f : friends) {
			if (ry + 18 > y + h - 18) break;
			g.fill(x + 2, ry, x + w - 2, ry + 16, Ui.in(mx, my, x + 2, ry, w - 4, 16) ? Ui.PANEL_HI : Ui.PANEL);
			Ui.dot(g, x + 8, ry + 8, f.online() ? Ui.GREEN : Ui.DIM);
			Ui.text(g, Ui.ellipsize(f.name(), w - 24), x + 14, ry + 4, Ui.WHITE);
			hits.add(x + 2, ry, w - 4, 16, () -> {
				OnlineManager.get().sendPhoto(f.uuid(), name);
				sharing = false;
			});
			ry += 18;
		}
		hits.button(g, x + 2, y + h - 16, w - 4, 14, "Cancel", Ui.PANEL_HI, mx, my, () -> sharing = false);
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}

	@Override
	boolean scroll(double dy) {
		scroll = Math.max(0, scroll - (int) Math.signum(dy) * 16);
		return true;
	}
}
