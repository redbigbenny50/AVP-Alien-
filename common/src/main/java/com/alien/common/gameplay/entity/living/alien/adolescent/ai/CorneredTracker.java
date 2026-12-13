package com.alien.common.gameplay.entity.living.alien.adolescent.ai;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.util.DefaultRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Tells whether a fleeing juvenile is cornered: it asks for a retreat position the way {@code AvoidEntityGoal} does and
 * checks the navigator can path there. Only checked every {@link #CHECK_INTERVAL_TICKS} ticks while something is
 * hurting it, and a "cornered" answer is latched for {@link #CORNERED_MEMORY_TICKS} ticks so it doesn't flip back
 * mid-fight.
 */
public final class CorneredTracker {

    /** How often the flee path is re-tested. Lower = more responsive, more path queries. */
    public static final int CHECK_INTERVAL_TICKS = 20;

    /** How long a "cornered" answer sticks, so it doesn't oscillate between fleeing and fighting. */
    public static final int CORNERED_MEMORY_TICKS = 60;

    /** How recently it must have been hurt for the question to be worth asking at all. */
    private static final int THREATENED_MEMORY_TICKS = 100;

    /** Matches AvoidEntityGoal's retreat search, so "can I flee" is asked the way fleeing is done. */
    private static final int FLEE_HORIZONTAL_RANGE = 16;

    private static final int FLEE_VERTICAL_RANGE = 7;

    private int nextCheckTick;

    private int corneredUntilTick;

    /** Re-evaluates on the interval and returns whether the mob is currently boxed in. */
    public boolean tick(PathfinderMob mob) {
        var now = mob.tickCount;

        if (now < corneredUntilTick) {
            return true;
        }

        if (now < nextCheckTick) {
            return false;
        }

        nextCheckTick = now + CHECK_INTERVAL_TICKS;

        var threat = threatOf(mob);

        if (threat == null) {
            return false;
        }

        if (hasSomewhereToRun(mob, threat)) {
            return false;
        }

        corneredUntilTick = now + CORNERED_MEMORY_TICKS;
        return true;
    }

    public boolean isCornered(PathfinderMob mob) {
        return mob.tickCount < corneredUntilTick;
    }

    /** Whatever is hurting it now; must be recent, or an old wound would keep it testing paths forever. */
    public static @Nullable LivingEntity threatOf(PathfinderMob mob) {
        var attacker = mob.getLastHurtByMob();

        if (attacker == null || !attacker.isAlive()) {
            return null;
        }

        return mob.tickCount - com.alien.common.gameplay.entity.living.alien.AlienRetaliation.lastHitTimestamp(
            mob
        ) <= THREATENED_MEMORY_TICKS ? attacker : null;
    }

    private static boolean hasSomewhereToRun(PathfinderMob mob, LivingEntity threat) {
        var away = DefaultRandomPos.getPosAway(
            mob,
            FLEE_HORIZONTAL_RANGE,
            FLEE_VERTICAL_RANGE,
            new Vec3(threat.getX(), threat.getY(), threat.getZ())
        );

        if (away == null) {
            return false;
        }

        // A visible position isn't a reachable one (getPosAway can return a tile behind a wall); only a real path
        // counts.
        var path = mob.getNavigation().createPath(away.x, away.y, away.z, 0);

        return path != null && path.canReach();
    }
}
