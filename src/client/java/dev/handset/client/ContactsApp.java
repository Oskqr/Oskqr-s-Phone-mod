package dev.handset.client;

import dev.handset.online.RelayClient;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/** Friends, requests, and the security screen where you compare safety numbers. */
final class ContactsApp extends App {
	private static final int ROW = 20;

	private final Hits hits = new Hits();
	private final TextField addField = new TextField(16, false, false, "Add friend by exact name");
	private boolean fieldFocus;
	private String message = "";
	private String profile;
	private String confirm = "";
	private int scroll;

	ContactsApp(PhoneScreen host) {
		super(host, "contacts", "Contacts", "contacts");
	}

	@Override
	void onOpen(String arg) {
		profile = arg;
		confirm = "";
		scroll = 0;
		fieldFocus = false;
	}

	@Override
	boolean capturesTyping() {
		return profile == null && fieldFocus;
	}

	@Override
	boolean back() {
		if (profile != null) {
			profile = null;
			confirm = "";
			return true;
		}
		if (fieldFocus) {
			fieldFocus = false;
			return true;
		}
		return false;
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		OnlineManager online = OnlineManager.get();
		if (online.status() != OnlineManager.Status.ONLINE) {
			Ui.text(g, "Contacts", x + 4, y + 4, Ui.WHITE);
			Ui.centered(g, "Not connected", x + w / 2, y + 40, Ui.GRAY);
			Ui.centered(g, Ui.ellipsize(online.statusText(), w - 8), x + w / 2, y + 52, Ui.DIM);
			hits.button(g, x + 12, y + 70, w - 24, 16, "Open Settings", Ui.BLUE, mx, my, () -> host.openApp("settings", null));
			return;
		}
		if (profile != null) renderProfile(g, x, y, w, h, mx, my, online);
		else renderList(g, x, y, w, h, mx, my, online);
	}

	private void renderList(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, OnlineManager online) {
		Ui.text(g, "Contacts", x + 4, y + 4, Ui.WHITE);
		addField.draw(g, x + 2, y + 16, w - 34, 16, fieldFocus);
		hits.add(x + 2, y + 16, w - 34, 16, () -> fieldFocus = true);
		hits.button(g, x + w - 30, y + 16, 28, 16, "Add", Ui.BLUE, mx, my, this::submitAdd);
		if (!message.isEmpty()) Ui.text(g, Ui.ellipsize(message, w - 8), x + 4, y + 35, Ui.GRAY);

		RelayClient.FriendState st = online.friends();
		int top = y + 46;
		int vh = h - 46;
		int total = rowsHeight(st);
		scroll = Math.max(0, Math.min(scroll, Math.max(0, total - vh)));
		int cy = top - scroll;

		if (!st.incoming().isEmpty()) {
			cy = section(g, "Requests", x, cy, w, top, vh);
			for (RelayClient.Friend f : st.incoming()) {
				if (cy + ROW >= top && cy <= top + vh) {
					g.fill(x + 2, cy, x + w - 2, cy + ROW - 2, Ui.PANEL);
					Ui.text(g, Ui.ellipsize(f.name(), w - 70), x + 6, cy + 6, Ui.WHITE);
					Ui.button(g, x + w - 62, cy + 3, 30, ROW - 8, "Yes", Ui.in(mx, my, x + w - 62, cy + 3, 30, ROW - 8), Ui.GREEN);
					hits.add(x + w - 62, cy + 3, 30, ROW - 8, top, top + vh, () -> online.respond(f.uuid(), true));
					Ui.button(g, x + w - 30, cy + 3, 26, ROW - 8, "No", Ui.in(mx, my, x + w - 30, cy + 3, 26, ROW - 8), Ui.RED);
					hits.add(x + w - 30, cy + 3, 26, ROW - 8, top, top + vh, () -> online.respond(f.uuid(), false));
				}
				cy += ROW;
			}
		}
		cy = section(g, "Friends", x, cy, w, top, vh);
		List<RelayClient.Friend> friends = online.sortedFriends();
		if (friends.isEmpty() && cy + ROW >= top) Ui.text(g, "None yet", x + 6, cy + 4, Ui.DIM);
		for (RelayClient.Friend f : friends) {
			if (cy + ROW >= top && cy <= top + vh) {
				boolean hover = Ui.in(mx, my, x + 2, cy, w - 4, ROW - 2) && my >= top;
				g.fill(x + 2, cy, x + w - 2, cy + ROW - 2, hover ? Ui.PANEL_HI : Ui.PANEL);
				Ui.dot(g, x + 8, cy + 9, f.online() ? Ui.GREEN : Ui.DIM);
				Ui.text(g, Ui.ellipsize(f.name(), w - 40), x + 14, cy + 5, Ui.WHITE);
				if (online.keyBlocked(f.uuid())) Ui.right(g, "!", x + w - 6, cy + 5, Ui.RED);
				else if (online.verified(f.uuid())) Ui.right(g, "ok", x + w - 6, cy + 5, Ui.GREEN);
				hits.add(x + 2, cy, w - 4, ROW - 2, top, top + vh, () -> {
					profile = f.uuid();
					confirm = "";
					fieldFocus = false;
				});
			}
			cy += ROW;
		}
		if (!st.outgoing().isEmpty()) {
			cy = section(g, "Sent", x, cy, w, top, vh);
			for (RelayClient.Friend f : st.outgoing()) {
				if (cy + ROW >= top && cy <= top + vh) {
					g.fill(x + 2, cy, x + w - 2, cy + ROW - 2, Ui.PANEL);
					Ui.text(g, Ui.ellipsize(f.name(), w - 50), x + 6, cy + 5, Ui.GRAY);
					Ui.right(g, "pending", x + w - 6, cy + 5, Ui.DIM);
				}
				cy += ROW;
			}
		}
	}

