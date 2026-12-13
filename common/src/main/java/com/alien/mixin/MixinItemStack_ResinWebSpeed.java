package com.alien.mixin;

import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swords and shears cut resin veins and webs as fast as they cut cobwebs (vanilla gives both a speed of 15 on a
 * cobweb). Vanilla's tool rules only name cobwebs, so without this a sword or shears cut resin at hand speed.
 */
@Mixin(ItemStack.class)
public abstract class MixinItemStack_ResinWebSpeed {

    /** Vanilla's sword and shears speed on a cobweb. */
    private static final float COBWEB_SPEED = 15.0F;

    @Inject(method = "getDestroySpeed(Lnet/minecraft/world/level/block/state/BlockState;)F", at = @At("HEAD"), cancellable = true)
    private void avp_alien$cutResinWebsLikeCobwebs(BlockState state, CallbackInfoReturnable<Float> cir) {
        if (!state.is(AlienBlockTags.RESIN_VEINS) && !state.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }

        var self = (ItemStack) (Object) this;

        if (self.is(Items.SHEARS) || self.is(ItemTags.SWORDS)) {
            cir.setReturnValue(COBWEB_SPEED);
        }
    }
}
