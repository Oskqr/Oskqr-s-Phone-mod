package net.minecraft.client.gui.screens;

import net.minecraft.client.gui.*;
import net.minecraft.client.input.*;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
public class Screen { protected Font font; protected int width,height; protected Minecraft minecraft; protected Screen(Component c){} protected void init(){} public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float d){} public boolean mouseClicked(MouseButtonEvent e,boolean d){return false;} public boolean keyPressed(KeyEvent e){return false;} public boolean charTyped(CharacterEvent e){return false;} public boolean mouseScrolled(double a,double b,double c,double d){return false;} public void removed(){} public void onClose(){} public boolean isPauseScreen(){return true;} }
