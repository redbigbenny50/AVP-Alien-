package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The Drop key puts a carried egg down ({@link EggCarrying}): the one way out nothing can block, needing no aim, free
 * hand or block in reach. The client sends the drop action even with an empty hand, and this answers it in
 * ServerPlayer.drop(boolean) before any item leaves the hand. The client has already removed the held item locally, so
 * the open menu is resent in full.
 */
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayer_EggCarryingDrop {

    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true)
    private void avp_alien$dropKeyPutsEggDown(boolean dropStack, CallbackInfoReturnable<Boolean> cir) {
        var player = (ServerPlayer) (Object) this;
        var egg = EggCarrying.carriedBy(player);

        if (egg == null) {
            return;
        }

        EggCarrying.putDown(player, egg);
        player.containerMenu.sendAllDataToRemote();
        cir.setReturnValue(false);
    }
}
