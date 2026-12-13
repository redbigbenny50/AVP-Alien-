package com.alien.mixin;

import com.alien.common.gameplay.hive.economy.HiveBiomassEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Routes every server-side living-entity death through {@link HiveBiomassEvents} so xenomorph kills credit biomass to
 * the killer's home location. Credited at the end of {@code die}, and only when that call is what killed it: a death
 * cancelled by another mod returns early, and a second die() on a mob already dead does nothing, so neither pays twice.
 * Players never reach LivingEntity.die (ServerPlayer overrides it), so MixinServerPlayer_DeathHooks covers them.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_HiveBiomass {

    @Shadow
    protected boolean dead;

    /** Whether this mob was already dead when die() was entered. */
    @Unique
    private boolean avp_alien$biomassWasDead;

    @Inject(method = "die", at = @At("HEAD"))
    private void avp_alien$markDeathStart(DamageSource damageSource, CallbackInfo ci) {
        avp_alien$biomassWasDead = dead;
    }

    @Inject(method = "die", at = @At("TAIL"))
    private void avp_alien$onDie(DamageSource damageSource, CallbackInfo ci) {
        var self = (LivingEntity) (Object) this;
        if (!(self.level() instanceof ServerLevel) || avp_alien$biomassWasDead || !dead) {
            return;
        }
        HiveBiomassEvents.onLivingEntityDeath(self, damageSource.getEntity());
    }
}
