package com.alien.mixin;

import com.blib.api.common.registry.v1.BLibHolder;
import net.minecraft.core.Holder;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionBrewing;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Keeps BLibHolder wrappers out of vanilla's brewing table so brewed potions can be networked: a wrapper resolves to id
 * -1 in {@code update_recipes} and disconnects players on join (seen with Immersive Engineering). Done in
 * {@code addMix} because registration-time unwrapping runs before the potions are registered. Anything that isn't a
 * bound BLibHolder passes through untouched.
 */
@Mixin(PotionBrewing.Builder.class)
public abstract class MixinPotionBrewing_UnwrapHolder {

    @ModifyVariable(method = "addMix", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private Holder<Potion> avp_alien$unwrapInput(Holder<Potion> input) {
        return avp_alien$unwrap(input);
    }

    @ModifyVariable(method = "addMix", at = @At("HEAD"), argsOnly = true, ordinal = 1)
    private Holder<Potion> avp_alien$unwrapResult(Holder<Potion> result) {
        return avp_alien$unwrap(result);
    }

    private static Holder<Potion> avp_alien$unwrap(Holder<Potion> holder) {
        if (!(holder instanceof BLibHolder<Potion> blibHolder)) {
            return holder;
        }

        var backing = blibHolder.getBackingHolder();
        return backing == null ? holder : backing;
    }
}
