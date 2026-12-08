package com.alien.mixin;

import com.blib.api.common.registry.v1.BLibHolder;
import net.minecraft.core.Holder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Unwraps BLibHolder wrappers at the one point every brewing registration passes through. {@code asHolderIdMap()} maps
 * holders by identity, so a wrapper resolves to id -1 and serialising it crashes ("Unregistered holder"), e.g. when
 * writing a brewed potion on save. {@code Mix} is the last common step on both loaders (the {@code addMix} mixin only
 * covers NeoForge). By the time a Mix is built every holder is bound; one that still won't bind is passed through
 * as-is.
 */
// A string target: Mix is package-private, so the class literal won't compile from here.
@Mixin(targets = "net.minecraft.world.item.alchemy.PotionBrewing$Mix")
public abstract class MixinPotionBrewingMix_UnwrapHolder {

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private static Holder<?> avp_alien$unwrapFrom(Holder<?> from) {
        return avp_alien$unwrap(from);
    }

    @ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private static Holder<?> avp_alien$unwrapTo(Holder<?> to) {
        return avp_alien$unwrap(to);
    }

    private static Holder<?> avp_alien$unwrap(Holder<?> holder) {
        if (!(holder instanceof BLibHolder<?> blibHolder)) {
            return holder;
        }

        var backing = blibHolder.getBackingHolder();

        return backing == null ? holder : backing;
    }
}
