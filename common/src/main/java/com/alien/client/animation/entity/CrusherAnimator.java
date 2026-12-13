package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.CrusherAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.CrusherChargeAttack;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class CrusherAnimator extends AzEntityAnimator<Crusher> {

    private static final String NAME = "crusher";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /**
     * All three molt clips are authored, so the three-selector form is used and nothing is reversed. The no-arg tracker
     * hardcodes "molting", which this art does not contain.
     */
    private final CocoonAnimationStateTracker<Crusher> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        crusher -> CrusherAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        crusher -> CrusherAnimationRefs.MOLT_EMERGE_ANIMATION_NAME,
        crusher -> CrusherAnimationRefs.MOLT_ENTER_ANIMATION_NAME
    );

    /** Ticks airborne before the jump clip plays. Raise it if crushers hop over every stair and slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /** Edge detection for the blocking crawl transitions; null until the first posture is seen. */
    private Boolean previousCrawling;

    public CrusherAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Crusher> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Crusher animatable) {
        return ANIMATION;
    }

    /** BLib pose system - spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Crusher> modifiers) {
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
    public void setCustomAnimations(Crusher animatable, float partialTicks) {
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

    private void runPassiveAnimations(Crusher crusher) {
        var dispatcher = crusher.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        var attackType = crusher.attackType.get();
        var attackId = crusher.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackType == CrusherChargeAttack.ATTACK) {
                // Its own clip, not the run gait.
                dispatcher.charge();
                return;
            }

            if (attackType == CrusherChargeAttack.BACKUP) {
                dispatcher.walk();
                return;
            }

            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(crusher, attackType);

                if (attackType == CrusherChargeAttack.WINDUP)
                    dispatcher.lunge();
                // Underwater it has a bite-only attack clip, like every other caste.
                else if (crusher.isUnderWater())
                    dispatcher.swimAttack();
                // Prone (crawling or holding a wall) it swipes with its crawl clips, or the body snaps upright for the
                // swing.
                // The charge windup is exempt above.
                else if (crusher.isProne() && attackType == Crusher.BITE)
                    dispatcher.crawlBiteAttack(
                        crawlClipSpeed(crusher, CrusherAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME)
                    );
                else if (crusher.isProne())
                    dispatcher.crawlAttack(
                        crawlClipSpeed(crusher, CrusherAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME)
                    );
                else if (attackType == Crusher.HEADBUTT)
                    dispatcher.headbuttAttack(speed);
                else if (attackType == Crusher.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Crusher.TAIL)
                    dispatcher.tailAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one: the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(crusher, this)) {
            return;
        }

        var isCrawling = crusher.getCrawlingManager().isCrawling();

        // Crawl transitions: crawl.drop and crawl.rise are blocking, dispatched once on the flip and allowed to finish.
        // A lost leg plays the same drop clip at double speed, as the ravager does.
        if (previousCrawling == null) {
            previousCrawling = isCrawling;
        } else if (previousCrawling != isCrawling) {
            previousCrawling = isCrawling;

            if (isCrawling) {
                var dropSpeed = crusher.getCrawlingManager().isLegForcedCrawl() ? 2.0F : 1.0F;
                dispatcher.crawlDrop(dropSpeed);
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    crusher,
                    CrusherAnimationRefs.CRAWL_DROP_ANIMATION_NAME,
                    dropSpeed
                );
            } else {
                dispatcher.crawlRise();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    crusher,
                    CrusherAnimationRefs.CRAWL_RISE_ANIMATION_NAME,
                    1.0F
                );
            }
            return;
        }

        // Airborne needs a time floor (AIRBORNE_TICKS_BEFORE_JUMP) and real vertical motion, not just !onGround: a mob
        // whose ground contact flickers on uneven floor would otherwise hold the jump's last frame and slide along
        // frozen.
        var verticallyAirborne = Math.abs(crusher.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!crusher.onGround() && verticallyAirborne && !crusher.isUnderWater() && !isCrawling) {
            airborneTicks += tickGate.step();

            // Fire once, on the tick the count equals the floor; re-dispatching restarts the clip and freezes it.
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
                    crusher,
                    CrusherAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMovingOnGround = crusher.isMovingHorizontally.get() && crusher.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !crusher.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (crusher.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(crusher));
            } else if (crusher.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlIdle : dispatcher::idle;
        }

        animFunction.run();

        // Client-side track diagnostic: inert unless this exact entity is being watched.
        com.alien.client.animation.ClientTrackDiag.record(
            crusher,
            this,
            AzAlienAnimationUtil.BODY.name(),
            isMovingOnGround ? (isCrawling ? "CRAWL" : "WALK/RUN") : (isCrawling ? "CRAWL_IDLE" : "IDLE")
        );
    }

    /**
     * Speed that stretches a crawl clip over the attack's synced length. Prone swings play the crawl clip, whose length
     * differs from the standing clip the attack was timed against; measured wrong, the clip ends early and the body
     * sags towards its bind pose for the rest of the swing.
     */
    private float crawlClipSpeed(Crusher crusher, String clipName) {
        var durationInTicks = crusher.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(crusher, clipName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private float calculateAttackSpeed(Crusher crusher, AttackType attackType) {
        String animationName;

        if (attackType == Crusher.BITE)
            animationName = CrusherAnimationRefs.BITE_ATTACK_ANIMATION_NAME;
        else if (attackType == Crusher.HEADBUTT)
            animationName = CrusherAnimationRefs.ATTACK_HEADBUTT_ANIMATION_NAME;
        else if (attackType == Crusher.TAIL)
            animationName = CrusherAnimationRefs.TAIL_ATTACK_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = crusher.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(crusher, animationName);

        // A missing clip must never NPE the render thread - see DroneAnimator.calculateAttackSpeed.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
