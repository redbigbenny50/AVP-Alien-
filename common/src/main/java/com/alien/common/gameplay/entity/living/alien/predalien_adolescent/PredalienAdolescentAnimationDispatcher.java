package com.alien.common.gameplay.entity.living.alien.predalien_adolescent;

import com.alien.common.gameplay.entity.living.alien.adolescent.AdolescentAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * Whole-body dispatch for the reworked predalien adolescent: every action plays one clip on the BODY track. Clip names
 * are shared with {@link AdolescentAnimationRefs}; the animation file is its own, so poses differ.
 */
public class PredalienAdolescentAnimationDispatcher {

    private static final AzCommand<PredalienAdolescent> IDLE = AzCommand.<PredalienAdolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienAdolescent> WALK = AzCommand.<PredalienAdolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienAdolescent> RUN = AzCommand.<PredalienAdolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienAdolescent> SWIM = AzCommand.<PredalienAdolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.SWIM_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienAdolescent> CRAWL = AzCommand.<PredalienAdolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienAdolescent> CRAWL_HOLD = AzCommand.<PredalienAdolescent>idempotent()
        .play(
            AzAlienAnimationUtil.BODY,
            AdolescentAnimationRefs.CRAWL_ANIMATION_NAME,
            AzPlayBehaviors.HOLD_ON_LAST_FRAME
        )
        .build();

    private static final AzCommand<PredalienAdolescent> POUNCE = AzCommand.<PredalienAdolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.POUNCE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<PredalienAdolescent> BITE_ATTACK = AzCommand.<PredalienAdolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<PredalienAdolescent> SWIPE_ATTACK = AzCommand.<PredalienAdolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<PredalienAdolescent> SWIM_BITE_ATTACK = AzCommand.<PredalienAdolescent>replay()
        .play(
            AzAlienAnimationUtil.BODY,
            AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME,
            AzPlayBehaviors.PLAY_ONCE
        )
        .build();

    private final PredalienAdolescent predalienAdolescent;

    public PredalienAdolescentAnimationDispatcher(PredalienAdolescent predalienAdolescent) {
        this.predalienAdolescent = predalienAdolescent;
    }

    public void crawl() {
        CRAWL.dispatchForEntity(predalienAdolescent);
    }

    public void crawlHold() {
        CRAWL_HOLD.dispatchForEntity(predalienAdolescent);
    }

    public void idle() {
        IDLE.dispatchForEntity(predalienAdolescent);
    }

    public void lunge() {
        POUNCE.dispatchForEntity(predalienAdolescent);
    }

    public void run() {
        RUN.dispatchForEntity(predalienAdolescent);
    }

    public void swim() {
        SWIM.dispatchForEntity(predalienAdolescent);
    }

    public void walk() {
        WALK.dispatchForEntity(predalienAdolescent);
    }

    public void biteAttack() {
        BITE_ATTACK.dispatchForEntity(predalienAdolescent);
    }

    /** The bite at a given speed, so the clip fills the synced attack length. */
    public void biteAttack(float speed) {
        playOnce(AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME, speed);
    }

    /** Kept under its old name; the rework replaced the per-arm claw with a whole-body swipe. */
    public void rightClawAttack() {
        SWIPE_ATTACK.dispatchForEntity(predalienAdolescent);
    }

    /** The swipe at a given speed, so the clip fills the synced attack length. */
    public void rightClawAttack(float speed) {
        playOnce(AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME, speed);
    }

    public void swimBiteAttack() {
        SWIM_BITE_ATTACK.dispatchForEntity(predalienAdolescent);
    }

    /** The underwater bite at a given speed; the animator picks it for a bite while submerged. */
    public void swimBiteAttack(float speed) {
        playOnce(AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME, speed);
    }

    private void playOnce(String clip, float speed) {
        AzCommand.<PredalienAdolescent>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(predalienAdolescent);
    }
}
