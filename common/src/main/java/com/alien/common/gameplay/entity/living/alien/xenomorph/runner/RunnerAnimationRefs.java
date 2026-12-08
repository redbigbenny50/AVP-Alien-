package com.alien.common.gameplay.entity.living.alien.xenomorph.runner;

public class RunnerAnimationRefs {

    // #####################
    // ## ANIMATION NAMES ##
    // #####################

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String LUNGE_ANIMATION_NAME = "lunge";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";

    /** Crew gait: dig/place locomotion, used while rostered onto a carve or repair job. */

    // ## ATTACKS ##
    // Naming: <context>.<action>[.<side>]. A constant naming a clip that isn't in the file fails silently every frame.

    /** Mirrored pair - go through {@code RunnerAnimationDispatcher.clawAttack()}, never dispatch directly. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    /** Mirrored pair, crawling. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /**
     * The runner's swim attack is a bite only: there is no mirrored swim pair, so {@code swimAttack()} must not consult
     * MirroredAttackSide the way the drone's and warrior's do.
     */
    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    // ###############
    // ## GAIT ##
    // ###############

    public static final String WALK_DIG_ANIMATION_NAME = "walk.dig";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    public static final String CRAWL_DIG_ANIMATION_NAME = "crawl.dig";

    // ## AIRBORNE ##
    // The lunge is not an airborne pose and must never be borrowed for one: it is driven by the pounce state.

    /** Leaving the ground. Holds on its last frame, so one clip covers a hop, a leap or a fall. */
    public static final String JUMP_ANIMATION_NAME = "jump";

    /** Played on the tick the ground is regained, and only if a jump actually played. */
    public static final String LAND_ANIMATION_NAME = "land";

    // ###############
    // ## MOLT ##
    // ###############

    /** Wrapping up: forwards into the cocoon, backwards to emerge - no separate emerge clip. */
    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    /** Opted into via the loop selector, not the shared default. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";
}
