package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mobs treat a downed royal as already dead: {@code LivingEntity.canAttack} refuses her, which covers every standard
 * targeting goal from any mod. Players attack by clicking, not through {@code canAttack}, so they can still finish her.
 * This replaced a filter in {@code Queen.hurt} on who could hurt her, which left her immune to unforeseen sources.
 */
@Mixin(LivingEntity.class)
public class MixinLivingEntity_IgnoreDownedRoyal {

    @Inject(method = "canAttack(Lnet/minecraft/world/entity/LivingEntity;)Z", at = @At("HEAD"), cancellable = true)
    private void avp_alien$ignoreDownedRoyal(LivingEntity target, CallbackInfoReturnable<Boolean> callback) {
        if (target instanceof IncapacitatableRoyal royal && royal.isIncapacitated()) {
            // The warden still finishes her: a boss-class threat, and its sonic boom works the bar like a player's
            // blow.
            if ((Object) this instanceof net.minecraft.world.entity.monster.warden.Warden) {
                return;
            }
            callback.setReturnValue(false);
        }
    }
}
