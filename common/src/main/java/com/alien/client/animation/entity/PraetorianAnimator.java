package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian;
import com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.PraetorianAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class PraetorianAnimator extends AzEntityAnimator<Praetorian> {

    private static final String NAME = "praetorian";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Ticks airborne before the jump clip plays, as on every converted caste. Raise it if they hop over every slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks = 0;

    private boolean jumpPlayed = false;

    /**
     * Both molt halves are authored (enter, loop and emerge), so this uses the three-selector constructor and nothing
     * is reversed. The two-selector forms would replace one real clip with a reversal of the other.
     */
    private final CocoonAnimationStateTracker<Praetorian> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        praetorian -> PraetorianAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        praetorian -> PraetorianAnimationRefs.MOLT_EMERGE_ANIMATION_NAME,
        praetorian -> PraetorianAnimationRefs.MOLT_ENTER_ANIMATION_NAME
    );

    public PraetorianAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Praetorian> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Praetorian animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Praetorian> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.LARGE);
        // Procedural limbs with the drone's settings (hands and feet on walls and ceilings, feet walking); weight 0
        // unless /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.PRAETORIAN);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Praetorian animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);
        XenomorphPlantedLimbs.update(context(), animatable, XenomorphPlantedLimbs.Profile.PRAETORIAN, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(Praetorian praetorian) {
        var dispatcher = praetorian.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        var attackType = praetorian.attackType.get();
        var attackId = praetorian.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(praetorian, attackType);

                if (attackType == Praetorian.BITE) {
                    dispatcher.biteAttack(speed);
                } else if (attackType == Praetorian.CLAW) {
                    dispatcher.rightClawAttack(speed);
                } else if (attackType == Praetorian.TAIL) {
                    dispatcher.tailAttack(speed);
                } else if (attackType == Praetorian.BACKHAND) {
                    dispatcher.backhandAttack(speed);
                } else if (attackType == Praetorian.CRAWL_CLAW) {
                    dispatcher.crawlAttack(speed);
                } else if (attackType == Praetorian.CRAWL_BITE) {
                    dispatcher.crawlBiteAttack(speed);
                }

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one: the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(praetorian, this)) {
            return;
        }

        // Airborne, ahead of every gait. Jump fires once when the tick floor is crossed and holds; land only plays
        // after a jump, so a one-tick stumble produces neither. Vertical motion is required, not just !onGround: a mob
        // whose ground contact flickers on uneven floors would otherwise freeze in the held jump pose while it walks.
        // Swimming and crawling never count as airborne: a swimming xeno is never onGround and dives fast enough to
        // pass the vertical test, which would hold the jump frame over the swim clip.
        if (
            praetorian.onGround()
                || Math.abs(praetorian.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON
                || praetorian.isUnderWater()
                || praetorian.getCrawlingManager().isCrawling()
        ) {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    praetorian,
                    PraetorianAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
            }
            airborneTicks = 0;
        } else {
            airborneTicks += tickGate.step();

            if (tickGate.crossed(airborneTicks, AIRBORNE_TICKS_BEFORE_JUMP)) {
                dispatcher.jump();
                jumpPlayed = true;
            }

            if (jumpPlayed) {
                return;
            }
        }
        var isMovingOnGround = praetorian.isMovingHorizontally.get() && praetorian.onGround();
        var isCrawling = praetorian.getCrawlingManager().isCrawling();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !praetorian.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (praetorian.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(praetorian));
            } else if (praetorian.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), praetorian, XenomorphPlantedLimbs.Profile.PRAETORIAN, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), praetorian, XenomorphPlantedLimbs.Profile.PRAETORIAN, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Praetorian praetorian, AttackType attackType) {
        String animationName;

        if (attackType == Praetorian.BITE) {
            animationName = PraetorianAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        } else if (attackType == Praetorian.CLAW) {
            // The mirrored pair are the same length, so the right clip stands in for both; which arm swings is
            // decided at dispatch, not here.
            animationName = PraetorianAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        } else if (attackType == Praetorian.TAIL) {
            animationName = PraetorianAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        } else if (attackType == Praetorian.BACKHAND) {
            // Mirrored pair, same length - the right clip stands in for both.
            animationName = PraetorianAnimationRefs.ATTACK_BACKHAND_RIGHT_ANIMATION_NAME;
        } else if (attackType == Praetorian.CRAWL_CLAW) {
            animationName = PraetorianAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        } else if (attackType == Praetorian.CRAWL_BITE) {
            animationName = PraetorianAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
        } else {
            animationName = null;
        }

        var durationInTicks = praetorian.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(praetorian, animationName);

        // A missing clip must never NPE the render thread; see DroneAnimator.calculateAttackSpeed.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
