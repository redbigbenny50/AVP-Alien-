package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * [stated] Oct 19 - both arms are full while carrying an egg: no item can be used, in the air or on a block.
 * ({@link EggCarrying}). Both sides refuse, so the client never shows a use the server will not do.
 */
@Mixin(ItemStack.class)
public abstract class MixinItemStack_EggCarrying {

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void avp_alien$armsFullUse(
        Level level,
        Player player,
        InteractionHand hand,
        CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir
    ) {
        if (EggCarrying.isCarrying(player)) {
            cir.setReturnValue(InteractionResultHolder.fail((ItemStack) (Object) this));
        }
    }

    @Inject(method = "useOn", at = @At("HEAD"), cancellable = true)
    private void avp_alien$armsFullUseOn(UseOnContext context, CallbackInfoReturnable<InteractionResult> cir) {
        var player = context.getPlayer();

        if (player != null && EggCarrying.isCarrying(player)) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }
}
