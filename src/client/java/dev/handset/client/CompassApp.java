package dev.handset.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

import java.util.Locale;

/** A compass rose, your position, and up to five saved waypoints with distance and bearing. */
final class CompassApp extends App {
	private static final String[] POINTS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
	private static final int MAX_WAYPOINTS = 5;

	private final Hits hits = new Hits();
	private int target = -1;

	CompassApp(PhoneScreen host) {
		super(host, "compass", "Compass", "compass");
	}

	private static String pretty(String s) {
		String spaced = s.replace('_', ' ');
		return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
	}

	@Override
	void render(GuiGraphicsExtractor g, int x, int y, int w, int h, int mx, int my) {
		hits.clear();
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		ClientLevel level = mc.level;
		if (player == null || level == null) return;
		Settings settings = Settings.get();

		// Minecraft yaw 0 faces south (+Z) and 180 faces north, so compass bearing = yaw + 180.
		double bearing = ((player.getYRot() + 180.0) % 360.0 + 360.0) % 360.0;
		int cx = x + w / 2;
		int cy = y + 50;
		int r = Math.min(40, (w - 20) / 2);

		Ui.circle(g, cx, cy, r + 3, Ui.PANEL_HI);
		Ui.circle(g, cx, cy, r + 1, Ui.PANEL);
		for (int deg = 0; deg < 360; deg += 15) {
			double a = Math.toRadians(deg - bearing);
			int len = deg % 90 == 0 ? 0 : 3;
			int tx = cx + (int) Math.round(Math.sin(a) * (r - len));
			int ty = cy - (int) Math.round(Math.cos(a) * (r - len));
			g.fill(tx, ty, tx + 1, ty + 1, deg % 45 == 0 ? Ui.GRAY : Ui.DIM);
		}
		for (int i = 0; i < 8; i += 2) {
			double a = Math.toRadians(i * 45 - bearing);
			int lx = cx + (int) Math.round(Math.sin(a) * (r - 9));
			int ly = cy - (int) Math.round(Math.cos(a) * (r - 9));
			Ui.centered(g, POINTS[i], lx, ly - 4, i == 0 ? Ui.RED : Ui.WHITE);
		}
		g.fill(cx - 1, cy - r - 6, cx + 1, cy - r - 1, Ui.ORANGE); // heading marker

		Settings.Waypoint tw = target >= 0 && target < settings.waypoints.size() ? settings.waypoints.get(target) : null;
		String dimension = level.dimension().identifier().toString();
		if (tw != null && tw.dim.equals(dimension)) {
			double a = Math.toRadians(bearingTo(player, tw) - bearing);
			int tx = cx + (int) Math.round(Math.sin(a) * (r - 18));
			int ty = cy - (int) Math.round(Math.cos(a) * (r - 18));
			Ui.circle(g, tx, ty, 3, Ui.GREEN);
		}

		int ty = cy + r + 8;
		Ui.centered(g, String.format(Locale.ROOT, "%d  %s", Math.round(bearing) % 360, POINTS[(int) Math.round(bearing / 45.0) % 8]), cx, ty, Ui.WHITE);
		Ui.centered(g, String.format(Locale.ROOT, "X %d   Y %d   Z %d", player.getBlockX(), player.getBlockY(), player.getBlockZ()), cx, ty + 11, Ui.GRAY);
		String biome = level.getBiome(player.blockPosition()).unwrapKey().map(k -> pretty(k.identifier().getPath())).orElse("Unknown");
		Ui.centered(g, Ui.ellipsize(biome + " - " + pretty(level.dimension().identifier().getPath()), w - 8), cx, ty + 22, Ui.DIM);

		int wy = ty + 36;
		Ui.text(g, "Waypoints", x + 4, wy + 3, Ui.WHITE);
		boolean full = settings.waypoints.size() >= MAX_WAYPOINTS;
		hits.button(g, x + w - 36, wy, 34, 12, "Save", full ? Ui.PANEL_HI : Ui.BLUE, mx, my, () -> {
			if (settings.waypoints.size() >= MAX_WAYPOINTS) return;
			Settings.Waypoint wp = new Settings.Waypoint();
			wp.name = "Point " + (++settings.waypointCounter);
			wp.x = player.getBlockX();
			wp.y = player.getBlockY();
			wp.z = player.getBlockZ();
			wp.dim = dimension;
			settings.waypoints.add(wp);
			Settings.save();
		});
		int ry = wy + 16;
		for (int i = 0; i < settings.waypoints.size() && ry + 13 <= y + h; i++) {
			final int idx = i;
			Settings.Waypoint wp = settings.waypoints.get(i);
			boolean sel = i == target;
			g.fill(x + 2, ry, x + w - 16, ry + 12, sel ? Ui.PANEL_HI : Ui.PANEL);
			String info;
			if (wp.dim.equals(dimension)) {
				double dx = wp.x + 0.5 - player.getX();
				double dz = wp.z + 0.5 - player.getZ();
				info = Math.round(Math.sqrt(dx * dx + dz * dz)) + "m " + POINTS[(int) Math.round(bearingTo(player, wp) / 45.0) % 8];
			} else {
				info = "other dim";
			}
			Ui.right(g, info, x + w - 19, ry + 2, Ui.GRAY);
			Ui.text(g, Ui.ellipsize(wp.name, w - 19 - Ui.width(info) - 12), x + 5, ry + 2, sel ? Ui.GREEN : Ui.WHITE);
			hits.add(x + 2, ry, w - 18, 12, () -> target = target == idx ? -1 : idx);
			hits.button(g, x + w - 14, ry, 12, 12, "x", Ui.RED, mx, my, () -> {
				settings.waypoints.remove(idx);
				if (target == idx) target = -1;
				else if (target > idx) target--;
				Settings.save();
			});
			ry += 14;
		}
	}

	/** Compass bearing from the player to a waypoint (0 = north, 90 = east). North is -Z, east is +X. */
	private static double bearingTo(LocalPlayer p, Settings.Waypoint wp) {
		double dx = wp.x + 0.5 - p.getX();
		double dz = wp.z + 0.5 - p.getZ();
		return (Math.toDegrees(Math.atan2(dx, -dz)) + 360.0) % 360.0;
	}

	@Override
	boolean click(int x, int y, int w, int h, int mx, int my) {
		return hits.click(mx, my);
	}
}
