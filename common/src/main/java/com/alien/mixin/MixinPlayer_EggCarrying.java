package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** [stated] Oct 19 - no attacking with an egg in your arms ({@link EggCarrying}). */
@Mixin(Player.class)
public abstract class MixinPlayer_EggCarrying {

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void avp_alien$armsFullAttack(Entity target, CallbackInfo callback) {
        if (EggCarrying.isCarrying((Player) (Object) this)) {
            callback.cancel();
        }
    }
}
