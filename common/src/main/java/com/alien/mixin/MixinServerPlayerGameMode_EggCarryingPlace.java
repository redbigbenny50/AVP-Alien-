package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Crouch + right-click a block puts a carried egg down on it ({@link EggCarrying#putDownOn}). Runs at the top of the
 * server's handling, ahead of the loader's event, so claim protection can't refuse it; nothing else about the click
 * happens. Held-button repeats are ignored during the short pause after a pickup.
 */
@Mixin(ServerPlayerGameMode.class)
public abstract class MixinServerPlayerGameMode_EggCarryingPlace {

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void avp_alien$crouchClickBlockPutsEggDown(
        ServerPlayer player,
        Level level,
        ItemStack stack,
        InteractionHand hand,
        BlockHitResult hitResult,
        CallbackInfoReturnable<InteractionResult> cir
    ) {
        if (hand != InteractionHand.MAIN_HAND) {
            return;
        }

        var egg = EggCarrying.carriedBy(player);

        if (egg == null) {
            return;
        }

        if (!player.isShiftKeyDown()) {
            return;
        }

        if (!egg.isInCarryTogglePause()) {
            EggCarrying.putDownOn(player, egg, hitResult);
        }

        cir.setReturnValue(InteractionResult.SUCCESS);
    }
}
