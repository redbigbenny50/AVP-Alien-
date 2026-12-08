package com.alien.common.gameplay.entity.living.alien.xenomorph.empress;

public class EmpressAnimationRefs {

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String WALK_ANIMATION_NAME = "walk";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    /**
     * Three sack clips where the queen has one: sit (as she mounts or the sack is summoned), the ride loop, and get-off
     * when an attack pulls her away.
     */
    public static final String RIDE_EGGSACK_SIT_ANIMATION_NAME = "ride.eggsack.sit";

    public static final String RIDE_EGGSACK_ANIMATION_NAME = "ride.eggsack.free";

    public static final String RIDE_EGGSACK_GETOFF_ANIMATION_NAME = "ride.eggsack.getoff";

    // Her crawl set. Tick counts are the clip lengths x20, shared by the client animator's track hold and the server's
    // CrawlingManager block window.
    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    public static final int CRAWL_DROP_TICKS = 20;

    public static final int CRAWL_RISE_TICKS = 20;

    /** Mirrored pair: the side is chosen at dispatch by MirroredAttackSide, never by a caller. */
    public static final String SWIPEDOWN_LEFT_ANIMATION_NAME = "attack.clawsleft";

    public static final String SWIPEDOWN_RIGHT_ANIMATION_NAME = "attack.clawsright";

    /** Mirrored pair. */
    public static final String BACKHAND_LEFT_ANIMATION_NAME = "attack.backhandleft";

    public static final String BACKHAND_RIGHT_ANIMATION_NAME = "attack.backhandright";

    /** Mirrored pair: a tail has no left/right limb, but the art has both sweeps and the side alternates. */
    public static final String TAILSTRIKE_LEFT_ANIMATION_NAME = "attack.tailleft";

    public static final String TAILSTRIKE_RIGHT_ANIMATION_NAME = "attack.tailright";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_HEADRAM_ANIMATION_NAME = "attack.headram";

    public static final String SPECIAL_ATTACK_SCREAM_ANIMATION_NAME = "special.attack.scream";

    /** Mirrored pair. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    /**
     * Both arms at once, so it follows the ravager double-claw rule: 50% damage with one arm missing, no swing with
     * both gone. One clip, not a mirrored pair.
     */
    public static final String SWIM_ATTACK_CLAWS_ANIMATION_NAME = "swim.attack.claws";

    /** An idle variant that flicks the tail - purely cosmetic, picked at random between idles. */
    public static final String IDLE_TAIL_ANIMATION_NAME = "idle.tail";

    /** The molt loop is {@code molt.loop}; the art has no {@code molting} clip. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    /** Emerge-oriented: the empress is only a molt destination, so there is no enter clip and none is needed. */
    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";

    /** Dig clips. Names match the queen's, so the two dispatchers stay comparable. */
    public static final String DIG_DOWN_ANIMATION_NAME = "digging.drop";

    public static final String DIGGING_ANIMATION_NAME = "digging";

    public static final String DIG_UP_ANIMATION_NAME = "digging.rise";

    public static final String DIG_STAND_START_ANIMATION_NAME = "digging.standing.start";

    public static final String STAND_DIGGING_ANIMATION_NAME = "digging.standing";

    public static final String DIG_STAND_STOP_ANIMATION_NAME = "digging.standing.stop";

    public static final String INCAPACITATED_ANIMATION_NAME = "incapacitated.loop";

    public static final String INCAPACITATED_DROP_ANIMATION_NAME = "incapacitated.drop";

    public static final String INCAPACITATED_RISE_ANIMATION_NAME = "incapacitated.rise";
}
