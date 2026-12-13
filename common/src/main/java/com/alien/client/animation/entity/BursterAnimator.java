package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.burster.Burster;
import com.alien.common.gameplay.entity.living.alien.xenomorph.burster.BursterAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class BursterAnimator extends AzEntityAnimator<Burster> {

    private static final String NAME = "burster";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot - see runPassiveAnimations. */
    private boolean wasLunging;

    /** Ticks airborne before the jump clip plays. Raise it if bursters hop over every stair and slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /**
     * Clip names passed explicitly: the no-arg tracker hardcodes "molting" and "molt.enter", and a renamed clip would
     * silently bind-pose mid-molt. molt.enter plays forwards to cocoon and reversed to emerge; molt.loop holds between.
     */
    private final CocoonAnimationStateTracker<Burster> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        burster -> BursterAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        burster -> BursterAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    public BursterAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Burster> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Burster animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Burster> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs (quadruped profile: walls, ceilings and all fours on the ground); weight 0 unless
        // /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.QUADRUPED);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Burster animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);
        XenomorphPlantedLimbs.update(context(), animatable, XenomorphPlantedLimbs.Profile.QUADRUPED, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(Burster burster) {
        var dispatcher = burster.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The lunge clip is a replay command: dispatch it once on the rising edge. Re-sending it every tick restarts it
        // from frame 0, freezing the pose for the whole leap.
        if (burster.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = burster.attackType.get();
        var attackId = burster.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(burster, attackType);

                // Posture first: crawling uses the crawl clips or the body snaps upright; underwater has a bite-only
                // clip.
                if (burster.isUnderWater()) {
                    dispatcher.swimAttack();
                } else if (burster.isProne()) {
                    // Prone includes holding a wall or ceiling. Route by the crawl attack type; the server limits
                    // crawlers to those.
                    if (attackType == Burster.CRAWL_BITE)
                        dispatcher.crawlBiteAttack(speed);
                    else
                        dispatcher.crawlAttack(speed);
                } else if (attackType == Burster.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Burster.CLAW)
                    dispatcher.clawAttack(speed);
                else if (attackType == Burster.TAIL)
                    dispatcher.tailAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(burster, this)) {
            return;
        }

        var isCrawling = burster.getCrawlingManager().isCrawling();

        // Airborne is a time floor (AIRBORNE_TICKS_BEFORE_JUMP), and needs vertical motion too, not just !onGround:
        // flickering ground contact would otherwise play the held jump clip and block every gait clip below.
        var verticallyAirborne = Math.abs(burster.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!burster.onGround() && verticallyAirborne && !burster.isUnderWater() && !isCrawling) {
            airborneTicks += tickGate.step();

            // Fire once, when the count equals the floor; re-dispatching restarts the clip.
            if (tickGate.crossed(airborneTicks, AIRBORNE_TICKS_BEFORE_JUMP)) {
                dispatcher.jump();
                jumpPlayed = true;
                return;
            }

            if (jumpPlayed) {
                return; // holding the last frame of the jump until the ground comes back
            }
        } else {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    burster,
                    BursterAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMoving = burster.isMovingHorizontally.get() && burster.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !burster.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (burster.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMoving) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(burster));
            } else if (burster.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), burster, XenomorphPlantedLimbs.Profile.QUADRUPED, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), burster, XenomorphPlantedLimbs.Profile.QUADRUPED, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Burster burster, AttackType attackType) {
        String animationName;

        // The mirrored pair are the same length, so the right clip stands in for both when measuring.
        if (attackType == Burster.BITE)
            animationName = BursterAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Burster.CLAW)
            animationName = BursterAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Burster.TAIL)
            animationName = BursterAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = burster.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(burster, animationName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
