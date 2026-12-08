package com.alien.common.gameplay.entity.living.alien.xenomorph.drone;

public class DroneAnimationRefs {

    // Animation names

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String LUNGE_ANIMATION_NAME = "lunge";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";

    /** Laden gait, played when the drone has an egg on its back or a host clutched to its chest. */
    public static final String WALK_CARRY_ANIMATION_NAME = "walk.carry";

    /** Digging gait, played by carve-crew drones (DroneAnimator) at 70% speed, or 50% for placers. */
    public static final String WALK_DIG_ANIMATION_NAME = "walk.dig";

    // Attacks. Names follow <context>.<action>[.<side>]; a stale name resolves to nothing and fails silently.

    /**
     * Mirrored pair: never dispatch these directly, go through {@code DroneAnimationDispatcher.clawAttack()}. A drone
     * with both arms alternates; one with an arm torn off uses the survivor (see {@code MirroredAttackSide}).
     */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    public static final String ATTACK_GRAB_ANIMATION_NAME = "attack.grab";

    /** Mirrored pair, crawling. Same side rule as the standing claw. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /** Mirrored pair, swimming. Same side rule again. */
    public static final String SWIM_ATTACK_LEFT_ANIMATION_NAME = "swim.attack.left";

    public static final String SWIM_ATTACK_RIGHT_ANIMATION_NAME = "swim.attack.right";

    // Crawl

    /** Getting into a crawl. Blocking; a torn-off leg plays the same clip faster. */
    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    /** Getting back up. */
    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    // Molt

    /** Wrapping itself up. Played forwards to cocoon and backwards to emerge; there is no separate emerge clip. */
    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    /**
     * The wait inside the cocoon. The tracker's shared default is still {@code molting}, so the drone opts in through
     * the loop selector; once every caste is converted, flip the default and delete the selectors.
     */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    /** Airborne. Holds on its last frame so one clip covers any time in the air; see the dispatcher. */
    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    public static final String CRAWL_DIG_ANIMATION_NAME = "crawl.dig";
}
