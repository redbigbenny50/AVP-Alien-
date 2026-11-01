package com.alien.mixin.client;

import net.minecraft.client.renderer.item.ClampedItemPropertyFunction;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Nov 1 - vanilla registers its item model properties (like the shield's {@code blocking}) through a private method,
 * and gives that property only to its own shield. This opens the same method for the xenomorph head shields, so their
 * item models can switch to a blocking position exactly like vanilla's shield does. Works the same on both loaders.
 */
@Mixin(ItemProperties.class)
public interface ItemPropertiesInvoker {

    @Invoker("register")
    static void avp_alien$register(Item item, ResourceLocation id, ClampedItemPropertyFunction property) {
        throw new AssertionError();
    }
}
