package net.minecraft.world.item;

import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.resources.ResourceKey;
public class Item { public static class Properties { public Properties setId(ResourceKey<Item> k){return this;} public Properties stacksTo(int n){return this;} } public Item(Properties p){} public InteractionResult use(Level l,Player p,InteractionHand h){return null;} }
