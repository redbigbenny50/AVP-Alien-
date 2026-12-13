package com.alien.common.gameplay.entity.living.alien.xenomorph.empress;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;
import com.blib.api.client.animation.v1.command.policy.AzDispatchMode;

public class EmpressAnimationDispatcher {

    private static final AzCommand<Empress> IDLE = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Empress> RUN = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Empress> WALK = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Empress> SWIM = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.SWIM_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Empress> SIT_ON_OVIPOSITOR = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.RIDE_EGGSACK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    // Her own crawl clips (crawl, crawlidle).
    private static final AzCommand<Empress> CRAWL = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Empress> CRAWL_HOLD = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.CRAWL_IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private final Empress empress;

    public EmpressAnimationDispatcher(Empress empress) {
        this.empress = empress;
    }

    public void idle() {
        IDLE.dispatchForEntity(empress);
    }

    public void run() {
        RUN.dispatchForEntity(empress);
    }

    public void sitOnOvipositor() {
        SIT_ON_OVIPOSITOR.dispatchForEntity(empress);
    }

    public void swim() {
        SWIM.dispatchForEntity(empress);
    }

    public void crawl() {
        CRAWL.dispatchForEntity(empress);
    }

    public void crawl(float speed) {
        // Must name the crawl clip, not swim: the animator calls this overload, not the static CRAWL command above.
        AzAlienAnimationUtil.singleWithSpeed(
            AzAlienAnimationUtil.BODY,
            EmpressAnimationRefs.CRAWL_ANIMATION_NAME,
            AzPlayBehaviors.LOOP,
            AzDispatchMode.PLAY_IF_NOT_PLAYING,
            speed
        ).dispatchForEntity(empress);
    }

    /** Crawl posture transitions - one-shots on the crawl edge; speed 2 on a leg-loss collapse. */
    public void crawlDrop(float speed) {
        AzCommand.<Empress>replay()
            .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.CRAWL_DROP_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(empress);
    }

    public void crawlRise() {
        AzCommand.<Empress>replay()
            .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.CRAWL_RISE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .build()
            .dispatchForEntity(empress);
    }

    public void crawlHold() {
        CRAWL_HOLD.dispatchForEntity(empress);
    }

    public void walk() {
        WALK.dispatchForEntity(empress);
    }

    private void playAttack(String clip, float speed) {
        AzCommand.<Empress>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(empress);
    }

    /** Mirrored: the side is decided here, once per swing, by the shared seeded helper. */
    public void backhandAttack() {
        backhandAttack(1.0F);
    }

    public void backhandAttack(float speed) {
        playAttack(
            MirroredAttackSide.useLeftArm(empress)
                ? EmpressAnimationRefs.BACKHAND_LEFT_ANIMATION_NAME
                : EmpressAnimationRefs.BACKHAND_RIGHT_ANIMATION_NAME,
            speed
        );
    }

    /** Mirrored. */
    public void swipeDownAttack() {
        swipeDownAttack(1.0F);
    }

    public void swipeDownAttack(float speed) {
        playAttack(
            MirroredAttackSide.useLeftArm(empress)
                ? EmpressAnimationRefs.SWIPEDOWN_LEFT_ANIMATION_NAME
                : EmpressAnimationRefs.SWIPEDOWN_RIGHT_ANIMATION_NAME,
            speed
        );
    }

    /**
     * Mirrored even though a tail has no sides: the art has both sweeps, so the side alternates on the same seeded
     * helper. It is never refused by a missing limb; losing the tail disables the attack entirely.
     */
    public void tailStrikeAttack() {
        tailStrikeAttack(1.0F);
    }

    public void tailStrikeAttack(float speed) {
        playAttack(
            MirroredAttackSide.useLeftArm(empress)
                ? EmpressAnimationRefs.TAILSTRIKE_LEFT_ANIMATION_NAME
                : EmpressAnimationRefs.TAILSTRIKE_RIGHT_ANIMATION_NAME,
            speed
        );
    }

    /** Mirrored crawling swipe - same side rule. */
    public void crawlAttack() {
        crawlAttack(1.0F);
    }

    public void crawlAttack(float speed) {
        playAttack(
            MirroredAttackSide.useLeftArm(empress)
                ? EmpressAnimationRefs.CRAWL_ATTACK_LEFT_ANIMATION_NAME
                : EmpressAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME,
            speed
        );
    }

    public void crawlBiteAttack() {
        crawlBiteAttack(1.0F);
    }

    public void crawlBiteAttack(float speed) {
        playAttack(EmpressAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME, speed);
    }

    public void biteAttack() {
        biteAttack(1.0F);
    }

