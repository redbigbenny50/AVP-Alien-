package com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian;

/**
 * Praetorian clip names in the dotted {@code <context>.<action>[.<side>]} convention. Three mirrored pairs: claw,
 * backhand and crawl attack; the swim attack and crawl bite are single clips. No lunge clip: the praetorian doesn't
 * pounce.
 */
public class PraetorianAnimationRefs {

    // #####################
    // ## GAIT ##
    // #####################

    public static final String IDLE_ANIMATION_NAME = "idle";

    public static final String WALK_ANIMATION_NAME = "walk";

    public static final String RUN_ANIMATION_NAME = "run";

    public static final String SWIM_ANIMATION_NAME = "swim";

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    // #####################
    // ## AIRBORNE ##
    // #####################
    // Jump holds its last frame for any airtime; land fires on touchdown, only if a jump played.

    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    // #####################
    // ## ATTACKS ##
    // #####################

    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BACKHAND_LEFT_ANIMATION_NAME = "attack.backhand.left";

    public static final String ATTACK_BACKHAND_RIGHT_ANIMATION_NAME = "attack.backhand.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    public static final String SWIM_ATTACK_BITE_ANIMATION_NAME = "swim.attack.bite";

    // #####################
    // ## CRAWL ##
    // #####################
    // A tall caste, so it has the drop/rise pair the low-slung castes lack.

    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    // #####################
    // ## MOLT ##
    // #####################
    // Ships enter, loop and a separate emerge; see CocoonAnimationStateTracker's three-selector constructor.

    public static final String MOLT_ENTER_ANIMATION_NAME = "molt.enter";

    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";
}
