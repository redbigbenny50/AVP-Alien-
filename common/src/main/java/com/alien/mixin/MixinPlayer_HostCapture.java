package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle;
import com.alien.common.gameplay.hive.party.HostStruggle;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The player half of the host-capture arc. Dismount lock: vanilla lets a passenger sneak off, which would skip the
 * struggle bar entirely, so a player carried by a xenomorph can't dismount voluntarily. {@link HostStruggle} ticks from
 * the player, so the bar and the carrier's speed modifier are cleaned up even if the carrier dies or unloads. Death
 * clean-up lives in MixinServerPlayer_DeathHooks: ServerPlayer.die never calls Player.die.
 */
@Mixin(Player.class)
public abstract class MixinPlayer_HostCapture {

    @Inject(method = "wantsToStopRiding", at = @At("HEAD"), cancellable = true)
    private void avp_alien$noDismountWhileCarried(CallbackInfoReturnable<Boolean> cir) {
        if (HostStruggle.isBeingCarried((Player) (Object) this)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void avp_alien$tickHostStruggle(CallbackInfo ci) {
        var self = (Player) (Object) this;
        HostStruggle.tickPlayer(self);
        HuggerStruggle.tickPlayer(self);
    }
}
