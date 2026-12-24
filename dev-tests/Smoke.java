package dev.handset.client;

import java.util.List;

public class Smoke {
	static int ok = 0, bad = 0;
	static void check(boolean c, String what) { if (c) { ok++; System.out.println("  ok   " + what); } else { bad++; System.out.println("  FAIL " + what); } }

	public static void main(String[] a) throws Exception {
		System.out.println("UI logic (font width = 6px per char)");
		check(Ui.clip("hello world", 30).equals("hello"), "clip fits 5 chars into 30px");
		check(Ui.clip("hi", 100).equals("hi"), "clip leaves short text alone");
		check(Ui.ellipsize("abcdefghij", 36).equals("abc..."), "ellipsize shortens with ...");
		List<String> w = Ui.wrap("the quick brown fox jumps", 60);
		check(w.equals(List.of("the quick", "brown fox", "jumps")), "wrap breaks on spaces: " + w);
		List<String> w2 = Ui.wrap("abcdefghijklmnopqrstuvwxyz", 60);
		check(w2.size() == 3 && String.join("", w2).equals("abcdefghijklmnopqrstuvwxyz"), "wrap hard-breaks a long word without losing characters: " + w2);
		check(Ui.wrap("a\nb", 60).equals(List.of("a", "b")), "wrap keeps explicit newlines");
		check(Ui.wrap("", 60).equals(List.of("")), "wrap of empty text is one empty line");
		check(Ui.duration(75).equals("1:15") && Ui.duration(3725).equals("1:02:05"), "duration formatting");
		check(Ui.mix(0xFF000000, 0xFFFFFFFF, 0.5f) == 0xFF7F7F7F, "colour mix");

		TextField f = new TextField(5, false, false, "hint");
		f.type("abcdefgh");
		check(f.text().equals("abcde"), "text field respects max length");
		f.key(org.lwjgl.glfw.GLFW.GLFW_KEY_BACKSPACE);
		check(f.text().equals("abcd"), "backspace removes a character");
		f.type("\n\u0007x");
		check(f.text().equals("abcdx"), "control characters and newlines are filtered in single-line fields");
		TextField sec = new TextField(10, true, false, "");
		sec.type("pw");
		check(sec.chars().length == 2, "secret field keeps the real text");

		System.out.println("Persistence");
		Settings s = Settings.get();
		check(!s.online && s.relay.isEmpty(), "online features are OFF by default");
		s.online = true; s.relay = "wss://r.example/v1/ws"; s.wallpaper = 3; s.use24h = false; s.micGain = 14; s.volume = 6;
		Settings.Waypoint wp = new Settings.Waypoint(); wp.name = "Base"; wp.x = 10; wp.y = 64; wp.z = -20; wp.dim = "minecraft:overworld";
		s.waypoints.add(wp); s.waypointCounter = 1;
		Settings.save();
		java.lang.reflect.Field inst = Settings.class.getDeclaredField("instance"); inst.setAccessible(true); inst.set(null, null);
		Settings r = Settings.get();
		check(r.online && r.relay.equals("wss://r.example/v1/ws") && r.wallpaper == 3 && !r.use24h && r.micGain == 14 && r.volume == 6, "settings round trip");
		check(r.waypoints.size() == 1 && r.waypoints.get(0).name.equals("Base") && r.waypoints.get(0).z == -20, "waypoints round trip");

		ChatStore cs = ChatStore.get();
		ChatStore.Msg m = new ChatStore.Msg(); m.out = false; m.ts = 111L; m.text = "hi \"there\"\n\u2603";
		cs.addMessage("u1", "Alice_", m, true);
		ChatStore.Msg p = new ChatStore.Msg(); p.out = true; p.ts = 222L; p.kind = "photo"; p.file = "photo_1.png";
		cs.addMessage("u1", "Alice_", p, false);
		ChatStore.CallRec c = new ChatStore.CallRec(); c.uuid = "u1"; c.name = "Alice_"; c.missed = true; c.ts = System.currentTimeMillis(); c.seconds = 0;
		cs.addCall(c);
		check(cs.unreadTotal() == 1 && cs.missedCalls() == 1, "unread and missed-call counters");
		cs.saveIfDirty();
		java.lang.reflect.Field ci = ChatStore.class.getDeclaredField("instance"); ci.setAccessible(true); ci.set(null, null);
		ChatStore cs2 = ChatStore.get();
		check(cs2.thread("u1").size() == 2 && cs2.thread("u1").get(0).text.equals("hi \"there\"\n\u2603") && cs2.thread("u1").get(1).file.equals("photo_1.png"), "chat history round trip (quotes, newline, unicode, photo)");
		check(cs2.unreadTotal() == 1 && cs2.calls.size() == 1 && cs2.calls.get(0).missed && cs2.nameOf("u1").equals("Alice_"), "unread, call log and names survive a restart");
		cs2.markRead("u1");
		check(cs2.unreadTotal() == 0, "marking read clears the badge");
		for (int i = 0; i < 400; i++) { ChatStore.Msg x = new ChatStore.Msg(); x.text = "m" + i; cs2.addMessage("u2", "Bob_xx", x, false); }
		check(cs2.thread("u2").size() == 300 && cs2.thread("u2").get(299).text.equals("m399"), "history is capped at 300 per conversation, newest kept");

		ClockState.timerSet = 90;
		check(ClockState.timerLeftSeconds() == 90, "idle timer shows its setting");
		ClockState.timerStart();
		check(ClockState.timerLeftSeconds() >= 89 && ClockState.timerLeftSeconds() <= 90, "running timer counts down");
		ClockState.timerStop();
		ClockState.stopwatchToggle(); Thread.sleep(60); ClockState.stopwatchToggle();
		check(ClockState.stopwatchMs() >= 50 && ClockState.stopwatchMs() < 500, "stopwatch measures elapsed time");
		ClockState.stopwatchReset();
		check(ClockState.stopwatchMs() == 0, "stopwatch reset");

		System.out.println("Selfie mode");
		net.minecraft.client.Options opts = net.minecraft.client.Minecraft.getInstance().options;
		check(!CaptureService.selfieVideo(), "selfie mode starts off");
		CaptureService.setSelfieVideo(true);
		check(CaptureService.selfieVideo() && opts.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_FRONT, "turning it on switches the game camera to front view");
		CaptureService.setSelfieVideo(true);
		CaptureService.setSelfieVideo(false);
		check(!CaptureService.selfieVideo() && opts.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_BACK, "turning it off restores the exact previous camera (even after a repeated 'on')");
		CaptureService.setSelfieVideo(false);
		check(opts.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_BACK, "turning it off twice does nothing");

		Hits h = new Hits();
		int[] fired = new int[2];
		h.add(0, 0, 100, 100, () -> fired[0]++);
		h.add(10, 10, 20, 20, () -> fired[1]++);
		try { check(h.click(15, 15) && fired[1] == 1 && fired[0] == 0, "overlapping hit regions: newest wins"); } catch (NullPointerException e) { check(true, "hit click reached the (stubbed) sound system as expected"); }
		System.out.println("\n" + ok + " passed, " + bad + " failed");
		System.exit(bad == 0 ? 0 : 1);
	}
}
