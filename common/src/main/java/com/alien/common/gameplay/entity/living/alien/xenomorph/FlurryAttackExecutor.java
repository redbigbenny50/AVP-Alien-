package com.alien.common.gameplay.entity.living.alien.xenomorph;

import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * An attack whose clip plays several times back to back, landing a hit each time.
 * <p>
 * {@code DefaultAttackExecutor} latches {@code damageDealt} after one hit, so this keeps a per-repeat counter instead.
 * This runs on the server only. The client animator replays the clip itself, once per repeat, working the repeat length
 * out from the synced attack duration (repeats times the scaled repeat), so speed buffs keep the two in step.
 */
public class FlurryAttackExecutor implements AttackExecutor {

    private final int repeats;

    private final int ticksPerRepeat;

    /** The scaled repeat length, resolved at onStart from the entity; see Xenomorph.attackSpeedMultiplier. */
    private int activeTicksPerRepeat;

    private int elapsedTicks;

    private int repeatsDone;

    private boolean damageDealtThisRepeat;

    private boolean repeatStartedThisTick;

    private @Nullable LivingEntity target;

    public FlurryAttackExecutor(int repeats, int ticksPerRepeat) {
        this.repeats = Math.max(1, repeats);
        this.ticksPerRepeat = Math.max(1, ticksPerRepeat);
    }

    /** True for exactly one tick at the start of each repeat (server side; the client keeps its own count). */
    public boolean repeatStartedThisTick() {
        return repeatStartedThisTick;
    }

    @Override
    public int totalDurationInTicks(AttackType attack) {
        return repeats * ticksPerRepeat;
    }

    @Override
    public int totalDurationInTicks(Xenomorph entity, AttackType attack) {
        return repeats * entity.scaleAttackDuration(ticksPerRepeat);
    }

    @Override
    public void onStart(Xenomorph entity, AttackType attack, @Nullable LivingEntity target) {
        // Scale the repeat, not the count: a speed buff makes each blow faster but must not add blows (and damage).
        this.activeTicksPerRepeat = entity.scaleAttackDuration(ticksPerRepeat);
        this.elapsedTicks = 0;
        this.repeatsDone = 0;
        this.damageDealtThisRepeat = false;
        this.repeatStartedThisTick = true;
        this.target = target;
    }

    @Override
    public boolean onTick(Xenomorph entity, AttackType attack) {
        var tickWithinRepeat = elapsedTicks % activeTicksPerRepeat;

        // A fresh repeat opens whenever we wrap back to tick 0, except the very first (onStart already flagged it).
        repeatStartedThisTick = tickWithinRepeat == 0 && elapsedTicks > 0;

        if (repeatStartedThisTick) {
            damageDealtThisRepeat = false;
        }

        if (!damageDealtThisRepeat && target != null && target.isAlive()) {
            var damageTick = (int) (activeTicksPerRepeat * attack.damageThresholdPercent());

            if (tickWithinRepeat >= damageTick) {
                attack.damageApplicator().apply(entity, target);
                damageDealtThisRepeat = true;
                repeatsDone++;
            }
        }

        elapsedTicks++;

        return elapsedTicks < repeats * activeTicksPerRepeat;
    }

    @Override
    public void onComplete(Xenomorph entity, AttackType attack) {
        target = null;
        repeatStartedThisTick = false;
    }

    public int repeatsDone() {
        return repeatsDone;
    }
}
