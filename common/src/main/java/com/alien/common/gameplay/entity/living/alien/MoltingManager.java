package com.alien.common.gameplay.entity.living.alien;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.model.lifecycle.growth.MoltPhase;
import com.alien.common.model.lifecycle.growth.MoltingProfile;
import com.alien.common.registry.MoltingProfileRegistry;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.jetbrains.annotations.Nullable;

public class MoltingManager implements NBTSerializable {

    public static final String MOLT_PHASE_INDEX_TAG = "moltPhaseIndex";

    public static final String MOLT_PHASE_TICKS_TAG = "moltPhaseTicks";

    public static final String MOLT_TARGET_SCALE_REACHED_TICKS_TAG = "moltTargetScaleReachedTicks";

    private static final ResourceLocation MOLTING_PROFILE_MODIFIER = AlienResources.location("molting_profile");

    private static final int MOLT_FADE_TICKS = 20;

    private static final int RECENTLY_HURT_WINDOW_IN_TICKS = 10 * 20;

    private final Alien entity;

    private int phaseIndex;

    private int phaseElapsedTicks;

    private int targetScaleReachedTicks;

    public MoltingManager(Alien entity) {
        this.entity = entity;
        this.phaseIndex = 0;
        this.phaseElapsedTicks = 0;
        this.targetScaleReachedTicks = Integer.MAX_VALUE;

        var data = getData();

        if (data != null) {
            if (!data.isFullyMatured(phaseIndex)) {
                this.targetScaleReachedTicks = 0;
            }

            applyScaleModifier(data);
        }
    }

    /**
     * Jumps this alien straight to its profile's {@code endScale}, skipping the growth chain (used for /summon).
     * Advancing {@code phaseIndex} past the last phase is what "matured" means here, so it persists through the
     * existing NBT; setting the scale attribute directly would be overwritten by {@link #applyScaleModifier}.
     */
    public void matureImmediately() {
        var data = getData();

        if (data == null || data.isFullyMatured(phaseIndex)) {
            return;
        }

        this.phaseIndex = data.phases().size();
        this.phaseElapsedTicks = 0;
        this.targetScaleReachedTicks = 0;

        applyScaleModifier(data);
        entity.moltAlpha.set(0F);
    }

    public void tick() {
        if (entity.level().isClientSide) {
            return;
        }

        // An arena mob never molts or evolves. Gated above the 30-second valve so nothing below can start one.
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(entity)) {
            return;
        }

        var data = getData();

        if (data == null) {
            targetScaleReachedTicks = Integer.MAX_VALUE;
            return;
        }

        if (data.isFullyMatured(phaseIndex)) {
            entity.moltAlpha.set(0F);
            incrementTargetScaleReachedTicks();
            return;
        }

        targetScaleReachedTicks = 0;

        var currentPhase = data.phases().get(phaseIndex);

        if (!isMolting(currentPhase) && shouldStartMoltImmediately()) {
            // A due molt waits for calm (canStartMolting), but never forever: a player standing next to a potioned
            // queen would otherwise hold her mid-molt at a smaller scale. Same valve as the willStartMolting path
            // below.
            if (!canStartMolting()) {
                if (moltBlockedTicks < MOLT_FORCE_TICKS) {
                    moltBlockedTicks++;
                    return;
                }
            }

            moltBlockedTicks = 0;
            phaseElapsedTicks = currentPhase.idleTicks();
        }

        if (willStartMolting(currentPhase) && !canStartMolting()) {
            // The valve: wait for calm, but not forever (see MOLT_FORCE_TICKS).
            if (moltBlockedTicks < MOLT_FORCE_TICKS) {
                moltBlockedTicks++;
                return;
            }
        }

        moltBlockedTicks = 0;

        phaseElapsedTicks++;

        if (phaseElapsedTicks >= currentPhase.totalTicks()) {
            phaseIndex++;
            phaseElapsedTicks = 0;

            if (data.isFullyMatured(phaseIndex)) {
                targetScaleReachedTicks = 0;
            }

            applyScaleModifier(data);
            entity.moltAlpha.set(0F);
            return;
        }

        var moltAlpha = computeMoltAlpha(currentPhase);
        entity.moltAlpha.set(moltAlpha);

