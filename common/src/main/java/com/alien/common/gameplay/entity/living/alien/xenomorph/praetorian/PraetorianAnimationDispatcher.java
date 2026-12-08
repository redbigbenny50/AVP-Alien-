package com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * Praetorian animation dispatch, single-track on {@code BODY}. Mirrored methods pick a side through
 * {@link MirroredAttackSide}, seeded by the synced attack start so it can't flip mid-swing. No lunge: the praetorian
 * has no pounce clip.
 */
public class PraetorianAnimationDispatcher {

    private static final AzCommand<Praetorian> IDLE = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Praetorian> WALK = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Praetorian> RUN = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Praetorian> SWIM = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.SWIM_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Praetorian> CRAWL = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    /** The authored crawl.idle loop. */
    private static final AzCommand<Praetorian> CRAWL_IDLE = AzCommand.<Praetorian>idempotent()
        .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private final Praetorian praetorian;

    public PraetorianAnimationDispatcher(Praetorian praetorian) {
        this.praetorian = praetorian;
    }

    public void idle() {
        IDLE.dispatchForEntity(praetorian);
    }

    public void walk() {
        WALK.dispatchForEntity(praetorian);
    }

    /**
     * The walk clip at a given speed (1 is as authored). With planted feet on, the animator matches it to the ground
     * covered (XenomorphPlantedLimbs.pace). Set every frame: a playing clip keeps the last speed it was given.
     *
     * @param speed the playback speed
     */
    public void walk(float speed) {
        AzCommand.<Praetorian>idempotent()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void run() {
        RUN.dispatchForEntity(praetorian);
    }

    /**
     * The run clip at a given speed (1 is as authored). With planted feet on, the animator matches it to the ground
     * covered (XenomorphPlantedLimbs.pace). Set every frame: a playing clip keeps the last speed it was given.
     *
     * @param speed the playback speed
     */
    public void run(float speed) {
        AzCommand.<Praetorian>idempotent()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void swim() {
        SWIM.dispatchForEntity(praetorian);
    }

    public void crawl() {
        CRAWL.dispatchForEntity(praetorian);
    }

    public void crawl(float speed) {
        AzCommand.<Praetorian>idempotent()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void crawlHold() {
        CRAWL_IDLE.dispatchForEntity(praetorian);
    }

    /**
     * Getting down into the crawl. Blocking and speed-scaled: a leg torn off plays the same clip faster.
     */
    public void crawlDrop(float speed) {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_DROP_ANIMATION_NAME, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void crawlRise() {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_RISE_ANIMATION_NAME, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Leaving the ground. Holds on its last frame so one clip covers any airborne duration. */
    public void jump() {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.JUMP_ANIMATION_NAME, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void land() {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.LAND_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void biteAttack() {
        biteAttack(1.0F);
    }

    public void biteAttack(float speed) {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    public void tailAttack() {
        tailAttack(1.0F);
    }

    public void tailAttack(float speed) {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.ATTACK_TAIL_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Mirrored claw. */
    public void clawAttack() {
        clawAttack(1.0F);
    }

    public void clawAttack(float speed) {
        var clip = MirroredAttackSide.useLeftArm(praetorian)
            ? PraetorianAnimationRefs.ATTACK_CLAW_LEFT_ANIMATION_NAME
            : PraetorianAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;

        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Historical name: the side is picked, not fixed to the right arm. */
    public void rightClawAttack() {
        clawAttack(1.0F);
    }

    public void rightClawAttack(float speed) {
        clawAttack(speed);
    }

    /** Mirrored backhand, driven by {@code Praetorian.BACKHAND}. */
    public void backhandAttack() {
        backhandAttack(1.0F);
    }

    public void backhandAttack(float speed) {
        var clip = MirroredAttackSide.useLeftArm(praetorian)
            ? PraetorianAnimationRefs.ATTACK_BACKHAND_LEFT_ANIMATION_NAME
            : PraetorianAnimationRefs.ATTACK_BACKHAND_RIGHT_ANIMATION_NAME;

        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Swimming bite: single clip, not mirrored. */
    public void swimAttack() {
        swimAttack(1.0F);
    }

    public void swimAttack(float speed) {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Mirrored crawling swipe, driven by {@code Praetorian.CRAWL_CLAW}. */
    public void crawlAttack() {
        crawlAttack(1.0F);
    }

    public void crawlAttack(float speed) {
        var clip = MirroredAttackSide.useLeftArm(praetorian)
            ? PraetorianAnimationRefs.CRAWL_ATTACK_LEFT_ANIMATION_NAME
            : PraetorianAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;

        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }

    /** Crawling bite - not mirrored. */
    public void crawlBiteAttack() {
        crawlBiteAttack(1.0F);
    }

    public void crawlBiteAttack(float speed) {
        AzCommand.<Praetorian>replay()
            .play(AzAlienAnimationUtil.BODY, PraetorianAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(praetorian);
    }
}
