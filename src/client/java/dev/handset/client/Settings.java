package dev.handset.client;

import dev.handset.online.Json;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/** Player-facing options, stored in config/handset/settings.json. Online features are off until the player turns them on. */
final class Settings {
	boolean online = false;
	String relay = "";
	int wallpaper = 0;
	boolean use24h = true;
	int micGain = 10;    // tenths: 10 = 1.0x
	int volume = 10;     // tenths
	final java.util.List<Waypoint> waypoints = new java.util.ArrayList<>();
	int waypointCounter = 0;

	static final class Waypoint {
		String name = "";
		int x;
		int y;
		int z;
		String dim = "";
	}

	private static Settings instance;

	static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("handset");
	}

	static Settings get() {
		if (instance == null) {
			instance = new Settings();
			try {
				Path f = dir().resolve("settings.json");
				if (Files.exists(f)) {
					Map<String, Object> m = Json.parseObject(Files.readString(f, StandardCharsets.UTF_8));
					instance.online = Boolean.TRUE.equals(m.get("online"));
					if (m.get("relay") instanceof String s) instance.relay = s;
					if (m.get("wallpaper") instanceof Long l) instance.wallpaper = Math.floorMod(l.intValue(), Ui.WALLPAPERS.length);
					if (m.get("use24h") instanceof Boolean b) instance.use24h = b;
					if (m.get("micGain") instanceof Long l) instance.micGain = Math.max(0, Math.min(30, l.intValue()));
					if (m.get("volume") instanceof Long l) instance.volume = Math.max(0, Math.min(20, l.intValue()));
					if (m.get("waypointCounter") instanceof Long l) instance.waypointCounter = l.intValue();
					if (m.get("waypoints") instanceof java.util.List<?> list) {
						for (Object o : list) {
							if (!(o instanceof Map<?, ?> w)) continue;
							Waypoint wp = new Waypoint();
							wp.name = String.valueOf(w.get("name"));
							wp.x = ((Long) w.get("x")).intValue();
							wp.y = ((Long) w.get("y")).intValue();
							wp.z = ((Long) w.get("z")).intValue();
							wp.dim = String.valueOf(w.get("dim"));
							instance.waypoints.add(wp);
						}
					}
				}
			} catch (IOException | RuntimeException ignored) {
				// Fall back to defaults (online off) if the file is damaged.
			}
		}
		return instance;
	}

	static void save() {
		Settings s = get();
		try {
			Files.createDirectories(dir());
			java.util.List<Object> wps = new java.util.ArrayList<>();
			for (Waypoint w : s.waypoints) wps.add(Json.map("name", w.name, "x", (long) w.x, "y", (long) w.y, "z", (long) w.z, "dim", w.dim));
			Files.writeString(dir().resolve("settings.json"), Json.stringify(Json.map(
					"online", s.online, "relay", s.relay, "wallpaper", (long) s.wallpaper, "use24h", s.use24h,
					"micGain", (long) s.micGain, "volume", (long) s.volume,
					"waypointCounter", (long) s.waypointCounter, "waypoints", wps)), StandardCharsets.UTF_8);
		} catch (IOException ignored) {
			// Not fatal.
		}
	}
}
