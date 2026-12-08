package com.alien.common.gameplay.entity.living.alien.xenomorph.prowler;

/**
 * Animation names for the prowler: whole-body clips played on one track, like every other alien.
 */
public class ProwlerAnimationRefs {

    // #####################
    // ## ANIMATION NAMES ##
    // #####################

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String LUNGE_ANIMATION_NAME = "lunge";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";

    // ###############
    // ## ATTACKS ##
    // ###############

    /** Mirrored pair: go through {@code ProwlerAnimationDispatcher.clawAttack()}, never dispatch directly. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    /** Mirrored pair, crawling. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /**
     * Bite only in the water, like the runner: no mirrored swim pair, so {@code swimAttack()} must not consult
     * MirroredAttackSide.
     */
    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    // ###############
    // ## CRAWL ##
    // ###############
    // No crawl.drop / crawl.rise: the prowler is low like the runner and has no posture change. The clips don't exist.

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    // #####################
    // ## AIRBORNE ##
    // #####################
    // Don't reuse lunge here; it belongs to the pounce.

    /** Holds on its last frame so one clip covers any airborne duration. */
    public static final String JUMP_ANIMATION_NAME = "jump";

    /** Played on the tick the ground is regained, and only if a jump actually played. */
    public static final String LAND_ANIMATION_NAME = "land";

    // ###############
    // ## MOLT ##
    // ###############

    /** Wrapping up: forwards to cocoon, backwards to emerge; no separate emerge clip. */
    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    /** Per-caste molt loop, opted into via the loop selector rather than the shared default. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";
}
