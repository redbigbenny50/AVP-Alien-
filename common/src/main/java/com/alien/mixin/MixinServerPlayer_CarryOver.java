package com.alien.mixin;

import com.alien.common.gameplay.effect.BloodLossStatusEffect;
import com.alien.common.gameplay.entity.living.alien.parasite.HuggerTravel;
import com.alien.common.model.alien.Host;
import com.alien.common.registry.init.AlienMobEffects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Player state that has to survive leaving a level.
 * <ul>
 * <li>The player file carries the facehuggers on the player's face (see {@link HuggerTravel}), so a logout or a crash
 * keeps them and they go back on after login.</li>
 * <li>Returning from the End builds a new player and vanilla's {@code restoreFrom} copies none of this mod's host
 * state, so the embryo, its genes and timers, and the blood-loss health cut are copied the way a relog keeps them. Only
 * for that return ({@code keepEverything}); a death still clears them.</li>
 * </ul>
 */
@Mixin(ServerPlayer.class)
public abstract class MixinServerPlayer_CarryOver {

    @Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
    private void avp_alien$saveHeldHuggers(CompoundTag tag, CallbackInfo ci) {
        HuggerTravel.save((ServerPlayer) (Object) this, tag);
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void avp_alien$loadHeldHuggers(CompoundTag tag, CallbackInfo ci) {
        HuggerTravel.load((ServerPlayer) (Object) this, tag);
    }

    @Inject(method = "restoreFrom", at = @At("TAIL"))
    private void avp_alien$keepHostState(ServerPlayer oldPlayer, boolean keepEverything, CallbackInfo ci) {
        if (!keepEverything) {
            return;
        }

        var self = (ServerPlayer) (Object) this;
        var from = (Host) oldPlayer;
        var to = (Host) self;

        from.getEmbryoType().ifSome(to::setEmbryoType);
        to.setEmbryoGrowthTimeInTicks(from.getEmbryoGrowthTimeInTicks());
        to.setEmbedGameTime(from.getEmbedGameTime());
        to.setSuppressionDoseCount(from.getSuppressionDoseCount());
        to.setJellyToxicity(from.getJellyToxicity());
        to.setSuppressionSpent(from.isSuppressionSpent());
        to.setEmbryoWithered(from.isEmbryoWithered());
        to.setEmbryoIrradiated(from.isEmbryoIrradiated());

        // Same save and load a relog uses; without avp_human there are no genes to copy.
        if (com.alien.compatibility.avp_human.AVPHuman.MOD.isLoaded()) {
            var genes = new CompoundTag();
            from.getOrCreateParasiteGeneContainer().save(genes);

            if (!genes.isEmpty()) {
                to.getOrCreateParasiteGeneContainer().load(genes);
            }
        }

        // The blood-loss cut is a transient modifier (vanilla copies only base values); the effect itself was copied.
        var reduction = BloodLossStatusEffect.getMaxHealthReduction(oldPlayer);

        if (reduction > 0 && self.hasEffect(AlienMobEffects.getBloodLossHolder())) {
            BloodLossStatusEffect.setMaxHealthReduction(self, reduction);
            // Health was copied before the cut came back; keep it inside the lowered maximum.
            self.setHealth(Math.min(self.getHealth(), self.getMaxHealth()));
        }
    }
}
