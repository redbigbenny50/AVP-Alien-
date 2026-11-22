package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Nov 10 - THE LEAP'S LAUNCH VELOCITY, aimed so it lands on the target. [tester] facehuggers "launching 60 feet" and
 * "weird lunging at far distances"; the log showed facehuggers 14 blocks below a player ending up 18 blocks ABOVE him.
 * <p>
 * The old launch pointed straight at the target with a speed of a fifth of the distance per tick and ignored gravity
 * and air drag: 14 blocks straight up became 2.8 blocks a tick upward - about 50 blocks of climb - and a 12-block
 * pounce across flew 20 or more. This solves for the velocity that actually carries the body to the target in a set
 * flight time under Minecraft's own airborne physics (gravity each tick, then 0.98 vertical and 0.91 horizontal drag),
 * so a near pounce is a quick hop and a far one a longer arc that comes down on the prey, not past it.
 * </p>
 */
public final class LeapTrajectory {

    /** Horizontal drag per airborne tick (LivingEntity.travel, no block underfoot). */
    private static final double HORIZONTAL_DRAG = 0.91;

    /** Vertical drag per airborne tick. */
    private static final double VERTICAL_DRAG = 0.98;

    /** Blocks per tick the leap covers on average across the ground; the flight time follows from it. */
    private static final double AVERAGE_GROUND_SPEED = 0.9;

    private static final int MIN_FLIGHT_TICKS = 6;

    private static final int MAX_FLIGHT_TICKS = 22;

    /** No launch faster than this, in blocks per tick - a ceiling, not a target. */
    private static final double MAX_LAUNCH_SPEED = 2.0;

    /** Every leap leaves the ground at least this fast upward, so it is a leap and not a slide. */
    private static final double MIN_LIFT = 0.25;

    private LeapTrajectory() {}

    /**
     * {@return the velocity that lands the leaper on the target's body}
     *
     * @param leaper the leaping mob
     * @param target what it leaps at
     */
    public static Vec3 launchVelocity(LivingEntity leaper, LivingEntity target) {
        var from = leaper.position();
        var to = target.position().add(0.0, target.getBbHeight() * 0.4, 0.0);
        var dx = to.x - from.x;
        var dz = to.z - from.z;
        var dy = to.y - from.y;
        var ground = Math.sqrt(dx * dx + dz * dz);
        var ticks = (int) Math.max(MIN_FLIGHT_TICKS, Math.min(MAX_FLIGHT_TICKS, Math.round(ground / AVERAGE_GROUND_SPEED + 4.0)));
        var gravity = Math.max(0.0, leaper.getGravity());

        // Horizontal: speed v decays by the drag each tick, so the distance covered is v * (1 - d^T) / (1 - d).
        var horizontalFactor = (1.0 - Math.pow(HORIZONTAL_DRAG, ticks)) / (1.0 - HORIZONTAL_DRAG);
        var horizontalSpeed = ground / horizontalFactor;

        // Vertical: height after T ticks is A * v0 - B, A the dragged sum of the launch speed and B what gravity takes.
        var a = 0.0;
        var b = 0.0;
        var decay = 1.0;
        var fall = 0.0;

        for (var tick = 0; tick < ticks; tick++) {
            a += decay;
            b += fall;
            decay *= VERTICAL_DRAG;
            fall = (fall + gravity) * VERTICAL_DRAG;
        }

        var lift = Math.max(MIN_LIFT, (dy + b) / a);
        var velocity = ground < 1.0E-4
            ? new Vec3(0.0, lift, 0.0)
            : new Vec3(dx / ground * horizontalSpeed, lift, dz / ground * horizontalSpeed);
        var speed = velocity.length();

        return speed > MAX_LAUNCH_SPEED ? velocity.scale(MAX_LAUNCH_SPEED / speed) : velocity;
    }
}
