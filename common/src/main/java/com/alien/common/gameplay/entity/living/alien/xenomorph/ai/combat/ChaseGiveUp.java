package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.Alien;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Stops a xenomorph re-searching for a target it can't reach: two failed path searches for the same target within 30 s
 * and it ignores that target for 10 s. A target that hurt it in the last 5 s is never ignored, and targets above get
 * longer (see {@link #ELEVATED_ABOVE}). Server thread only; entries die with the xenomorph.
 */
public final class ChaseGiveUp {

    /** Failed searches for the same target that count as "unreachable". */
    private static final int FAILURES_TO_GIVE_UP = 2;

    /** Failures further apart than this do not add up. */
    private static final long FAILURE_WINDOW_TICKS = 30L * 20L;

    /** How long an unreachable target is left alone. */
    private static final long IGNORE_TICKS = 10L * 20L;

    /** A target that hurt the xenomorph this recently is never ignored. */
    private static final int RECENT_HURT_TICKS = 5 * 20;

    /**
     * Height above which a target counts as elevated. Such targets are chased until searches have been failing for
     * {@link #ELEVATED_PERSIST_TICKS}, since there is often no route up yet, and their hits keep it engaged as long.
     */
    public static final double ELEVATED_ABOVE = 2.0;

    /** How long a target above is pursued through failed searches, and how long its hits keep it engaged. */
    public static final int ELEVATED_PERSIST_TICKS = 25 * 20;

    /** {@return whether the target stands more than a step above this alien} Shared with AlienPredicates. */
    public static boolean isElevated(@NotNull Alien alien, @NotNull LivingEntity target) {
        return target.getY() - alien.getY() > ELEVATED_ABOVE;
    }

    private static final Map<Alien, State> STATES = new WeakHashMap<>();

    private ChaseGiveUp() {}

    /** Records that a chase search toward {@code target} found no path; gives the target up after repeated failures. */
    public static void noteNoPath(@NotNull Alien alien, @NotNull LivingEntity target) {
        if (alien.level().isClientSide()) {
            return;
        }

        var now = alien.level().getGameTime();
        var state = STATES.computeIfAbsent(alien, $ -> new State());

        if (!target.getUUID().equals(state.failedTarget) || now - state.firstFailureTick > FAILURE_WINDOW_TICKS) {
            state.failedTarget = target.getUUID();
            state.failures = 0;
            state.firstFailureTick = now;
        }

        state.failures++;

        if (state.failures < FAILURES_TO_GIVE_UP || isEngaged(alien, target)) {
            return;
        }

        // A target above: only once the searches have been failing for 25 s.
        if (isElevated(alien, target) && now - state.firstFailureTick < ELEVATED_PERSIST_TICKS) {
            return;
        }

        state.ignoredTarget = target.getUUID();
        state.ignoreUntilTick = now + IGNORE_TICKS;
        state.failedTarget = null;
        state.failures = 0;

        if (alien.getTarget() == target) {
            alien.setTarget(null);
        }
    }

    /**
     * Gives a target up outright for the same 10 s a run of failed searches earns, unless engaged (in reach, hitting,
     * being hit). For rules that have already decided the target is unreachable, so the next scan doesn't re-pick it.
     *
     * @param alien  the alien giving up
     * @param target the target it gives up
     */
    public static void giveUp(@NotNull Alien alien, @NotNull LivingEntity target) {
        if (alien.level().isClientSide()) {
            return;
        }

        var state = STATES.computeIfAbsent(alien, $ -> new State());
        state.ignoredTarget = target.getUUID();
        state.ignoreUntilTick = alien.level().getGameTime() + IGNORE_TICKS;
        state.failedTarget = null;
        state.failures = 0;
    }

    /** {@return true if this alien has given {@code target} up as unreachable and should not acquire it right now} */
    public static boolean isGivenUp(@NotNull Alien alien, @NotNull LivingEntity target) {
        var state = STATES.get(alien);

        if (state == null || state.ignoredTarget == null) {
            return false;
        }

        if (alien.level().getGameTime() >= state.ignoreUntilTick) {
            state.ignoredTarget = null;
            return false;
        }

        return state.ignoredTarget.equals(target.getUUID()) && !isEngaged(alien, target);
    }

    /** Within this distance a xenomorph is in the fight, whatever its path search says. */
    private static final double ENGAGED_DISTANCE_SQR = 4.5 * 4.5;

    /**
     * A target the pack is fighting is not unreachable: in a group, path searches fail because packmates fill the cells
     * around the target. Engaged means any of: hit by or hit the target recently, within melee reach, or the target was
     * hit by any xenomorph in the last 5 s.
     */
    public static boolean isEngaged(@NotNull Alien alien, @NotNull LivingEntity target) {
        if (hurtByRecently(alien, target)) {
            return true;
        }

        if (alien.getLastHurtMob() == target && alien.tickCount - alien.getLastHurtMobTimestamp() < RECENT_HURT_TICKS) {
            return true;
        }

        // Level with it as well as close: a target perched just overhead is near but not reachable.
        if (alien.distanceToSqr(target) <= ENGAGED_DISTANCE_SQR && Math.abs(alien.getY() - target.getY()) <= 2.0) {
            return true;
        }

        return target.getLastHurtByMob() instanceof Alien
            && target.tickCount - com.alien.common.gameplay.entity.living.alien.AlienRetaliation.lastHitTimestamp(
                target
            ) < RECENT_HURT_TICKS;
    }

    private static boolean hurtByRecently(Alien alien, LivingEntity target) {
        // A target above shooting down keeps the xenomorph engaged for 25 s between hits, not 5.
        var window = isElevated(alien, target) ? ELEVATED_PERSIST_TICKS : RECENT_HURT_TICKS;
        // The real last hit, not the grudge leash: the leash re-stamps every tick while the target stays close, which
        // would keep an unreachable former attacker "engaged" forever.
        return alien.getLastHurtByMob() == target && alien.tickCount - alien.getLastHitByMobTimestamp() < window;
    }

    private static final class State {

        private UUID failedTarget;

        private int failures;

        private long firstFailureTick;

        private UUID ignoredTarget;

        private long ignoreUntilTick;
    }
}
