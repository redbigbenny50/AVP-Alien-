package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarryDiag;
import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Nov 22 - the DROP key puts a carried egg down ({@link EggCarrying}).
 * <p>
 * The one way out that nothing can block: it needs no aiming, no free hand and no block in reach, and it is not a
 * right-click, so no claim protection or admin tool sits in front of it. The client sends the drop action even with an
 * empty hand (LocalPlayer.drop sends ServerboundPlayerActionPacket unconditionally - read from the 1.21.1 source), and
 * the server answers it here, in ServerPlayer.drop(boolean), before any item leaves the hand.
 * <p>
 * ⚠ The client has ALREADY taken the item out of its own hand by the time this runs (the same LocalPlayer.drop), so the
 * open menu is sent back in full; without that the carrier would see their held item vanish until the next sync.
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

        EggCarryDiag.log("SERVER drop-key while carrying: {}", EggCarryDiag.name(player));
        EggCarrying.putDown(player, egg);
        player.containerMenu.sendAllDataToRemote();
        cir.setReturnValue(false);
    }
}
