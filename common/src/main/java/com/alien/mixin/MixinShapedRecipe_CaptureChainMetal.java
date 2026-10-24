package com.alien.mixin;

import com.alien.common.gameplay.capture.CaptureChainMetal;
import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.ShapedRecipe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * [stated] Oct 21 - a capture chain takes the metal of the chain it is crafted from, and with mixed chains "it uses the
 * metal from the top chain". The recipe stays an ordinary shaped recipe (any chain, three in a column), so recipe
 * viewers show it as before; this only marks the result as it is made. The crafting grid lists its slots row by row
 * from the top, so the first filled slot IS the top chain. Fires for every shaped recipe and returns at once unless the
 * result is a capture chain.
 */
@Mixin(ShapedRecipe.class)
public abstract class MixinShapedRecipe_CaptureChainMetal {

    @Inject(
        method = "assemble(Lnet/minecraft/world/item/crafting/CraftingInput;Lnet/minecraft/core/HolderLookup$Provider;)Lnet/minecraft/world/item/ItemStack;",
        at = @At("RETURN")
    )
    private void avp_alien$captureChainMetal(
        CraftingInput input,
        HolderLookup.Provider registries,
        CallbackInfoReturnable<ItemStack> cir
    ) {
        var result = cir.getReturnValue();

        if (result == null || !result.is(AlienItems.CAPTURE_CHAIN.get())) {
            return;
        }

        for (var slot : input.items()) {
            if (!slot.isEmpty()) {
                CaptureChainMetal.apply(result, CaptureChainMetal.ofChainItem(slot));
                return;
            }
        }
    }
}
