package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.Ravager;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.RavagerAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.RavagerSpecialCleaveAttack;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class RavagerAnimator extends AzEntityAnimator<Ravager> {

    private static final String NAME = "ravager";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /**
     * Crawl-edge tracker for the posture transitions. Null until first observed so a mid-crawl load doesn't replay a
     * drop.
     */
    private Boolean previousCrawling;

    /** Ticks the current crawl transition one-shot still owns the track. */
    private int crawlOneShotHoldTicks;

    /**
     * Clip names come from the Refs (the art has no "molting" loop). Emerge-oriented: the ravager is only a molt
     * destination, so it has {@code molt.emerge} and no enter; the tracker reverses the emerge to cocoon in.
     */
    private final CocoonAnimationStateTracker<Ravager> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        ravager -> RavagerAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        ravager -> RavagerAnimationRefs.MOLT_EMERGE_ANIMATION_NAME
    );

    /** Ticks airborne before the jump clip plays. Raise it if they hop over every stair and slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    public RavagerAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Ravager> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Ravager animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Ravager> modifiers) {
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
    public void setCustomAnimations(Ravager animatable, float partialTicks) {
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

    private void runPassiveAnimations(Ravager ravager) {
        var dispatcher = ravager.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // Crawl posture one-shots, edge-driven off the synced crawl flag; a leg-loss collapse plays the drop at double
        // speed with half the hold. Runs before attacks so a posture change pre-empts a swing.
        if (crawlOneShotHoldTicks > 0) {
            crawlOneShotHoldTicks -= tickGate.step();
            return;
        }
        boolean crawlingNow = ravager.getCrawlingManager().isCrawling();
        if (previousCrawling == null) {
            previousCrawling = crawlingNow;
        } else if (crawlingNow != previousCrawling) {
            previousCrawling = crawlingNow;
            if (crawlingNow) {
                var collapse = ravager.getCrawlingManager().isLegForcedCrawl();
                dispatcher.crawlDown(collapse ? 2.0F : 1.0F);
                crawlOneShotHoldTicks = collapse
                    ? Math.max(1, RavagerAnimationRefs.CRAWL_DOWN_TICKS / 2)
                    : RavagerAnimationRefs.CRAWL_DOWN_TICKS;
            } else {
                dispatcher.crawlUp();
                crawlOneShotHoldTicks = RavagerAnimationRefs.CRAWL_UP_TICKS;
            }
            return;
        }

        var attackType = ravager.attackType.get();
        var attackId = ravager.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(ravager, attackType);

                // Prone (including on a wall), the bite uses crawl.bite.
                if (attackType == Ravager.BITE && ravager.isProne())
                    dispatcher.crawlBiteAttack(crawlClipSpeed(ravager, RavagerAnimationRefs.CRAWL_BITE_ANIMATION_NAME));
                else if (attackType == Ravager.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Ravager.CLAW)
                    dispatcher.rightClawAttack(speed);
                else if (attackType == Ravager.CLAW_DOUBLE)
                    dispatcher.doubleClawAttack(speed);
                else if (attackType == Ravager.TAIL)
                    dispatcher.tailAttack(speed);
                else if (attackType == Ravager.SWIM_ATTACK)
                    dispatcher.swimAttack(speed);
                else if (attackType == Ravager.CRAWL_ATTACK)
                    dispatcher.crawlAttack(speed);
                else if (attackType == RavagerSpecialCleaveAttack.WINDUP)
                    dispatcher.specialCleaveWarmup(calculateWindupAnimationSpeed(ravager));
                else if (attackType == RavagerSpecialCleaveAttack.ATTACK)
                    dispatcher.specialCleaveActivate(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(ravager, this)) {
            return;
        }

        var isCrawling = ravager.getCrawlingManager().isCrawling();

        // Airborne needs vertical motion, not just !onGround: flickering ground contact would otherwise play the held
        // jump clip and block every gait clip below.
        if (
            !ravager.onGround()
                && Math.abs(ravager.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON
                && !ravager.isUnderWater()
                && !isCrawling
        ) {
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
                    ravager,
                    RavagerAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMovingOnGround = ravager.isMovingHorizontally.get() && ravager.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !ravager.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (ravager.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(ravager));
            } else if (ravager.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    /**
     * Speed that stretches a crawl clip over the attack's synced length. Prone swings play the crawl clip, whose length
     * differs from the standing clip the attack was timed against; measured wrong, the clip ends early and the body
     * sags towards its bind pose for the rest of the swing.
     */
    private float crawlClipSpeed(Ravager ravager, String clipName) {
        var durationInTicks = ravager.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(ravager, clipName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private float calculateAttackSpeed(Ravager ravager, AttackType attackType) {
        String animationName = null;

        if (attackType == Ravager.BITE)
            animationName = RavagerAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Ravager.CLAW)
            animationName = // Mirrored pair, same length - the right clip stands in for both when measuring.
                RavagerAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Ravager.CLAW_DOUBLE)
            animationName = RavagerAnimationRefs.ATTACK_CLAW_DOUBLE_ANIMATION_NAME;
        else if (attackType == Ravager.TAIL)
            animationName = RavagerAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        else if (attackType == Ravager.SWIM_ATTACK)
            animationName = RavagerAnimationRefs.SWIM_ATTACK_ANIMATION_NAME;
        else if (attackType == Ravager.CRAWL_ATTACK)
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            animationName = RavagerAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        else if (attackType == RavagerSpecialCleaveAttack.WINDUP)
            animationName = RavagerAnimationRefs.SPECIAL_ATTACK_WARMUP_ANIMATION_NAME;
        else if (attackType == RavagerSpecialCleaveAttack.ATTACK)
            animationName = RavagerAnimationRefs.SPECIAL_ATTACK_ACTIVATE_ANIMATION_NAME;

        var durationInTicks = ravager.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(ravager, animationName);

        // A missing clip must never NPE the render thread: the loader drops a whole clip when one Molang expression
        // fails to parse.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private float calculateWindupAnimationSpeed(Ravager ravager) {
        var animation = getAnimation(ravager, RavagerAnimationRefs.SPECIAL_ATTACK_WARMUP_ANIMATION_NAME);

        // Same guard as above: a missing clip must not crash the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / RavagerSpecialCleaveAttack.WINDUP.defaultDurationInTicks());
    }
}
