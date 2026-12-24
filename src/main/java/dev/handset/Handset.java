package dev.handset;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;

public class Handset implements ModInitializer {
	public static final String MOD_ID = "handset";

	public static final Item PHONE = registerPhone();

	/** Replaced by the client entrypoint. Stays a no-op on a dedicated server. */
	public static Runnable openPhone = () -> { };

	private static Item registerPhone() {
		Identifier id = Identifier.fromNamespaceAndPath(MOD_ID, "phone");
		ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, id);
		return Registry.register(BuiltInRegistries.ITEM, key, new PhoneItem(new Item.Properties().setId(key).stacksTo(1)));
	}

	@Override
	public void onInitialize() {
		CreativeModeTabEvents.modifyOutputEvent(CreativeModeTabs.TOOLS_AND_UTILITIES).register(output -> output.accept(PHONE));
	}
}
