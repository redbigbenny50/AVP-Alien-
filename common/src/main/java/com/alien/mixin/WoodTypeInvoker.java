package com.alien.mixin;

import net.minecraft.world.level.block.state.properties.WoodType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Opens {@code WoodType.register}, which is private in 1.21.1. Needed for resin and chitin signs: sign renderers build
 * models from {@code WoodType.values()}, so an unregistered WoodType has no model.
 */
@Mixin(WoodType.class)
public interface WoodTypeInvoker {

    @Invoker("register")
    static WoodType avp_alien$register(WoodType woodType) {
        throw new AssertionError();
    }
}
