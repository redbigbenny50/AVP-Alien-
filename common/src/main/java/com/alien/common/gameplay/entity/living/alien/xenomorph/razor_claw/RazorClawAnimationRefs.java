package com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw;

public class RazorClawAnimationRefs {

    /** Mirrored pair: the side is chosen at dispatch by MirroredAttackSide. */
    public static final String ATTACK_CLAW_LEFT_ANIMATION_NAME = "attack.claw.left";

    public static final String ATTACK_CLAW_RIGHT_ANIMATION_NAME = "attack.claw.right";

    public static final String ATTACK_BITE_ANIMATION_NAME = "attack.bite";

    public static final String ATTACK_TAIL_ANIMATION_NAME = "attack.tail";

    /** One clip using both claws, not a mirrored pair. */
    public static final String SWIM_ATTACK_ANIMATION_NAME = "swim.attack.claws";

    /** The AoE spin, a mirrored pair (a triggered special, but it follows the claw's side rule). */
    public static final String SPECIAL_ATTACK_SPIN_LEFT_ANIMATION_NAME = "special.attack.aoespinleft";

    public static final String SPECIAL_ATTACK_SPIN_RIGHT_ANIMATION_NAME = "special.attack.aoespinright";

    public static final String CRAWL_ANIMATION_NAME = "crawl";

    public static final String CRAWL_IDLE_ANIMATION_NAME = "crawl.idle";

    /** Blocking posture transition clips. */
    public static final String CRAWL_DROP_ANIMATION_NAME = "crawl.drop";

    public static final String CRAWL_RISE_ANIMATION_NAME = "crawl.rise";

    /** Mirrored pair. */
    public static final String CRAWL_ATTACK_LEFT_ANIMATION_NAME = "crawl.attack.left";

    public static final String CRAWL_ATTACK_RIGHT_ANIMATION_NAME = "crawl.attack.right";

    public static final String CRAWL_ATTACK_BITE_ANIMATION_NAME = "crawl.attack.bite";

    /** The flurry: one two-armed clip, replayed four times in a row by {@code FlurryAttackExecutor}. */
    public static final String ATTACK_QUICK_ANIMATION_NAME = "attack.quick";

    /** The evasive roll that starts the speed buff. */
    public static final String DODGE_ANIMATION_NAME = "dodge";

    /** Mirrored pair: the armour-piercing charge leads with one arm, so it follows the claw's side rule. */
    public static final String SPECIAL_ATTACK_CHARGE_LEFT_ANIMATION_NAME = "special.attack.chargeleft";

    public static final String SPECIAL_ATTACK_CHARGE_RIGHT_ANIMATION_NAME = "special.attack.chargeright";

    public static final String JUMP_ANIMATION_NAME = "jump";

    public static final String LAND_ANIMATION_NAME = "land";

    /** The molt loop is {@code molt.loop}, not the default "molting", which this model doesn't have. */
    public static final String MOLT_LOOP_ANIMATION_NAME = "molt.loop";

    /** The razor claw is only a molt destination, so there is an emerge clip but no enter clip. */
    public static final String MOLT_EMERGE_ANIMATION_NAME = "molt.emerge";
}
