package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.Chrysalis;
import com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.ChrysalisAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class ChrysalisAnimator extends AzEntityAnimator<Chrysalis> {

    private static final String NAME = "chrysalis";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    private boolean wasRolling = false;

    private int rollAnimationTicks = 0;

    /**
     * Clip names passed explicitly: the no-arg tracker hardcodes "molting", which this art does not have. The chrysalis
     * ships an enter and a loop but no emerge, so the tracker reverses the enter to emerge.
     */
    private final CocoonAnimationStateTracker<Chrysalis> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        chrysalis -> ChrysalisAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        chrysalis -> ChrysalisAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    /** Ticks airborne before the jump clip plays. Raise it if they hop over every stair and slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /** Edge detection for the BLOCKING crawl transitions - null until the first posture is observed. */
    private Boolean previousCrawling;

    /** Edge detection for the defence stance - start on the way in, end on the way out, nothing in between. */
    private boolean wasDefending;

    public ChrysalisAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Chrysalis> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Chrysalis animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Chrysalis> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.LARGE);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Chrysalis animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(Chrysalis chrysalis) {
        var dispatcher = chrysalis.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The defensive curl outranks everything below: nothing animates over it. defense.start is dispatched once and
        // holds its last frame (there is no loop); defense.end plays once on the way out.
        if (chrysalis.isDefending.get()) {
            if (!wasDefending) {
                dispatcher.defenseStart();
                wasDefending = true;
            }
            return;
        }

        if (wasDefending) {
            dispatcher.defenseEnd();
            oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                this,
                chrysalis,
                ChrysalisAnimationRefs.DEFENSE_END_ANIMATION_NAME,
                1.0F
            );
            wasDefending = false;
            return;
        }

        if (chrysalis.isRolling.get()) {
            if (!wasRolling) {
                dispatcher.rollStart();
                rollAnimationTicks = 0;
                wasRolling = true;
            } else if (rollAnimationTicks > 10) {
                dispatcher.rollLoop();
            }
            rollAnimationTicks += tickGate.step();
            return;
        }

        if (wasRolling) {
            if (chrysalis.rollWasSmashed.get()) {
                var speed = calculateStunSpeed(chrysalis);
                dispatcher.rollSmashed(speed);
            } else {
                dispatcher.rollStop();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    chrysalis,
                    ChrysalisAnimationRefs.ROLL_STOP_ANIMATION_NAME,
                    1.0F
                );
            }
            wasRolling = false;
            rollAnimationTicks = 0;
            return;
        }

        if (chrysalis.isStunned.get()) {
            return;
        }

        var attackType = chrysalis.attackType.get();
        var attackId = chrysalis.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(chrysalis, attackType);

                // Posture first: underwater has a bite-only clip; crawling uses the crawl clips or the body snaps
                // upright.
                if (chrysalis.isUnderWater())
                    dispatcher.swimAttack();
                // Prone includes holding a wall or ceiling: a climbing chrysalis swipes with its crawl clips.
                else if (chrysalis.isProne()) {
                    if (attackType == Chrysalis.BITE)
                        dispatcher.crawlBiteAttack(
                            crawlClipSpeed(chrysalis, ChrysalisAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME)
                        );
                    else
                        dispatcher.crawlAttack(
                            crawlClipSpeed(chrysalis, ChrysalisAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME)
                        );
                } else if (attackType == Chrysalis.CHARGE)
                    dispatcher.chargeAttack(speed);
                else if (attackType == Chrysalis.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Chrysalis.CLAW)
                    dispatcher.rightClawAttack(speed);
                else if (attackType == Chrysalis.TAIL)
                    dispatcher.tailAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(chrysalis, this)) {
            return;
        }

        var isCrawling = chrysalis.getCrawlingManager().isCrawling();

        // Crawl transitions are blocking: dispatched once on the flip and left to finish. A lost leg plays the drop
        // faster.
        if (previousCrawling == null) {
            previousCrawling = isCrawling;
        } else if (previousCrawling != isCrawling) {
            previousCrawling = isCrawling;

            if (isCrawling) {
                var dropSpeed = chrysalis.getCrawlingManager().isLegForcedCrawl() ? 2.0F : 1.0F;
                dispatcher.crawlDrop(dropSpeed);
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    chrysalis,
                    ChrysalisAnimationRefs.CRAWL_DROP_ANIMATION_NAME,
                    dropSpeed
                );
            } else {
                dispatcher.crawlRise();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    chrysalis,
                    ChrysalisAnimationRefs.CRAWL_RISE_ANIMATION_NAME,
                    1.0F
                );
            }
            return;
        }

        // Airborne is a time floor (AIRBORNE_TICKS_BEFORE_JUMP), not while rolling (the roll drives itself). Needs
        // vertical motion too: flickering ground contact would otherwise play the held jump clip and block every gait
        // clip below.
        var verticallyAirborne = Math.abs(chrysalis.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!chrysalis.onGround() && verticallyAirborne && !chrysalis.isUnderWater() && !isCrawling) {
            airborneTicks += tickGate.step();

            // Fire once, when the count equals the floor; re-dispatching restarts the clip.
            if (tickGate.crossed(airborneTicks, AIRBORNE_TICKS_BEFORE_JUMP)) {
                dispatcher.jump();
                jumpPlayed = true;
                return;
            }

            if (jumpPlayed) {
                return; // holding the last frame until the ground comes back
            }
        } else {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    chrysalis,
                    ChrysalisAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMovingOnGround = chrysalis.isMovingHorizontally.get() && chrysalis.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !chrysalis.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (chrysalis.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(chrysalis));
            } else if (chrysalis.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateStunSpeed(Chrysalis chrysalis) {
        var durationInTicks = chrysalis.stunDurationTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(chrysalis, ChrysalisAnimationRefs.ROLL_SMASHED_ANIMATION_NAME);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    /**
     * Speed that stretches a crawl clip over the attack's synced length. Prone swings play the crawl clip, whose length
     * differs from the standing clip the attack was timed against; measured wrong, the clip ends early and the body
     * sags towards its bind pose for the rest of the swing.
     */
    private float crawlClipSpeed(Chrysalis chrysalis, String clipName) {
        var durationInTicks = chrysalis.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(chrysalis, clipName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private float calculateAttackSpeed(Chrysalis chrysalis, AttackType attackType) {
        String animationName;

        if (attackType == Chrysalis.CHARGE)
            animationName = ChrysalisAnimationRefs.ATTACK_CHARGE_ANIMATION_NAME;
        else if (attackType == Chrysalis.BITE)
            animationName = ChrysalisAnimationRefs.ATTACKBITE_ANIMATION_NAME;
        else if (attackType == Chrysalis.CLAW)
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            animationName = ChrysalisAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Chrysalis.TAIL)
            animationName = ChrysalisAnimationRefs.ATTACKTAIL_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = chrysalis.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(chrysalis, animationName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
