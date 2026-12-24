package dev.handset.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.awt.image.BufferedImage;
import java.util.List;

/** Takes a photo of your game view. The phone closes for a moment so the picture is of the world. */
final class CameraApp extends App {
	private final Hits hits = new Hits();
	private boolean selfie;
	private ImageTexture last;
	private String lastName = "";

	CameraApp(PhoneScreen host) {
		super(host, "camera", "Camera", "camera");
	}

	@Override
	void onOpen(String arg) {
		refreshLast();
	}

	@Override
	void onClose() {
		if (last != null) last.close();
		last = null;
		lastName = "";
	}

	private void refreshLast() {
		List<String> photos = PhotoStore.list();
		String name = photos.isEmpty() ? "" : photos.get(0);
		if (name.equals(lastName) && last != null) return;
		lastName = name;
		if (last != null) last.close();
		last = null;
		if (!name.isEmpty()) {
			BufferedImage img = PhotoStore.load(name);
			if (img != null) {
				last = new ImageTexture(24, 24);
				last.set(img);
			}
		}
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		int vf = h - 70;
		g.fill(x + 2, y + 2, x + w - 2, y + 2 + vf, 0xFF000000);
		int c = 10;
		int col = 0xCCFFFFFF;
		int x0 = x + 8, x1 = x + w - 8, y0 = y + 8, y1 = y + vf - 4;
		g.fill(x0, y0, x0 + c, y0 + 1, col); g.fill(x0, y0, x0 + 1, y0 + c, col);
		g.fill(x1 - c, y0, x1, y0 + 1, col); g.fill(x1 - 1, y0, x1, y0 + c, col);
		g.fill(x0, y1 - 1, x0 + c, y1, col); g.fill(x0, y1 - c, x0 + 1, y1, col);
		g.fill(x1 - c, y1 - 1, x1, y1, col); g.fill(x1 - 1, y1 - c, x1, y1, col);
		Ui.centered(g, "Your game view is", x + w / 2, y + vf / 2 - 10, Ui.GRAY);
		Ui.centered(g, "the camera", x + w / 2, y + vf / 2 + 1, Ui.GRAY);

		int by = y + vf + 8;
		int half = (w - 10) / 2;
		hits.button(g, x + 2, by, half, 13, "Back camera", selfie ? Ui.PANEL_HI : Ui.ORANGE, mx, my, () -> selfie = false);
		hits.button(g, x + 4 + half, by, half, 13, "Selfie", selfie ? Ui.ORANGE : Ui.PANEL_HI, mx, my, () -> selfie = true);

		int cx = x + w / 2;
		int cy = y + h - 22;
		Ui.circle(g, cx, cy, 15, 0xFFE8E8EC);
		Ui.circle(g, cx, cy, 12, Ui.in(mx, my, cx - 15, cy - 15, 30, 30) ? 0xFFFFFFFF : 0xFFF5F5F7);
		hits.add(cx - 15, cy - 15, 30, 30, () -> {
			if (CaptureService.photoBusy()) return;
			CaptureService.requestPhoto(selfie);
		});

		if (last != null && last.hasImage()) {
			last.draw(g, x + 6, cy - 12);
			Ui.outline(g, x + 6, cy - 12, 24, 24, 0xAAFFFFFF);
			hits.add(x + 6, cy - 12, 24, 24, () -> host.openApp("photos", null));
		}
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}
}