        if (isMolting(currentPhase)) {
            // Only after a visible step: every change re-sends the scale to all trackers and re-measures the hitbox.
            applyScaleModifierIfMoved(data);
        }
    }

    /**
     * Immediately completes the current molt phase (the young alien "ate" something nourishing). Mirrors what
     * {@link #tick()} does when a phase runs out of ticks. No-op once fully matured.
     *
     * @return true if a phase was actually advanced.
     */
    public boolean advancePhase() {
        var data = getData();
        if (data == null || data.isFullyMatured(phaseIndex)) {
            return false;
        }
        phaseIndex++;
        phaseElapsedTicks = 0;
        if (data.isFullyMatured(phaseIndex)) {
            targetScaleReachedTicks = 0;
        }
        applyScaleModifier(data);
        entity.moltAlpha.set(0F);
        return true;
    }

    public boolean hasReachedTargetScale() {
        var data = getData();

        if (data == null) {
            return true;
        }

        return data.isFullyMatured(phaseIndex);
    }

    public boolean hasReachedTargetScaleFor(int ticks) {
        return hasReachedTargetScale() && targetScaleReachedTicks >= ticks;
    }

    public float getCurrentScale() {
        var data = getData();

        if (data == null) {
            return 1.0f;
        }

        if (data.isFullyMatured(phaseIndex)) {
            return data.endScale();
        }

        var currentPhase = data.phases().get(phaseIndex);

        if (!isMolting(currentPhase)) {
            return data.scaleBeforePhase(phaseIndex);
        }

        var moltElapsed = phaseElapsedTicks - currentPhase.idleTicks();
        var moltProgress = (float) moltElapsed / currentPhase.moltTicks();
        var phaseStartScale = data.scaleBeforePhase(phaseIndex);
        var phaseEndScale = data.scaleForPhase(phaseIndex);

        return phaseStartScale + (phaseEndScale - phaseStartScale) * moltProgress;
    }

    public boolean isMolting() {
        var data = getData();

        if (data == null || data.isFullyMatured(phaseIndex)) {
            return false;
        }

        return isMolting(data.phases().get(phaseIndex));
    }

    public void skipToFullMaturity() {
        var data = getData();
        if (data == null) {
            targetScaleReachedTicks = Integer.MAX_VALUE;
            entity.moltAlpha.set(0F);
            return;
        }

        phaseIndex = data.phases().size();
        phaseElapsedTicks = 0;
        targetScaleReachedTicks = Integer.MAX_VALUE;
        entity.moltAlpha.set(0F);
        applyScaleModifier(data);
    }

    private boolean isMolting(MoltPhase phase) {
        return phaseElapsedTicks >= phase.idleTicks();
    }

    private boolean shouldStartMoltImmediately() {
        return entity instanceof Xenomorph xenomorph && xenomorph.getGrowthManager().hasActiveGrowthRequirement();
    }

    private boolean willStartMolting(MoltPhase phase) {
        return !isMolting(phase) && phaseElapsedTicks + 1 >= phase.idleTicks();
    }

    /**
     * How long a due phase may wait for calm before it molts anyway: 600 ticks (30 seconds). Juveniles rarely stand
     * still long enough on their own; {@code SettleToMoltGoal} parks them, and this guarantees progress in cases the
     * goal can't reach (an angry hive bar, a cornered juvenile).
     */
    private static final int MOLT_FORCE_TICKS = 600;

    /** Consecutive ticks this phase has been held at the molt boundary waiting for calm. */
    private int moltBlockedTicks;

    /**
     * True while a phase is due but calm hasn't arrived. The settle-and-molt goal watches this to stop the juvenile.
     */
    public boolean isWaitingToMolt() {
        var data = getData();

        if (data == null || data.isFullyMatured(phaseIndex)) {
            return false;
        }

        return willStartMolting(data.phases().get(phaseIndex)) && !canStartMolting();
    }

    private boolean canStartMolting() {
        return !isVulnerableAndOnFire()
            && !isAggroed()
            && !wasRecentlyHurt()
            && !isHiveLocationTrackingPlayers()
            && !isMoving()
            && !hasActiveBLibPath()
            && !hasNearbyAttackTarget();
    }

    private boolean isVulnerableAndOnFire() {
        return entity.isOnFire() && !entity.fireImmune();
    }

    private boolean isAggroed() {
        return entity.getTarget() != null;
    }

    private boolean wasRecentlyHurt() {
        var lastHurtTime = entity.getLastHurtTimeInTicks();
        return lastHurtTime > 0 && entity.tickCount - lastHurtTime < RECENTLY_HURT_WINDOW_IN_TICKS;
    }

    private boolean isHiveLocationTrackingPlayers() {
        var location = HiveMemberLocationResolver.reserveReturnLocation(entity);
        if (location == null || !location.isAlive()) {
            return false;
        }

        var bossBar = location.bossBar();
        return bossBar != null && bossBar.isAngry();
    }

    private boolean isMoving() {
        return entity.getMovementAnalyzer().isMoving();
    }

    private boolean hasActiveBLibPath() {
        return entity instanceof Xenomorph xenomorph && xenomorph.hasActiveBLibPath();
    }

    private boolean hasNearbyAttackTarget() {
        if (!(entity instanceof Xenomorph xenomorph)) {
            return false;
        }

        return xenomorph.getEntitySenseCache()
            .getByClass(LivingEntity.class)
            .stream()
            .anyMatch(potentialTarget -> AlienPredicates.canAcquireTarget(xenomorph, potentialTarget));
    }

    private float computeMoltAlpha(MoltPhase phase) {
        if (!isMolting(phase)) {
            var ticksUntilMolt = phase.idleTicks() - phaseElapsedTicks;

            if (ticksUntilMolt <= MOLT_FADE_TICKS) {
                return 1.0F - (float) ticksUntilMolt / MOLT_FADE_TICKS;
            }

            return 0F;
        }

        var moltElapsed = phaseElapsedTicks - phase.idleTicks();
        var moltRemaining = phase.moltTicks() - moltElapsed;

        if (moltRemaining <= MOLT_FADE_TICKS) {
            return (float) moltRemaining / MOLT_FADE_TICKS;
        }

        return 1.0F;
    }

    /** Smallest scale change worth re-applying mid-molt; phase starts and ends always apply exactly. */
    private static final double SCALE_REAPPLY_STEP = 0.01;

    private void applyScaleModifierIfMoved(MoltingProfile data) {
        var scaleInstance = entity.getAttribute(Attributes.SCALE);

        if (scaleInstance == null) {
            return;
        }

        var applied = scaleInstance.getModifier(MOLTING_PROFILE_MODIFIER);
        var appliedValue = applied == null ? 0.0 : applied.amount();

        if (Math.abs((getCurrentScale() - 1.0) - appliedValue) < SCALE_REAPPLY_STEP) {
            return;
        }

        applyScaleModifier(data);
    }

    private void applyScaleModifier(MoltingProfile data) {
        var scaleInstance = entity.getAttribute(Attributes.SCALE);

        if (scaleInstance == null) {
            return;
        }

        var currentScale = getCurrentScale();
        var modifierValue = currentScale - 1.0;

        scaleInstance.removeModifier(MOLTING_PROFILE_MODIFIER);

        if (Math.abs(modifierValue) > 0.001) {
            scaleInstance.addTransientModifier(
                new AttributeModifier(MOLTING_PROFILE_MODIFIER, modifierValue, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
            );
        }
    }

    private void incrementTargetScaleReachedTicks() {
        if (targetScaleReachedTicks < Integer.MAX_VALUE) {
            targetScaleReachedTicks++;
        }
    }

    private @Nullable MoltingProfile getData() {
        return MoltingProfileRegistry.get(entity.getType());
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(MOLT_PHASE_INDEX_TAG)) {
            this.phaseIndex = compoundTag.getInt(MOLT_PHASE_INDEX_TAG);
        }

        if (compoundTag.contains(MOLT_PHASE_TICKS_TAG)) {
            this.phaseElapsedTicks = compoundTag.getInt(MOLT_PHASE_TICKS_TAG);
        }

        if (compoundTag.contains(MOLT_TARGET_SCALE_REACHED_TICKS_TAG)) {
            this.targetScaleReachedTicks = compoundTag.getInt(MOLT_TARGET_SCALE_REACHED_TICKS_TAG);
        }

        var data = getData();

        if (data != null) {
            if (!compoundTag.contains(MOLT_TARGET_SCALE_REACHED_TICKS_TAG)) {
                this.targetScaleReachedTicks = data.isFullyMatured(phaseIndex) ? Integer.MAX_VALUE : 0;
            }

            applyScaleModifier(data);
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putInt(MOLT_PHASE_INDEX_TAG, phaseIndex);
        compoundTag.putInt(MOLT_PHASE_TICKS_TAG, phaseElapsedTicks);
        compoundTag.putInt(MOLT_TARGET_SCALE_REACHED_TICKS_TAG, targetScaleReachedTicks);
    }
}
