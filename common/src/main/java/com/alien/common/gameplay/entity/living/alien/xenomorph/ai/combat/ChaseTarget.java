package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Steady chase targets for every alien that runs something down (combat chase and host capture). The intercept point
 * jitters every tick and each jump forced a new path search on the server thread. Each chaser now keeps its aim point
 * until the fresh intercept drifts 20% of the distance (1.5 to 6 blocks); within 4 blocks it follows exactly.
 */
public final class ChaseTarget {

    /** Fraction of the distance to the target the aim point may drift before it is replaced. */
    private static final double DRIFT_FRACTION = 0.2;

    private static final double MIN_DRIFT = 1.5;

    private static final double MAX_DRIFT = 6.0;

    /** Inside this distance the chase follows exactly - melee approach needs it. */
    private static final double CLOSE_DISTANCE = 4.0;

    /** A held aim point older than this is refreshed anyway, so nothing chases a stale point for long. */
    private static final int MAX_HOLD_TICKS = 40;

    private record Aim(
        Vec3 point,
        int targetId,
        int tick
    ) {}

    /** Server thread only; entries die with the chaser. */
    private static final Map<Mob, Aim> AIMS = new WeakHashMap<>();

    private ChaseTarget() {}

    /**
     * @param chaser  the alien chasing
     * @param target  what it chases
     * @param desired this tick's intercept point
     * @return the point to steer for: the held one while the fresh intercept is close to it, otherwise the fresh one
     */
    public static Vec3 steady(Mob chaser, Entity target, Vec3 desired) {
        var distance = chaser.distanceTo(target);
        var held = AIMS.get(chaser);

        if (
            held != null
                && held.targetId() == target.getId()
                && distance > CLOSE_DISTANCE
                && chaser.tickCount - held.tick() < MAX_HOLD_TICKS
        ) {
            var drift = Math.min(MAX_DRIFT, Math.max(MIN_DRIFT, distance * DRIFT_FRACTION));

            if (held.point().distanceToSqr(desired) < drift * drift) {
                return held.point();
            }
        }

        AIMS.put(chaser, new Aim(desired, target.getId(), chaser.tickCount));
        return desired;
    }

    /** @param chaser forget its held aim (chase ended) */
    public static void clear(Mob chaser) {
        AIMS.remove(chaser);
    }
}
