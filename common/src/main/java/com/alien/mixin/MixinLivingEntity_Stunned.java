package com.alien.mixin;

import com.alien.common.registry.init.AlienMobEffects;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stunned: no AI, no walking, no jumping. The rest of the tick still runs, so gravity, fluids and pushing still apply
 * and a victim stunned in the air falls instead of hanging there.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_Stunned {

    @Inject(
        method = "aiStep",
        at = @At("HEAD")
    )
    private void stopMovementWhileStunned(CallbackInfo callbackInfo) {
        var self = (LivingEntity) (Object) this;

        if (!self.hasEffect(AlienMobEffects.getStunnedHolder())) {
            return;
        }

        var movement = self.getDeltaMovement();
        self.setDeltaMovement(0.0D, Math.min(0.0D, movement.y), 0.0D);

        if (self instanceof Mob mob) {
            mob.getNavigation().stop();
        }
    }

    /** Treated as immobile for the tick: vanilla then clears the move input and jump and skips the AI step. */
    @ModifyExpressionValue(
        method = "aiStep",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;isImmobile()Z"
        )
    )
    private boolean immobileWhileStunned(boolean immobile) {
        return immobile || ((LivingEntity) (Object) this).hasEffect(AlienMobEffects.getStunnedHolder());
    }
}
