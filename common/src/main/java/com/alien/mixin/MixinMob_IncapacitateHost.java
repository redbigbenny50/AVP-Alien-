package com.alien.mixin;

import com.alien.common.model.alien.FreeMob;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.goap.v1.GOAPUser;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mob.class)
public abstract class MixinMob_IncapacitateHost extends LivingEntity implements FreeMob {

    protected MixinMob_IncapacitateHost(EntityType<? extends LivingEntity> entityType, Level level) {
        super(entityType, level);
    }

    /** A plain loop: this runs for every mob every tick, and a stream per call was garbage for nothing. */
    @org.spongepowered.asm.mixin.Unique
    private boolean avp_alien$hasParasitePassenger() {
        for (var passenger : this.getPassengers()) {
            if (passenger.getType().is(AlienEntityTypeTags.PARASITES)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Set while removeFreedom has silenced this mob. Vanilla saves the silent flag and the restore is not saved, so a
     * stun or capture cut short by an unload left the mob silent for good. Its own silencing is not saved now, and a
     * mob silenced by something else is never unsilenced by restoreFreedom.
     */
    @org.spongepowered.asm.mixin.Unique
    private boolean avp_alien$freedomSilenced;

    /**
     * The aggressive flag from before removeFreedom cleared it, so restoreFreedom puts back what was there instead of
     * forcing it on (which left freed illagers and piglins with their weapons raised). Only the first removal records
     * it, since a held mob is "removed" again on reload.
     */
    @org.spongepowered.asm.mixin.Unique
    private boolean avp_alien$freedomTookAggression;

    @org.spongepowered.asm.mixin.Unique
    private boolean avp_alien$aggressiveBeforeFreedom;

    /**
     * A mob held by an alien (a facehugger on its face, stunned, carried home or webbed in a host chamber) runs no AI,
     * so its look control never levels its head and it kept looking wherever it last looked. Aliens level their own
     * (see Alien#tick); every other held mob is levelled here.
     */
    @Inject(at = @At("TAIL"), method = "tick")
    private void avp_alien$levelHeldHead(CallbackInfo callbackInfo) {
        if (
            this.getXRot() == 0.0F || this.level().isClientSide
                || (Object) this instanceof com.alien.common.gameplay.entity.living.alien.Alien
        ) {
            return;
        }

        var self = (Mob) (Object) this;

        if (
            avp_alien$hasParasitePassenger()
                || self.hasEffect(com.alien.common.registry.init.AlienMobEffects.getStunnedHolder())
                || com.alien.common.gameplay.hive.party.HostCaptureTask.isBeingCarriedHome(self)
                || com.alien.common.gameplay.hive.structure.HostParking.isParked(self)
        ) {
            com.alien.common.util.HeldHeadLeveling.levelHead(self);
        }
    }

    @Inject(at = @At("TAIL"), method = "addAdditionalSaveData")
    private void avp_alien$doNotSaveFreedomSilence(net.minecraft.nbt.CompoundTag tag, CallbackInfo callbackInfo) {
        if (avp_alien$freedomSilenced) {
            tag.remove("Silent");
        }
    }

    @Override
    protected boolean isImmobile() {
        if (avp_alien$hasParasitePassenger()) {
            return true;
        }

        return super.isImmobile();
    }

    @Override
    public boolean isUsingItem() {
        if (avp_alien$hasParasitePassenger()) {
            return false;
        }

        return super.isUsingItem();
    }

    /**
     * A carried host does nothing while it is the captor's recorded cargo. removeFreedom() only stops a GOAP agent, so
     * vanilla mob AI is suspended by cancelling serverAiStep. Transient, unlike setNoAi(true), so a missed restore
     * can't leave a mob brainless; MixinLivingEntity_Host also blocks its outgoing damage.
     */
    @Inject(at = @At("HEAD"), method = "serverAiStep", cancellable = true)
    private void avp_alien$carriedHostsDoNotAct(CallbackInfo callbackInfo) {
        if (
            com.alien.common.gameplay.hive.party.HostCaptureTask.isBeingCarriedHome(this)
                || com.alien.common.gameplay.hive.structure.HostParking.isParked((Mob) (Object) this)
        ) {
            callbackInfo.cancel();
        }
    }

    @Override
    public void removeFreedom() {
        var self = Mob.class.cast(this);
        self.xxa = 0;
        self.zza = 0;
        self.yya = 0;
        self.yBodyRot = 0;
        self.setSpeed(0.0f);
        if (!avp_alien$freedomTookAggression) {
            avp_alien$freedomTookAggression = true;
            avp_alien$aggressiveBeforeFreedom = self.isAggressive();
        }
        self.setAggressive(false);

        if (!self.isSilent()) {
            avp_alien$freedomSilenced = true;
            self.setSilent(true);
        }

        var agent = ((GOAPUser<?>) self).blib$getGOAPAgentOrNull();

        if (agent != null) {
            agent.setEnabled(false);
        }
    }

    @Override
    public void restoreFreedom() {
        var self = Mob.class.cast(this);
        if (avp_alien$freedomTookAggression) {
            avp_alien$freedomTookAggression = false;
            self.setAggressive(avp_alien$aggressiveBeforeFreedom);
        }

        if (avp_alien$freedomSilenced) {
            avp_alien$freedomSilenced = false;
            self.setSilent(false);
        }

        var agent = ((GOAPUser<?>) self).blib$getGOAPAgentOrNull();

        if (agent != null) {
            agent.setEnabled(true);
        }
    }
}
