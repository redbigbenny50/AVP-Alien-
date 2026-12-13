package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.parasite.HostDeathBurst;
import com.alien.common.gameplay.entity.living.alien.parasite.HuggerImmunity;
import com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle;
import com.alien.common.gameplay.hive.economy.HiveBiomassEvents;
import com.alien.common.gameplay.hive.party.HostStruggle;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * ServerPlayer.die overrides LivingEntity.die without calling super, so the LivingEntity and Player death hooks never
 * ran for real players: a marked embryo vanished on respawn instead of bursting, and a xenomorph that killed a player
 * earned its hive no biomass. This runs the same hooks for players, at the end of die() only: a death cancelled by
 * another mod (a revive or downed-state mod) returns early and never reaches them.
 */
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayer_DeathHooks {

    @Inject(method = "die", at = @At("TAIL"))
    private void avp_alien$playerDeathHooks(DamageSource damageSource, CallbackInfo ci) {
        var self = (ServerPlayer) (Object) this;

        if (!self.isDeadOrDying()) {
            return;
        }

        HiveBiomassEvents.onLivingEntityDeath(self, damageSource.getEntity());
        HostStruggle.end(self);
        HuggerStruggle.end(self);
        HuggerImmunity.reset(self);
        HostDeathBurst.onDeath(self);
    }
}
