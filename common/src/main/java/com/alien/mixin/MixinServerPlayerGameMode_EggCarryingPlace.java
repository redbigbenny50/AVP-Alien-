package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarryDiag;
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
 * Nov 22 - crouch + right-click a BLOCK puts a carried egg down on it ({@link EggCarrying#putDownOn}).
 * <p>
 * A block click reaches the server whatever is (or is not) in the hand, and this is the very top of the server's
 * handling of it - ahead of the loader's right-click-block event, so no claim protection can refuse a carrier setting
 * down what is already in their arms. Nothing else about the click happens: no block is used and no item is placed.
 * <p>
 * The repeats of a held button are swallowed for the egg's short pause after a pickup, so picking one up while looking
 * past it at a block does not set it straight back down.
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

        // TEMPORARY Nov 22 diagnostic - see EggCarryDiag.
        EggCarryDiag.log(
            "SERVER block-click while carrying: player={} crouch={} block={} hand={} pause={}",
            EggCarryDiag.name(player),
            player.isShiftKeyDown(),
            hitResult.getBlockPos().toShortString(),
            EggCarryDiag.hand(player),
            egg.isInCarryTogglePause()
        );

        if (!player.isShiftKeyDown()) {
            return;
        }

        if (!egg.isInCarryTogglePause()) {
            EggCarrying.putDownOn(player, egg, hitResult);
        }

        cir.setReturnValue(InteractionResult.SUCCESS);
    }

    /** TEMPORARY Nov 22 diagnostic - a right-click at nothing while carrying. Changes nothing. */
    @Inject(method = "useItem", at = @At("HEAD"))
    private void avp_alien$eggDiagAirClick(
        ServerPlayer player,
        Level level,
        ItemStack stack,
        InteractionHand hand,
        CallbackInfoReturnable<InteractionResult> cir
    ) {
        if (hand == InteractionHand.MAIN_HAND && EggCarrying.isCarrying(player)) {
            EggCarryDiag.log(
                "SERVER air-click while carrying: player={} crouch={} hand={}",
                EggCarryDiag.name(player),
                player.isShiftKeyDown(),
                EggCarryDiag.hand(player)
            );
        }
    }
}
