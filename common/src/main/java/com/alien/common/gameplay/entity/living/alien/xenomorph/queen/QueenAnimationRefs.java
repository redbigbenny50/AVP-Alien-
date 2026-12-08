package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

public class QueenAnimationRefs {

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    public static final String HIBERNATE_ANIMATION_NAME = "hibernate";

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String INCAPACITATED_ANIMATION_NAME = "incapacitated.loop";

    public static final String INCAPACITATED_DROP_ANIMATION_NAME = "incapacitated.drop";

    public static final String INCAPACITATED_RISE_ANIMATION_NAME = "incapacitated.rise";

    public static final String BOUND_STRUGGLE_ANIMATION_NAME = "bound.struggle";

    /** Mirrored pair: the side is chosen at dispatch by MirroredAttackSide, never by a caller. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    // Crawl posture transitions (edge-driven one-shots). Tick counts are the clip lengths x20, shared by the client
    // animator's track hold and the server's CrawlingManager block window so the two agree.
    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    public static final int CRAWL_DROP_TICKS = 15;

    public static final int CRAWL_RISE_TICKS = 30;

    public static final int CRAWL_ATTACK_DURATION_TICKS = 10;

    // Vertical dig (descending to her location anchor Y): one-shot down, looping dig, one-shot up.
    public static final String DIG_DOWN_ANIMATION_NAME = "digging.drop";

    public static final String DIGGING_ANIMATION_NAME = "digging";

    public static final String DIG_UP_ANIMATION_NAME = "digging.rise";

    // Standing/horizontal dig (also room carving): one-shot raise, looping dig, one-shot lower.
    public static final String DIG_STAND_START_ANIMATION_NAME = "digging.standing.start";

    public static final String STAND_DIGGING_ANIMATION_NAME = "digging.standing";

    public static final String DIG_STAND_STOP_ANIMATION_NAME = "digging.standing.stop";

    public static final String LEFT_BACKHAND_ANIMATION_NAME = "attack.backhandleft";

    public static final String LEFT_SWIPE_DOWN_ANIMATION_NAME = "attack.claw.downwardleft";

    public static final String LEFT_TAIL_STRIKE_ANIMATION_NAME = "attack.tailleft";

    public static final String EMERGE_CRUSHER_ANIMATION_NAME = "molt.emerge.crusher";

    public static final String EMERGE_PRAE_ANIMATION_NAME = "molt.emerge.prae";

    public static final String MOLTING_CRUSHER_ANIMATION_NAME = "molt.loop.crusher";

    public static final String MOLTING_PRAE_ANIMATION_NAME = "molt.loop.prae";

    public static final String RIDE_EGG_SACK_ANIMATION_NAME = "ride.eggsack.free";

    /** Riding the chained eggsack while inhibited: same seat, a bound posture. */
    public static final String RIDE_EGG_SACK_RESTRAINED_ANIMATION_NAME = "ride.eggsack.restrained";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    /** A forward head ram, her only non-limb strike. */
    public static final String ATTACK_HEADRAM_ANIMATION_NAME = "attack.headram";

    public static final String SPECIAL_ATTACK_SCREAM_ANIMATION_NAME = "special.attack.scream";

    /** The empress molt. An emerge clip: played reversed to cocoon, forwards to emerge, like the other emerges. */
    public static final String MOLT_EMERGE_EMPRESS_ANIMATION_NAME = "molt.emerge.empress";

    public static final String MOLT_LOOP_EMPRESS_ANIMATION_NAME = "molt.loop.empress";

    public static final String RIGHT_BACKHAND_ANIMATION_NAME = "attack.backhandright";

    public static final String RIGHT_SWIPE_DOWN_ANIMATION_NAME = "attack.claw.downwardright";

    public static final String RIGHT_TAIL_STRIKE_ANIMATION_NAME = "attack.tailright";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";
}
