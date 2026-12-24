package dev.handset.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.handset.Handset;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

public class HandsetClient implements ClientModInitializer {
	static KeyMapping openKey;
	static KeyMapping hangupKey;
	private static boolean autoStarted;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("handset", "main"));
		openKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.handset.open", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_P, category));
		hangupKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.handset.hangup", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, category));

		Handset.openPhone = HandsetClient::openPhone;

		ClientTickEvents.END_CLIENT_TICK.register(HandsetClient::tick);
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> OnlineManager.get().shutdown());
	}

	private static void tick(Minecraft mc) {
		while (openKey.consumeClick()) {
			if (mc.player != null && mc.gui.screen() == null && hasPhone(mc.player)) openPhone();
		}
		while (hangupKey.consumeClick()) {
			if (mc.player != null) OnlineManager.get().hangUp();
		}
		if (mc.player == null) return;

		// Connect once, after joining a world, and only if the player turned online features on.
		if (!autoStarted) {
			autoStarted = true;
			if (Settings.get().online) OnlineManager.get().connect(null);
		}
		OnlineManager online = OnlineManager.get();
		online.tick();
		ClockState.tick();
		OnlineManager.Call call = online.call();
		CaptureService.tick(call != null && call.video && call.phase == OnlineManager.CallPhase.ACTIVE);
	}

	private static void openPhone() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.gui.setScreen(new PhoneScreen());
	}

	private static boolean hasPhone(Player player) {
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack stack = player.getInventory().getItem(i);
			if (stack.is(Handset.PHONE)) return true;
		}
		return false;
	}
}
