package com.alien.common.gameplay.entity.living.alien.xenomorph.carrier;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;
import com.blib.api.client.animation.v1.command.policy.AzDispatchMode;

public class CarrierAnimationDispatcher {

    private static final AzCommand<Carrier> IDLE = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Carrier> WALK = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.WALK_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Carrier> CRAWL = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.CRAWL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    /** The real crawl idle loop, not the gait frozen on its last frame. */
    private static final AzCommand<Carrier> CRAWL_HOLD = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.CRAWL_IDLE_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Carrier> CRAWL_ATTACK_BITE = AzCommand.<Carrier>replay()
        .play(
            AzAlienAnimationUtil.BODY,
            CarrierAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME,
            AzPlayBehaviors.PLAY_ONCE
        )
        .build();

    /** Holds on its last frame so the body stays collapsed for the rest of the death window. */
    private static final AzCommand<Carrier> COLLAPSE_STANDING = AzCommand.<Carrier>replay()
        .play(
            AzAlienAnimationUtil.BODY,
            CarrierAnimationRefs.COLLAPSE_TRIGGER_STANDING_ANIMATION_NAME,
            AzPlayBehaviors.HOLD_ON_LAST_FRAME
        )
        .build();

    private static final AzCommand<Carrier> COLLAPSE_CRAWLING = AzCommand.<Carrier>replay()
        .play(
            AzAlienAnimationUtil.BODY,
            CarrierAnimationRefs.COLLAPSE_TRIGGER_CRAWLING_ANIMATION_NAME,
            AzPlayBehaviors.HOLD_ON_LAST_FRAME
        )
        .build();

    /** Holds on its last frame until the carrier is back on the ground. */
    private static final AzCommand<Carrier> JUMP = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.JUMP_ANIMATION_NAME, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<Carrier> LAND = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.LAND_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Carrier> RUN = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.RUN_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Carrier> SWIM = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.SWIM_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Carrier> ATTACKBITE = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.ATTACKBITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Carrier> ATTACKTAIL = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.ATTACKTAIL_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Carrier> SCREAM_ATTACK = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.SPECIAL_ATTACK_SCREAM_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Carrier> HOLD_START = AzCommand.<Carrier>replay()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.SPECIAL_ATTACK_HOLD_START_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Carrier> HOLD_WAITING = AzCommand.<Carrier>idempotent()
        .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.HOLD_WAITING_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private final Carrier carrier;

    public CarrierAnimationDispatcher(Carrier carrier) {
        this.carrier = carrier;
    }

    public void idle() {
        IDLE.dispatchForEntity(carrier);
    }

    public void walk() {
        WALK.dispatchForEntity(carrier);
    }

    public void crawl() {
        CRAWL.dispatchForEntity(carrier);
    }

    public void crawl(float speed) {
        // The animator calls this overload, not the static CRAWL command, so the clip name here is what plays.
        AzAlienAnimationUtil.singleWithSpeed(
            AzAlienAnimationUtil.BODY,
            CarrierAnimationRefs.CRAWL_ANIMATION_NAME,
            AzPlayBehaviors.LOOP,
            AzDispatchMode.PLAY_IF_NOT_PLAYING,
            speed
        ).dispatchForEntity(carrier);
    }

    public void crawlHold() {
        CRAWL_HOLD.dispatchForEntity(carrier);
    }

    public void run() {
        RUN.dispatchForEntity(carrier);
    }

    public void swim() {
        SWIM.dispatchForEntity(carrier);
    }

    /** Mirrored: the side is decided here, once per swing, by the shared seeded helper. */
    public void clawAttack() {
        clawAttack(1.0F);
    }

    public void clawAttack(float speed) {
        var clip = MirroredAttackSide.useLeftArm(carrier)
            ? CarrierAnimationRefs.ATTACK_CLAW_LEFT_ANIMATION_NAME
            : CarrierAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;

        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(carrier);
    }

    /** Crawling claw swing, same side rule. */
    public void crawlAttack() {
        crawlAttack(1.0F);
    }

    public void crawlAttack(float speed) {
        var clip = MirroredAttackSide.useLeftArm(carrier)
            ? CarrierAnimationRefs.CRAWL_ATTACK_LEFT_ANIMATION_NAME
            : CarrierAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;

        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(carrier);
    }

    public void crawlBiteAttack() {
        CRAWL_ATTACK_BITE.dispatchForEntity(carrier);
    }

    /** Mirrored in the water too; the carrier is not bite-only there. */
    public void swimAttack() {
        var clip = MirroredAttackSide.useLeftArm(carrier)
            ? CarrierAnimationRefs.SWIM_ATTACK_LEFT_ANIMATION_NAME
            : CarrierAnimationRefs.SWIM_ATTACK_RIGHT_ANIMATION_NAME;

        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .build()
            .dispatchForEntity(carrier);
    }

    /**
     * The death collapse, as its facehuggers scatter.
     *
     * @param crawling which posture it died in, decided once by the caller
     */
    public void collapse(boolean crawling) {
        (crawling ? COLLAPSE_CRAWLING : COLLAPSE_STANDING).dispatchForEntity(carrier);
    }

    public void jump() {
        JUMP.dispatchForEntity(carrier);
    }

    public void land() {
        LAND.dispatchForEntity(carrier);
    }

    /** Dropping into the crawl. Blocking and speed-scaled: losing a leg plays the same clip faster. */
    public void crawlDrop(float speed) {
        AzAlienAnimationUtil.singleWithSpeed(
            AzAlienAnimationUtil.BODY,
            CarrierAnimationRefs.CRAWL_DROP_ANIMATION_NAME,
            AzPlayBehaviors.PLAY_ONCE,
            AzDispatchMode.REPLAY,
            speed
        ).dispatchForEntity(carrier);
    }

    public void crawlRise() {
        AzCommand.<Carrier>replay()
            .play(
                AzAlienAnimationUtil.BODY,
                CarrierAnimationRefs.CRAWL_RISE_ANIMATION_NAME,
                AzPlayBehaviors.PLAY_ONCE
            )
            .build()
            .dispatchForEntity(carrier);
    }

    public void biteAttack() {
        ATTACKBITE.dispatchForEntity(carrier);
    }

    public void biteAttack(float speed) {
        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.ATTACKBITE_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(carrier);
    }

    public void tailAttack() {
        ATTACKTAIL.dispatchForEntity(carrier);
    }

    public void tailAttack(float speed) {
        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, CarrierAnimationRefs.ATTACKTAIL_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
            .setSpeed(AzAlienAnimationUtil.BODY, speed)
            .build()
            .dispatchForEntity(carrier);
    }

    /**
     * Mirrored: it throws a facehugger with an arm, so it follows the claw's limb rule (lose the left arm and it throws
     * right). No other caste has a sided special attack.
     */
    public void throwAttack() {
        var clip = MirroredAttackSide.useLeftArm(carrier)
            ? CarrierAnimationRefs.SPECIAL_ATTACK_THROW_LEFT_ANIMATION_NAME
            : CarrierAnimationRefs.SPECIAL_ATTACK_THROW_RIGHT_ANIMATION_NAME;

        AzCommand.<Carrier>replay()
            .play(AzAlienAnimationUtil.BODY, clip, AzPlayBehaviors.PLAY_ONCE)
            .build()
            .dispatchForEntity(carrier);
    }

    public void screamAttack() {
        SCREAM_ATTACK.dispatchForEntity(carrier);
    }

    public void holdStart() {
        HOLD_START.dispatchForEntity(carrier);
    }

    public void holdWaiting() {
        HOLD_WAITING.dispatchForEntity(carrier);
    }
}