	private int rowsHeight(RelayClient.FriendState st) {
		int n = 1 + Math.max(1, st.friends().size());
		if (!st.incoming().isEmpty()) n += 1 + st.incoming().size();
		if (!st.outgoing().isEmpty()) n += 1 + st.outgoing().size();
		return n * ROW;
	}

	private int section(GuiGraphicsExtractor g, String title, int x, int cy, int w, int top, int vh) {
		if (cy + ROW >= top && cy <= top + vh) Ui.text(g, title, x + 4, cy + 6, Ui.GRAY);
		return cy + ROW;
	}

	private void submitAdd() {
		String name = addField.text().strip();
		if (name.isEmpty()) return;
		message = "Looking up " + name + "...";
		OnlineManager.get().addFriend(name).thenAccept(result -> net.minecraft.client.Minecraft.getInstance().execute(() -> message = result));
		addField.clear();
	}

	private void renderProfile(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my, OnlineManager online) {
		String uuid = profile;
		hits.button(g, x + 2, y + 2, 16, 12, "<", Ui.BLUE, mx, my, () -> {
			profile = null;
			confirm = "";
		});
		String name = online.nameOf(uuid);
		boolean isOnline = online.friendOnline(uuid);
		Ui.centered(g, Ui.ellipsize(name, w - 40), x + w / 2, y + 4, Ui.WHITE);
		Ui.centered(g, isOnline ? "online" : "offline", x + w / 2, y + 15, isOnline ? Ui.GREEN : Ui.DIM);

		int bw = (w - 10) / 3;
		hits.button(g, x + 2, y + 28, bw, 14, "Message", Ui.BLUE, mx, my, () -> host.openApp("messages", uuid));
		hits.button(g, x + 4 + bw, y + 28, bw, 14, "Call", isOnline ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> {
			if (isOnline) {
				online.startCall(uuid, false);
				host.focusCall();
			} else online.toast(name + " is offline");
		});
		hits.button(g, x + 6 + 2 * bw, y + 28, bw, 14, "Video", isOnline ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> {
			if (isOnline) {
				online.startCall(uuid, true);
				host.focusCall();
			} else online.toast(name + " is offline");
		});

		int cy = y + 50;
		boolean blocked = online.keyBlocked(uuid);
		if (blocked) {
			Ui.round(g, x + 2, cy, w - 4, 40, 4, 0xFF3A1C1C);
			Ui.text(g, "Security keys changed!", x + 6, cy + 3, Ui.RED);
			Ui.text(g, "Compare the number below with", x + 6, cy + 13, Ui.GRAY);
			Ui.text(g, "your friend before continuing.", x + 6, cy + 22, Ui.GRAY);
			cy += 44;
		}
		String number = online.safetyNumber(uuid);
		Ui.text(g, "Safety number", x + 4, cy, Ui.GRAY);
		cy += 11;
		if (number != null) {
			Ui.round(g, x + 2, cy, w - 4, 38, 4, Ui.PANEL);
			String[] lines = number.split("\n");
			for (int i = 0; i < lines.length; i++) Ui.centered(g, lines[i], x + w / 2, cy + 4 + i * 11, Ui.WHITE);
			cy += 42;
		} else {
			Ui.text(g, "Not available", x + 4, cy, Ui.DIM);
			cy += 14;
		}
		if (blocked) {
			hits.button(g, x + 2, cy, w - 4, 15, "I compared them - accept new keys", Ui.RED, mx, my, () -> online.acceptKeyChange(uuid));
			cy += 19;
		} else {
			boolean v = online.verified(uuid);
			hits.button(g, x + 2, cy, w - 4, 15, v ? "Verified (tap to undo)" : "Mark as verified", v ? Ui.GREEN : Ui.PANEL_HI, mx, my, () -> online.setVerified(uuid, !v));
			cy += 19;
			Ui.text(g, "Compare in person or by voice.", x + 4, cy, Ui.DIM);
			cy += 13;
		}
		int half = (w - 6) / 2;
		boolean confirmRemove = confirm.equals("remove");
		boolean confirmBlock = confirm.equals("block");
		hits.button(g, x + 2, y + h - 18, half, 15, confirmRemove ? "Sure?" : "Remove", Ui.PANEL_HI, mx, my, () -> {
			if (confirmRemove) {
				online.removeFriend(uuid);
				profile = null;
				confirm = "";
			} else confirm = "remove";
		});
		hits.button(g, x + 4 + half, y + h - 18, half, 15, confirmBlock ? "Sure?" : "Block", Ui.RED, mx, my, () -> {
			if (confirmBlock) {
				online.block(uuid);
				profile = null;
				confirm = "";
			} else confirm = "block";
		});
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		boolean hit = false;
		if (profile == null && fieldFocus) {
			// A click anywhere unfocuses the field unless it lands on the field itself (re-registered during render).
			fieldFocus = false;
			hit = hits.click(mx, my);
			return hit;
		}
		return hits.click(mx, my);
	}

	@Override
	boolean key(int key) {
		if (profile != null || !fieldFocus) return false;
		if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
			submitAdd();
			return true;
		}
		return addField.key(key);
	}

	@Override
	boolean typed(String s) {
		if (profile != null || !fieldFocus) return false;
		addField.type(s);
		return true;
	}

	@Override
	boolean scroll(double dy) {
		scroll = Math.max(0, scroll - (int) Math.signum(dy) * 14);
		return true;
	}
}
