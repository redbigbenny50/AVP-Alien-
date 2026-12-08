package com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger;

/**
 * No jump or land clips on purpose: the harbinger (like the empress) steps up 3-block walls and never jumps, so don't
 * add the airborne clips other castes have.
 */
public class HarbingerAnimationRefs {

    /** Mirrored pair: the side is chosen at dispatch by MirroredAttackSide. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.clawleft";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.clawright";

    public static final String ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /** Mirrored pair: both sweeps are authored and the side alternates. */
    public static final String ATTACK_TAIL_LEFT_ANIMATION_NAME = "attack.tailleft";

    public static final String ATTACK_TAIL_RIGHT_ANIMATION_NAME = "attack.tailright";

    /**
     * Two-armed ground slam: a 2.0 s clip (40 ticks); the impact frame at 1.4035 s (tick 28) is where the shockwave
     * fires.
     */
    public static final String ATTACK_GROUND_SLAM_ANIMATION_NAME = "special.attack.groundslam";

    public static final int GROUND_SLAM_DURATION_TICKS = 40;

    /** Backhand, mirrored pair: a 1.0 s clip (20 ticks); contact at full extension, tick 10. */
    public static final String ATTACK_BACKHAND_LEFT_ANIMATION_NAME = "attack.backhandleft";

    public static final String ATTACK_BACKHAND_RIGHT_ANIMATION_NAME = "attack.backhandright";

    public static final int BACKHAND_DURATION_TICKS = 20;

    /** Kick: 0.7917 s (16 ticks); contact at tick 10. */
    public static final String ATTACK_KICK_ANIMATION_NAME = "attack.kick";

    public static final int KICK_DURATION_TICKS = 16;

    /** Front kick: 0.7917 s (16 ticks); the leg pistons out at 0.2917 s (tick 6). */
    public static final String ATTACK_FRONT_KICK_ANIMATION_NAME = "attack.frontkick";

    public static final int FRONT_KICK_DURATION_TICKS = 16;

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    // Crawl attacks. The model's only bite clip is already "crawl.attack.bite", so the crawl bite reuses
    // ATTACK_BITE_ANIMATION_NAME; the whip stabs have their own clip per side.
    public static final String ATTACKCRAWL_LEFT_WHIPSTAB_ANIMATION_NAME = "attackcrawl.leftwhipstab";

    public static final String ATTACKCRAWL_RIGHT_WHIPSTAB_ANIMATION_NAME = "attackcrawl.rightwhipstab";

    // Crawl posture transitions; tick counts are clip lengths x20, shared by the client animator and the server's
    // CrawlingManager block window.
    public static final String CRAWL_DOWN_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_UP_ANIMATION_NAME = "crawl.rise";

    public static final int CRAWL_DOWN_TICKS = 13;

    public static final int CRAWL_UP_TICKS = 20;

    public static final int CRAWL_BITE_DURATION_TICKS = 15;

    public static final int CRAWL_WHIPSTAB_DURATION_TICKS = 20;

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String WALK_ANIMATION_NAME = "walk";

    // Back-whip layer. The whip bones are in no body clip, so the whips run as two tracks in parallel with BODY. The
    // idle/movement clips are procedural (one Molang keyframe each); the attack pair is keyframed (3 s, looping) and
    // covers both crawling and any attack.

    public static final String IDLE_LEFT_WHIP_ANIMATION_NAME = "idle.leftwhip";

    public static final String IDLE_RIGHT_WHIP_ANIMATION_NAME = "idle.rightwhip";

    public static final String MOVEMENT_LEFT_WHIP_ANIMATION_NAME = "movement.leftwhip";

    public static final String MOVEMENT_RIGHT_WHIP_ANIMATION_NAME = "movement.rightwhip";

    public static final String ATTACK_LEFT_WHIP_IDLE_ANIMATION_NAME = "attack.leftwhipidle";

    public static final String ATTACK_RIGHT_WHIP_IDLE_ANIMATION_NAME = "attack.rightwhipidle";

    /** Standing whip stabs; see ATTACKCRAWL_* for the prone versions. */
    public static final String ATTACK_LEFT_WHIPSTAB_ANIMATION_NAME = "attack.leftwhipstab";

    public static final String ATTACK_RIGHT_WHIPSTAB_ANIMATION_NAME = "attack.rightwhipstab";

    /** Mirrored pair: the prone claw swipes. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    /** Whip-layer hurt pose, played when a whip has been severed so it stops waving a missing whip. */
    public static final String DAMAGED_WHIPS_ANIMATION_NAME = "damaged.whips";

    /** Water fallback: the bite only needs a head, so it survives losing both arms. */
    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    /**
     * One clip using both arms (not a mirrored pair): one arm lost means 50% damage, both lost means only the bite
     * works, like the ravager and empress double claw.
     */
    public static final String SWIM_ATTACK_CLAWS_ANIMATION_NAME = "swim.attack.claws";

    /** The molt loop is {@code molt.loop}; the default tracker's "molting" clip doesn't exist in this model. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    /** The harbinger is only a molt destination, so there is an emerge clip but no enter clip. */
    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";

}
