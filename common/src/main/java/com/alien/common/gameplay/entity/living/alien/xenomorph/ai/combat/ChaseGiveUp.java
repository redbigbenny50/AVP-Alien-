package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.Alien;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Oct 7 - A XENOMORPH STOPS RE-SEARCHING FOR A TARGET IT HAS PROVEN IT CANNOT REACH.
 * <p>
 * A tester's /blib perf: the queen spent 749 us per tick in MoveToTargetAction and 5 of her 11 path searches failed -
 * she kept chasing something she could not get to, and every retry was a full block-breaking path search (a praetorian
 * doing the same hit 9 ms per tick). The pathfinder's own failure back-off spaces retries out, but the plan simply
 * re-picks the same target and searches again.
 * <p>
 * Rule: two failed searches for the SAME target within 30 s and the xenomorph lets that target go and will not pick it
 * up again for 10 s. Exception, always: a target that hurt this xenomorph in the last 5 s is never ignored - a mob
 * being shot is never made to stand there and take it. Server thread only; entries die with the xenomorph.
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
     * Oct 17 - TARGETS ABOVE GET 25 SECONDS, NOT TWO FAILED SEARCHES. [stated] a tester filmed xenos under a player on
     * a ledge: they never try to reach him, "just sits there then gives up even when attacked"; his ruling: "extend the
     * give up for targets above them ... maybe 20s or 25". A target this high above is exactly the one whose searches
     * fail (no route up yet), so the old rule dropped it in seconds. Now it is chased until the searches have been
     * failing for {@link #ELEVATED_PERSIST_TICKS}, and its hits keep it engaged for as long.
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

    /** {@return true if this alien has given {@code target} up as unreachable and should not acquire it right now} */
    /**
     * Nov 10 - gives a target up outright: left alone for the same {@value #IGNORE_TICKS} ticks a run of failed
     * searches earns, unless it is engaged (in reach, hitting, being hit). For a rule that has already decided the
     * target cannot be reached (the target sensor's no-progress rule) - without this the next scan picked the same
     * target straight back up, dropped it again, and so on every scan.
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

    /** Oct 10 - within this many blocks a xenomorph is in the fight, whatever its path search says. */
    private static final double ENGAGED_DISTANCE_SQR = 4.5 * 4.5;

    /**
     * Oct 10 - ⭐ A TARGET THE PACK IS ACTUALLY FIGHTING IS NOT "UNREACHABLE".
     * <p>
     * [tester] vent defenders "despite actively being attacked ... quickly forgot the current attacker while single
     * individuals remained persistent and were quickly dispatched". The give-up rule only excused a xenomorph that had
     * itself been hit in the last 5 s. In a GROUP, most members are not the one being hit, and their path searches fail
     * for the very reason they are in a group - the attacker is boxed in by their own packmates, so there is no free
     * cell to path to. Two failed searches and they dropped the attacker for 10 s, while the lone xenomorph (clear
     * path, or the one taking the hits) kept fighting and died alone.
     * <p>
     * Engaged now means ANY of: it was hit by the target recently, it hit the target recently, it is within melee reach
     * of the target, or the target was hit by any xenomorph in the last 5 s - if a packmate is landing blows, the
     * target is plainly reachable, and the pack stays on it.
     */
    public static boolean isEngaged(@NotNull Alien alien, @NotNull LivingEntity target) {
        if (hurtByRecently(alien, target)) {
            return true;
        }

        if (alien.getLastHurtMob() == target && alien.tickCount - alien.getLastHurtMobTimestamp() < RECENT_HURT_TICKS) {
            return true;
        }

        // Level with it as well as close: a target perched just overhead (a pillar, a ledge) is near but NOT reachable,
        // and must still be given up on.
        if (alien.distanceToSqr(target) <= ENGAGED_DISTANCE_SQR && Math.abs(alien.getY() - target.getY()) <= 2.0) {
            return true;
        }

        return target.getLastHurtByMob() instanceof Alien
            && target.tickCount - target.getLastHurtByMobTimestamp() < RECENT_HURT_TICKS;
    }

    private static boolean hurtByRecently(Alien alien, LivingEntity target) {
        // A target above shooting down keeps the xenomorph engaged for 25 s between hits, not 5.
        var window = isElevated(alien, target) ? ELEVATED_PERSIST_TICKS : RECENT_HURT_TICKS;
        return alien.getLastHurtByMob() == target && alien.tickCount - alien.getLastHurtByMobTimestamp() < window;
    }

    private static final class State {

        private UUID failedTarget;

        private int failures;

        private long firstFailureTick;

        private UUID ignoredTarget;

        private long ignoreUntilTick;
    }
}
