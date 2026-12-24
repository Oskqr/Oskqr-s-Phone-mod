package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** The phone: body, status bar, home screen with dock, whichever app is open, and the call view. */
final class PhoneScreen extends Screen {
	static final int STATUS = 12;
	static final int NAV = 10;
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH);

	private final App phoneApp, messagesApp, videoApp, cameraApp, contactsApp, photosApp, clockApp, compassApp, settingsApp;
	private final List<App> dock;
	private final List<App> grid;
	private final List<App> all;
	private App current;
	private boolean callFocus;
	private final CallView callView = new CallView();

	private int px, py, pw, ph; // body
	private int sx, sy, sw, sh; // screen

	PhoneScreen() {
		this(null, null);
	}

	PhoneScreen(String openApp, String arg) {
		super(Component.literal("Phone"));
		phoneApp = new PhoneApp(this);
		messagesApp = new MessagesApp(this);
		videoApp = new VideoApp(this);
		cameraApp = new CameraApp(this);
		contactsApp = new ContactsApp(this);
		photosApp = new PhotosApp(this);
		clockApp = new ClockApp(this);
		compassApp = new CompassApp(this);
		settingsApp = new SettingsApp(this);
		dock = List.of(phoneApp, messagesApp, videoApp, cameraApp);
		grid = List.of(contactsApp, photosApp, clockApp, compassApp, settingsApp);
		all = List.of(phoneApp, messagesApp, videoApp, cameraApp, contactsApp, photosApp, clockApp, compassApp, settingsApp);
		if (openApp != null) openApp(openApp, arg);
		if (OnlineManager.get().call() != null && OnlineManager.get().call().phase == OnlineManager.CallPhase.RINGING_IN) callFocus = true;
	}

	void openApp(String id, String arg) {
		for (App a : all) {
			if (a.id.equals(id)) {
				if (current != null && current != a) current.onClose();
				current = a;
				callFocus = false;
				a.onOpen(arg);
				return;
			}
		}
	}

	/** Brings the call view to the front (after starting a call from an app). */
	void focusCall() {
		callFocus = OnlineManager.get().call() != null;
	}

	void goHome() {
		if (current != null) {
			current.onClose();
			current = null;
		}
		callFocus = false;
	}

	@Override
	protected void init() {
		ph = Math.max(190, Math.min(250, height - 6));
		pw = ph * 52 / 100;
		px = (width - pw) / 2;
		py = (height - ph) / 2;
		sx = px + 4;
		sy = py + 4;
		sw = pw - 8;
		sh = ph - 8;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		if (current != null) current.onClose();
		callView.close();
		OnlineManager.get().viewingThread = null;
	}

	private int contentY() {
		return sy + STATUS;
	}

	private int contentH() {
		return sh - STATUS - NAV;
	}

	// ------------------------------------------------------------ home layout

	private int cellW() {
		return sw / 3;
	}

	private int gridIconX(int i) {
		return sx + (i % 3) * cellW() + cellW() / 2 - 14;
	}

	private int gridIconY(int i) {
		return sy + 66 + (i / 3) * 48;
	}

	private int dockY() {
		return sy + sh - 50;
	}

	private int dockIconX(int i) {
		int slot = (sw - 8) / 4;
		return sx + 4 + i * slot + slot / 2 - 14;
	}

	// ------------------------------------------------------------ render

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
		super.extractRenderState(g, mouseX, mouseY, delta);
		OnlineManager online = OnlineManager.get();
		OnlineManager.Call call = online.call();
		if (call == null) callFocus = false;

		// Body and bezel.
		Ui.round(g, px, py, pw, ph, 12, 0xFF3A3A44);
		Ui.round(g, px + 1, py + 1, pw - 2, ph - 2, 11, 0xFF050507);

		boolean showHome = current == null && !callFocus;
		if (showHome) {
			int[] wp = Ui.WALLPAPERS[Settings.get().wallpaper];
			Ui.gradient(g, sx, sy, sw, sh, wp[0], wp[1]);
		} else {
			g.fill(sx, sy, sx + sw, sy + sh, Ui.BG);
		}

		if (callFocus && call != null) {
			callView.render(g, sx, contentY(), sw, contentH(), mouseX, mouseY, call);
		} else if (current == null) {
			renderHome(g, mouseX, mouseY);
		} else {
			if (current.id.equals("messages")) online.viewingThread = ((MessagesApp) current).openThread();
			else online.viewingThread = null;
			g.enableScissor(sx, contentY(), sx + sw, contentY() + contentH());
			current.render(g, sx, contentY(), sw, contentH(), mouseX, mouseY);
			g.disableScissor();
		}

		renderStatusBar(g, mouseX, mouseY, call);
		g.fill(sx + sw / 2 - 14, sy + sh - 5, sx + sw / 2 + 14, sy + sh - 3, 0xCCFFFFFF);

		String toast = online.toast();
		if (!toast.isEmpty()) {
			int tw = Math.min(sw - 8, Ui.width(toast) + 12);
			Ui.round(g, sx + (sw - tw) / 2, sy + sh - 30, tw, 14, 6, 0xEE3A3A44);
			Ui.centered(g, Ui.ellipsize(toast, tw - 8), sx + sw / 2, sy + sh - 27, Ui.WHITE);
		}
	}

	private void renderStatusBar(GuiGraphicsExtractor g, int mx, int my, OnlineManager.Call call) {
		if (call != null && !callFocus) {
			g.fill(sx, sy, sx + sw, sy + STATUS, Ui.GREEN);
			String label = call.phase == OnlineManager.CallPhase.ACTIVE ? "Return to call  " + Ui.duration(call.seconds()) : "Return to call";
			Ui.centered(g, label, sx + sw / 2, sy + 2, Ui.WHITE);
			return;
		}
		Ui.round(g, sx + sw / 2 - 14, sy + 2, 28, 7, 3, 0xFF000000);
		Ui.textShadow(g, Ui.time(), sx + 4, sy + 2, Ui.WHITE);
		OnlineManager.Status st = OnlineManager.get().status();
		int color = st == OnlineManager.Status.ONLINE ? Ui.GREEN : st == OnlineManager.Status.CONNECTING ? Ui.ORANGE : 0x66FFFFFF;
		for (int b = 0; b < 4; b++) {
			int bh = 2 + b * 2;
			int bx = sx + sw - 20 + b * 4;
			g.fill(bx, sy + 10 - bh, bx + 3, sy + 10, st == OnlineManager.Status.ONLINE || b == 0 ? color : 0x44FFFFFF);
		}
	}

	private void renderHome(GuiGraphicsExtractor g, int mx, int my) {
		Ui.big(g, Ui.time(), sx + sw / 2, sy + 20, 2f, Ui.WHITE, true);
		Ui.centeredShadow(g, LocalDate.now().format(DATE), sx + sw / 2, sy + 42, 0xFFE6E6EA);

		for (int i = 0; i < grid.size(); i++) {
			App a = grid.get(i);
			int ix = gridIconX(i);
			int iy = gridIconY(i);
			Ui.drawIcon(g, a.icon, ix, iy);
			if (Ui.in(mx, my, ix - 4, iy - 2, 36, 44)) g.fill(ix, iy, ix + 28, iy + 28, 0x22FFFFFF);
			Ui.centeredShadow(g, Ui.clip(a.name, cellW() - 2), ix + 14, iy + 31, Ui.WHITE);
			Ui.badge(g, ix + 32, iy - 3, a.badge());
		}

		Ui.round(g, sx + 4, dockY() - 4, sw - 8, 36, 9, 0x55FFFFFF);
		for (int i = 0; i < dock.size(); i++) {
			App a = dock.get(i);
			int ix = dockIconX(i);
			Ui.drawIcon(g, a.icon, ix, dockY());
			if (Ui.in(mx, my, ix - 3, dockY() - 3, 34, 34)) g.fill(ix, dockY(), ix + 28, dockY() + 28, 0x22FFFFFF);
			Ui.badge(g, ix + 32, dockY() - 6, a.badge());
		}
	}

	// ------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != 0) return super.mouseClicked(event, doubleClick);
		int mx = (int) event.x();
		int my = (int) event.y();
		OnlineManager.Call call = OnlineManager.get().call();

		if (Ui.in(mx, my, sx, sy + sh - NAV, sw, NAV)) {
			Sfx.click();
			if (callFocus) callFocus = false;
			else goHome();
			return true;
		}
		if (call != null && !callFocus && Ui.in(mx, my, sx, sy, sw, STATUS)) {
			callFocus = true;
			return true;
		}
		if (callFocus && call != null) {
			if (callView.click(sx, contentY(), sw, contentH(), mx, my, call)) {
				Sfx.click();
				if (OnlineManager.get().call() == null) callFocus = false;
				return true;
			}
			if (callView.minimizeHit(sx, contentY(), mx, my)) {
				callFocus = false;
				return true;
			}
			return true;
		}
		if (current == null) {
			for (int i = 0; i < grid.size(); i++) {
				if (Ui.in(mx, my, gridIconX(i) - 4, gridIconY(i) - 2, 36, 44)) {
					Sfx.click();
					openApp(grid.get(i).id, null);
					return true;
				}
			}
			for (int i = 0; i < dock.size(); i++) {
				if (Ui.in(mx, my, dockIconX(i) - 3, dockY() - 3, 34, 34)) {
					Sfx.click();
					openApp(dock.get(i).id, null);
					return true;
				}
			}
		} else if (Ui.in(mx, my, sx, contentY(), sw, contentH()) && current.click(sx, contentY(), sw, contentH(), mx, my)) {
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (current != null && !callFocus && current.scroll(scrollY)) return true;
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.key();
		OnlineManager.Call call = OnlineManager.get().call();
		if (key == GLFW.GLFW_KEY_ESCAPE) {
			if (callFocus) {
				callFocus = false;
			} else if (current != null) {
				if (!current.back()) goHome();
			} else {
				onClose();
			}
			return true;
		}
		if (callFocus && call != null) return true;
		boolean typing = current != null && current.capturesTyping();
		if (!typing && HandsetClient.openKey.matches(event)) {
			onClose();
			return true;
		}
		if (current != null && current.key(key)) return true;
		return super.keyPressed(event);
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (current != null && !callFocus && event.isAllowedChatCharacter() && current.typed(event.codepointAsString())) return true;
		return super.charTyped(event);
	}
}