    public void biteAttack(float speed) {
        playAttack(EmpressAnimationRefs.ATTACK_BITE_ANIMATION_NAME, speed);
    }

    public void headRamAttack() {
        headRamAttack(1.0F);
    }

    public void headRamAttack(float speed) {
        playAttack(EmpressAnimationRefs.ATTACK_HEADRAM_ANIMATION_NAME, speed);
    }

    public void screamAttack() {
        playAttack(EmpressAnimationRefs.SPECIAL_ATTACK_SCREAM_ANIMATION_NAME, 1.0F);
    }

    /** Bite in the water when one arm is gone or the swing is refused - see swimClawsAttack. */
    public void swimBiteAttack() {
        playAttack(EmpressAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME, 1.0F);
    }

    /** Both arms - one authored clip, not a mirrored pair. */
    public void swimClawsAttack() {
        playAttack(EmpressAnimationRefs.SWIM_ATTACK_CLAWS_ANIMATION_NAME, 1.0F);
    }

    /** The prelude: she settles onto the sack, or it has just been summoned under her. */
    public void sitOntoOvipositor() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.RIDE_EGGSACK_SIT_ANIMATION_NAME,
                AzPlayBehaviors.HOLD_ON_LAST_FRAME
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** Getting off, whether she chose to or was driven off. */
    public void getOffOvipositor() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.RIDE_EGGSACK_GETOFF_ANIMATION_NAME,
                AzPlayBehaviors.PLAY_ONCE
            )
            .build()
            .dispatchForEntity(empress);
    }

    public void idleTail() {
        AzCommand.<Empress>idempotent()
            .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.IDLE_TAIL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
            .build()
            .dispatchForEntity(empress);
    }

    /** One-shot: she plants and starts burrowing straight down. Holds on the last frame into the digging loop. */
    public void digDown() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.DIG_DOWN_ANIMATION_NAME,
                AzPlayBehaviors.HOLD_ON_LAST_FRAME
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** Looping vertical dig at the queen's speed (0.7). */
    public void digging() {
        AzAlienAnimationUtil.singleWithSpeed(
            AzAlienAnimationUtil.BODY,
            EmpressAnimationRefs.DIGGING_ANIMATION_NAME,
            AzPlayBehaviors.LOOP,
            AzDispatchMode.PLAY_IF_NOT_PLAYING,
            DIG_ANIMATION_SPEED
        ).dispatchForEntity(empress);
    }

    /** One-shot: she pulls up out of the dig and returns toward idle. */
    public void digUp() {
        AzCommand.<Empress>replay()
            .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.DIG_UP_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .build()
            .dispatchForEntity(empress);
    }

    /** One-shot: she raises her hands to begin a horizontal dig. */
    public void digStandStart() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.DIG_STAND_START_ANIMATION_NAME,
                AzPlayBehaviors.PLAY_ONCE
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** Looping horizontal dig. */
    public void standDigging() {
        AzAlienAnimationUtil.singleWithSpeed(
            AzAlienAnimationUtil.BODY,
            EmpressAnimationRefs.STAND_DIGGING_ANIMATION_NAME,
            AzPlayBehaviors.LOOP,
            AzDispatchMode.PLAY_IF_NOT_PLAYING,
            DIG_ANIMATION_SPEED
        ).dispatchForEntity(empress);
    }

    /** One-shot: she lowers her hands out of the horizontal dig. */
    public void digStandStop() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.DIG_STAND_STOP_ANIMATION_NAME,
                AzPlayBehaviors.PLAY_ONCE
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** One-shot: she goes down. Holds on the last frame into the incapacitated loop. */
    public void incapacitatedDrop() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.INCAPACITATED_DROP_ANIMATION_NAME,
                AzPlayBehaviors.HOLD_ON_LAST_FRAME
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** Looping sprawl while she is down and the finisher bar is up. */
    public void incapacitated() {
        INCAPACITATED.dispatchForEntity(empress);
    }

    /** Idempotent, like the queen's: the looping sprawl must not restart every tick she stays down. */
    private static final AzCommand<Empress> INCAPACITATED = AzCommand.<Empress>idempotent()
        .play(AzAlienAnimationUtil.BODY, EmpressAnimationRefs.INCAPACITATED_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    /** One-shot: she gets back up after being rescued or recovering. */
    public void incapacitatedRise() {
        AzCommand.<Empress>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                EmpressAnimationRefs.INCAPACITATED_RISE_ANIMATION_NAME,
                AzPlayBehaviors.PLAY_ONCE
            )
            .build()
            .dispatchForEntity(empress);
    }

    /** The queen's dig speed, shared so the two royals cannot drift apart. */
    private static final float DIG_ANIMATION_SPEED = 0.7F;
}
