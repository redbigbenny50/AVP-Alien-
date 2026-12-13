package com.alien.common.gameplay.entity.living.alien.adolescent;

import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * Whole-body dispatch for the adolescent: every command plays one clip on the BODY track, like the Crusher, RazorClaw
 * and Queen dispatchers. The old per-limb composition asked for clips that never existed and logged a warning per limb
 * per frame; an unresolved clip now costs one warning.
 */
public class AdolescentAnimationDispatcher {

    private static final AzCommand<Adolescent> IDLE = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Adolescent> WALK = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Adolescent> RUN = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Adolescent> SWIM = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.SWIM_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Adolescent> CRAWL = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Adolescent> CRAWL_HOLD = AzCommand.<Adolescent>idempotent()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<Adolescent> POUNCE = AzCommand.<Adolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.POUNCE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Adolescent> BITE_ATTACK = AzCommand.<Adolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Adolescent> SWIPE_ATTACK = AzCommand.<Adolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Adolescent> SWIM_BITE_ATTACK = AzCommand.<Adolescent>replay()
        .play(AzAlienAnimationUtil.BODY, AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private final Adolescent adolescent;

    public AdolescentAnimationDispatcher(Adolescent adolescent) {
        this.adolescent = adolescent;
    }

    public void crawl() {
        CRAWL.dispatchForEntity(adolescent);
    }

    public void crawlHold() {
        CRAWL_HOLD.dispatchForEntity(adolescent);
    }

    public void idle() {
        IDLE.dispatchForEntity(adolescent);
    }

    public void lunge() {
        POUNCE.dispatchForEntity(adolescent);
    }

    public void run() {
        RUN.dispatchForEntity(adolescent);
    }

    public void swim() {
        SWIM.dispatchForEntity(adolescent);
    }

    public void walk() {
        WALK.dispatchForEntity(adolescent);
    }

    public void biteAttack() {
        BITE_ATTACK.dispatchForEntity(adolescent);
    }

    /** The bite at a given speed, so the clip fills the synced attack length. */
    public void biteAttack(float speed) {
        playOnce(AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME, speed);
    }

    /** Kept under the old name; plays the whole-body {@code attack.swipe}. */
    public void rightClawAttack() {
        SWIPE_ATTACK.dispatchForEntity(adolescent);
    }

    /** The swipe at a given speed, so the clip fills the synced attack length. */
    public void rightClawAttack(float speed) {
        playOnce(AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME, speed);
    }

    public void swimBiteAttack() {
        SWIM_BITE_ATTACK.dispatchForEntity(adolescent);
    }

    /** The underwater bite at a given speed; the animator picks it for a bite while submerged. */
    public void swimBiteAttack(float speed) {
        playOnce(AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME, speed);
    }

    private void playOnce(String clip, float speed) {
        AzCommand.<Adolescent>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(adolescent);
    }
}
