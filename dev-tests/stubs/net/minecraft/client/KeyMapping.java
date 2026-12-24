package net.minecraft.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;
public class KeyMapping { public static class Category { public static Category MISC=null; public static Category register(Identifier i){return null;} } public KeyMapping(String n,InputConstants.Type t,int k,Category c){} public boolean consumeClick(){return false;} public boolean matches(KeyEvent e){return false;} }
