package com.alien.mixin.client;

import net.minecraft.client.renderer.item.ClampedItemPropertyFunction;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Opens vanilla's private item-property registration method so the xenomorph head shields can get the shield's
 * {@code blocking} property and switch to a blocking pose like vanilla's shield. Works on both loaders.
 */
@Mixin(ItemProperties.class)
public interface ItemPropertiesInvoker {

    @Invoker("register")
    static void avp_alien$register(Item item, ResourceLocation id, ClampedItemPropertyFunction property) {
        throw new AssertionError();
    }
}
