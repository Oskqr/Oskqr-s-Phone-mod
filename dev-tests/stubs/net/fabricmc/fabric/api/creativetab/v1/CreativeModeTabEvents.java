package net.fabricmc.fabric.api.creativetab.v1;

import net.fabricmc.fabric.api.event.Event;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.*;
public class CreativeModeTabEvents { public interface Output { void accept(Item i); } public interface Modify { void modify(Output o); } public static Event<Modify> modifyOutputEvent(ResourceKey<CreativeModeTab> k){return new Event<>();} }
