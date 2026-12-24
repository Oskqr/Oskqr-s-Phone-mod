package net.fabricmc.fabric.api.client.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
public class ClientLifecycleEvents { public interface Stopping { void onClientStopping(Minecraft c); } public static final Event<Stopping> CLIENT_STOPPING = new Event<>(); }
