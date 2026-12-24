package net.minecraft.client;

import net.minecraft.client.gui.*;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.server.Services;
public class Minecraft { private static final Minecraft I = new Minecraft(); public static Minecraft getInstance(){return I;} public Font font = new Font(); public LocalPlayer player; public ClientLevel level; public Options options = new Options(); public KeyboardHandler keyboardHandler = new KeyboardHandler(); public GameRenderer gameRenderer; public Gui gui; public TextureManager getTextureManager(){return null;} public SoundManager getSoundManager(){return null;} public User getUser(){return null;} public Services services(){return null;} public void execute(Runnable r){} public boolean hasControlDown(){return false;} }
