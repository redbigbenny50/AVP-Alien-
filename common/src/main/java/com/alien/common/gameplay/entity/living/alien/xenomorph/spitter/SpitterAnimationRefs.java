package com.alien.common.gameplay.entity.living.alien.xenomorph.spitter;

public class SpitterAnimationRefs {

    // #####################
    // ## ANIMATION NAMES ##
    // #####################

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String LUNGE_ANIMATION_NAME = "lunge";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";

    // ###############################
    // ## BIPED ATTACKS ##
    // ###############################

    /** Mirrored pair: go through {@code SpitterAnimationDispatcher.clawAttack()}. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    /** The spitter's signature. Not mirrored - it spits with its head. */
    public static final String SPECIAL_ATTACK_SPIT_ANIMATION_NAME = "special.attack.spit";

    // ###############################
    // ## QUAD ATTACKS ##
    // ###############################
    // Two postures, two attack sets; the posture is a synced flag (Spitter.isQuadPosture), see updateQuadPosture.

    public static final String QUAD_ATTACK_CLAW_LEFT_ANIMATION_NAME = "quad.attack.claw.left";

    public static final String QUAD_ATTACK_CLAW_RIGHT_ANIMATION_NAME = "quad.attack.claw.right";

    public static final String QUAD_ATTACK_BITE_ANIMATION_NAME = "quad.attack.bite";

    public static final String QUAD_ATTACK_TAIL_ANIMATION_NAME = "quad.attack.tail";

    /**
     * Lets quad be held as a posture, so a spitter that charges in stays on all fours. There is no quad walk and no
     * transition clip: walking stands it back up, and the track's 5-tick blend covers the change.
     */
    public static final String QUAD_IDLE_ANIMATION_NAME = "quad.idle";

    // ###############################
    // ## CRAWL ##
    // ###############################

    /** Mirrored pair, crawling. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    /** Named like every other caste's crawl bite. */
    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /**
     * The spit from a wall or ceiling: {@code crawl.idle} on every bone with the neck, head, lips and jaws of {@code
     * special.attack.spit} laid over it, same length as the standing spit. The standing clip is whole-body biped and
     * would stand the spitter up off the wall.
     */
    public static final String CRAWL_ATTACK_SPIT_ANIMATION_NAME = "crawl.attack.spit";

    /** Getting into a crawl. Blocking; a torn-off leg plays the same clip faster. */
    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    // ###############################
    // ## SWIM / AIRBORNE ##
    // ###############################

    /** Mirrored pair: unlike the runner and prowler, the spitter has left/right swim attacks. */
    public static final String SWIM_ATTACK_LEFT_ANIMATION_NAME = "swim.attack.left";

    public static final String SWIM_ATTACK_RIGHT_ANIMATION_NAME = "swim.attack.right";

    /** Holds on its last frame so one clip covers any time in the air. */
    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    // ###############################
    // ## MOLT ##
    // ###############################

    /**
     * Emerge only; there is no {@code molt.enter}. The tracker is emerge-oriented: it plays this forwards to emerge and
     * backwards when a spitter is netted or put to sleep.
     */
    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";

    /** The held in-cocoon pose, also used while netted or resonance-asleep. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";
}
