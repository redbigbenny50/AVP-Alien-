package com.alien.common.gameplay.entity.living.alien.xenomorph.carrier;

public class CarrierAnimationRefs {

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String WALK_ANIMATION_NAME = "walk";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String ATTACKBITE_ANIMATION_NAME = "attack.bite";

    /** Mirrored pair - the side is chosen at dispatch by MirroredAttackSide, never baked into a caller. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACKTAIL_ANIMATION_NAME = "attack.tail";

    /**
     * The throw is mirrored too, unlike other castes' special attacks: it throws with an arm, so it follows the claw's
     * limb rule (lose the left arm and it throws right).
     */
    public static final String SPECIAL_ATTACK_THROW_LEFT_ANIMATION_NAME = "special.attack.throwleft";

    public static final String SPECIAL_ATTACK_THROW_RIGHT_ANIMATION_NAME = "special.attack.throwright";

    public static final String SPECIAL_ATTACK_SCREAM_ANIMATION_NAME = "special.attack.scream";

    public static final String SPECIAL_ATTACK_HOLD_START_ANIMATION_NAME = "special.attack.hold.start";

    public static final String HOLD_WAITING_ANIMATION_NAME = "hold.waiting";

    /** Its own crawl clip. */
    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    /** Blocking transition clips. */
    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    /** Mirrored pair. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /** Mirrored in the water, unlike the runner and prowler, which only bite there. */
    public static final String SWIM_ATTACK_LEFT_ANIMATION_NAME = "swim.attack.left";

    public static final String SWIM_ATTACK_RIGHT_ANIMATION_NAME = "swim.attack.right";

    /**
     * The death collapse, one clip per posture, played as {@code Carrier.die} releases its facehuggers. Posture is
     * latched at the moment of death so a body settling mid-collapse can't swap clips. Held on the last frame for the
     * 20-tick vanilla death window, so the gait can't take the body back over.
     */
    public static final String COLLAPSE_TRIGGER_STANDING_ANIMATION_NAME = "collapse.trigger.standing";

    public static final String COLLAPSE_TRIGGER_CRAWLING_ANIMATION_NAME = "collapse.trigger.crawling";

    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    /** The loop is {@code molt.loop}; the art has no "molting" clip. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    /** Emerge-oriented: the carrier is only a molt destination, so there is no enter clip. */
    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";
}
