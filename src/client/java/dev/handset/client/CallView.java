package dev.handset.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Full-screen call UI: ringing, in-call controls, video, and the participant view for group calls. */
final class CallView {
	private final Hits hits = new Hits();
	private final Map<String, ImageTexture> tiles = new HashMap<>();
	private BufferedImage lastLocal;
	private long lastLocalAt;

	boolean minimizeHit(int x, int y, int mx, int my) {
		return Ui.in(mx, my, x + 2, y + 2, 18, 12);
	}

	void close() {
		for (ImageTexture t : tiles.values()) t.close();
		tiles.clear();
	}

	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, OnlineManager.Call call) {
		hits.clear();
		OnlineManager online = OnlineManager.get();
		Ui.button(g, x + 2, y + 2, 18, 12, "v", Ui.in(mx, my, x + 2, y + 2, 18, 12), Ui.PANEL_HI);

		String title = call.group ? "Group call" : call.peerName;
		Ui.big(g, Ui.ellipsize(title, (int) ((w - 50) / 1.5f)), x + w / 2, y + 6, 1.5f, Ui.WHITE, false);
		String status = switch (call.phase) {
			case RINGING_OUT -> call.group ? "Ringing everyone..." : "Calling...";
			case RINGING_IN -> call.group ? "Group " + (call.video ? "video " : "") + "invite" : call.video ? "Incoming video call" : "Incoming call";
			case ACTIVE -> Ui.duration(call.seconds()) + (call.group ? "  -  " + call.members.size() + " in call" : "");
		};
		Ui.centered(g, status, x + w / 2, y + 22, Ui.GRAY);
		if (call.group) Ui.centered(g, Ui.ellipsize(call.peerName.replaceFirst("^Group: ", ""), w - 8), x + w / 2, y + 33, Ui.DIM);
		else securityLine(g, x, y + 33, w, online, call);

		int top = y + 46;
		boolean active = call.phase == OnlineManager.CallPhase.ACTIVE;
		if (call.group && active) {
			if (call.video) groupTiles(g, x, top, w, call);
			else groupRows(g, x, top, w, call);
			groupSecurity(g, x, y + h - 76, w, online, call);
		} else if (call.video && active) {
			oneToOneVideo(g, x, top, w, call);
		} else {
			int cx = x + w / 2;
			Ui.circle(g, cx, top + 30, 24, Ui.PANEL_HI);
			String initial = call.group ? "G" : call.peerName.isEmpty() ? "?" : call.peerName.substring(0, 1).toUpperCase();
			Ui.big(g, initial, cx, top + 21, 2.5f, Ui.WHITE, false);
		}

		VoiceEngine v = call.voice;
		if (v != null && !call.group) {
			int my0 = y + h - 74;
			meter(g, x + 6, my0, w - 12, v.micLevel(), "You");
			meter(g, x + 6, my0 + 11, w - 12, v.remoteLevel(), "Them");
		}
		if (v != null && !v.problem().isEmpty()) Ui.centered(g, v.problem(), x + w / 2, y + h - 86, Ui.RED);

		if (call.video && active) {
			boolean on = CaptureService.selfieVideo();
			hits.button(g, x + 4, y + h - 58, w - 8, 13, on ? "Selfie camera: ON  (tap for back camera)" : "Selfie camera: off  (tap to flip)", on ? Ui.ORANGE : Ui.PANEL_HI, mx, my, () -> CaptureService.setSelfieVideo(!CaptureService.selfieVideo()));
			if (on) Ui.centered(g, "Close the phone to send your selfie view", x + w / 2, y + h - 45 - 12, Ui.DIM);
		}

		int by = y + h - 42;
		if (call.phase == OnlineManager.CallPhase.RINGING_IN) {
			int bw = (w - 14) / 2;
			hits.button(g, x + 4, by, bw, 26, "Decline", Ui.RED, mx, my, online::declineCall);
			hits.button(g, x + 10 + bw, by, bw, 26, call.group ? "Join" : "Accept", Ui.GREEN, mx, my, online::acceptCall);
		} else {
			int bw = (w - 18) / 4;
			hits.button(g, x + 4, by, bw, 26, call.muted ? "Unmute" : "Mute", call.muted ? Ui.ORANGE : Ui.PANEL_HI, mx, my, () -> online.setMuted(!call.muted));
			hits.button(g, x + 8 + bw, by, bw, 26, "Vol-", Ui.PANEL_HI, mx, my, () -> {
				Settings.get().volume = Math.max(0, Settings.get().volume - 2);
				Settings.save();
			});
			hits.button(g, x + 12 + 2 * bw, by, bw, 26, "Vol+", Ui.PANEL_HI, mx, my, () -> {
				Settings.get().volume = Math.min(20, Settings.get().volume + 2);
				Settings.save();
			});
			hits.button(g, x + 16 + 3 * bw, by, bw, 26, call.group ? "Leave" : "End", Ui.RED, mx, my, online::hangUp);
		}
	}

	private void securityLine(GuiGraphicsExtractor g, int x, int y, int w, OnlineManager online, OnlineManager.Call call) {
		boolean blocked = online.keyBlocked(call.peerUuid);
		boolean ver = online.verified(call.peerUuid);
		String sec = blocked ? "Security keys changed" : ver ? "Encrypted - verified" : "Encrypted - not verified";
		Ui.centered(g, sec, x + w / 2, y, blocked ? Ui.RED : ver ? Ui.GREEN : Ui.DIM);
	}

	private void groupSecurity(GuiGraphicsExtractor g, int x, int y, int w, OnlineManager online, OnlineManager.Call call) {
		int unverified = 0;
		for (String u : call.members) if (!u.equals(online.selfUuid()) && !online.verified(u)) unverified++;
		Ui.centered(g, unverified == 0 ? "Encrypted - everyone verified" : "Encrypted - " + unverified + " not verified", x + w / 2, y, unverified == 0 ? Ui.GREEN : Ui.DIM);
	}

	private void meter(GuiGraphicsExtractor g, int x, int y, int w, float level, String label) {
		Ui.text(g, label, x, y, Ui.DIM);
		int bx = x + 30;
		int bw = w - 30;
		g.fill(bx, y + 2, bx + bw, y + 6, Ui.PANEL_HI);
		g.fill(bx, y + 2, bx + (int) (bw * Math.max(0f, Math.min(1f, level))), y + 6, Ui.GREEN);
	}

	// ------------------------------------------------------------ one-to-one video

	private ImageTexture tile(String key, int tw, int th) {
		ImageTexture t = tiles.get(key);
		if (t == null || t.w != tw) {
			if (t != null) t.close();
			t = new ImageTexture(tw, th);
			tiles.put(key, t);
		}
		return t;
	}

	private void oneToOneVideo(GuiGraphicsExtractor g, int x, int top, int w, OnlineManager.Call call) {
		int vw = w - 8;
		int vh = vw * 9 / 16;
		ImageTexture remote = tile(call.peerUuid, vw, vh);
		VideoEngine ve = call.videoEngine;
		if (ve != null) {
			BufferedImage r = ve.takeRemote(call.peerUuid);
			if (r != null) remote.set(r);
		}
		g.fill(x + 4, top, x + 4 + vw, top + vh, 0xFF000000);
		if (remote.hasImage()) remote.draw(g, x + 4, top);
		else Ui.centered(g, "Waiting for video...", x + w / 2, top + vh / 2 - 4, Ui.DIM);

		ImageTexture local = tile("local", 44, 25);
		refreshLocal(local);
		if (local.hasImage()) {
			local.draw(g, x + 4 + vw - 46, top + vh - 27);
			Ui.outline(g, x + 4 + vw - 46, top + vh - 27, 44, 25, 0xAAFFFFFF);
		}
	}

	private void refreshLocal(ImageTexture local) {
		BufferedImage f = CaptureService.latestFrame;
		if (f != null && f != lastLocal && System.currentTimeMillis() - lastLocalAt > 250) {
			lastLocal = f;
			lastLocalAt = System.currentTimeMillis();
			local.set(f);
		}
	}

	// ------------------------------------------------------------ group

	private void groupRows(GuiGraphicsExtractor g, int x, int top, int w, OnlineManager.Call call) {
		OnlineManager online = OnlineManager.get();
		VoiceEngine v = call.voice;
		int ry = top;
		row(g, x, ry, w, "You" + (call.muted ? " (muted)" : ""), v == null ? 0 : v.micLevel());
		ry += 17;
		for (String u : call.members) {
			if (u.equals(online.selfUuid())) continue;
			row(g, x, ry, w, online.nameOf(u), v == null ? 0 : v.levelOf(u));
			ry += 17;
		}
	}

	private void row(GuiGraphicsExtractor g, int x, int y, int w, String name, float level) {
		Ui.round(g, x + 4, y, w - 8, 15, 4, Ui.PANEL);
		Ui.circle(g, x + 12, y + 7, 5, level > 0.08f ? Ui.GREEN : Ui.PANEL_HI);
		Ui.text(g, Ui.ellipsize(name, w - 70), x + 21, y + 4, Ui.WHITE);
		int bx = x + w - 46;
		g.fill(bx, y + 6, bx + 38, y + 9, Ui.PANEL_HI);
		g.fill(bx, y + 6, bx + (int) (38 * Math.max(0f, Math.min(1f, level))), y + 9, Ui.GREEN);
	}

	private void groupTiles(GuiGraphicsExtractor g, int x, int top, int w, OnlineManager.Call call) {
		OnlineManager online = OnlineManager.get();
		int tw = (w - 12) / 2;
		int th = tw * 9 / 16;
		VideoEngine ve = call.videoEngine;
		VoiceEngine v = call.voice;
		List<String> keys = new java.util.ArrayList<>();
		keys.add("local");
		for (String u : call.members) if (!u.equals(online.selfUuid())) keys.add(u);
		for (int i = 0; i < keys.size(); i++) {
			String k = keys.get(i);
			int tx = x + 4 + (i % 2) * (tw + 4);
			int ty = top + (i / 2) * (th + 4);
			ImageTexture t = tile(k, tw, th);
			g.fill(tx, ty, tx + tw, ty + th, 0xFF000000);
			if (k.equals("local")) {
				refreshLocal(t);
			} else if (ve != null) {
				BufferedImage r = ve.takeRemote(k);
				if (r != null) t.set(r);
			}
			if (t.hasImage()) t.draw(g, tx, ty);
			String name = k.equals("local") ? "You" : online.nameOf(k);
			float level = k.equals("local") ? (v == null ? 0 : v.micLevel()) : (v == null ? 0 : v.levelOf(k));
			Ui.textShadow(g, Ui.ellipsize(name, tw - 6), tx + 3, ty + th - 10, Ui.WHITE);
			if (level > 0.08f) Ui.outline(g, tx, ty, tw, th, Ui.GREEN);
		}
	}

	boolean click(int x, int y, int w, int h, int mx, int my, OnlineManager.Call call) {
		return hits.click(mx, my);
	}
}
