package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.predalien.Predalien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.predalien.PredalienAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class PredalienAnimator extends AzEntityAnimator<Predalien> {

    private static final String NAME = "predalien";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot; see runPassiveAnimations. */
    private boolean wasLunging;

    /**
     * Ticks airborne before the jump clip plays (same 3-tick floor as the other castes). Raise it if they hop over
     * slabs.
     */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks = 0;

    private boolean jumpPlayed = false;

    private final CocoonAnimationStateTracker<Predalien> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        predalien -> PredalienAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        predalien -> PredalienAnimationRefs.MOLT_EMERGE_ANIMATION_NAME,
        predalien -> PredalienAnimationRefs.MOLT_ENTER_ANIMATION_NAME
    );

    public PredalienAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Predalien> animationTrackContainer) {
        // Single track. Rebuilt from per-body-part clips onto whole-body ones, so the seven-track limb rig is gone.
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Predalien animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Predalien> modifiers) {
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
    public void setCustomAnimations(Predalien animatable, float partialTicks) {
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

    private void runPassiveAnimations(Predalien predalien) {
        var dispatcher = predalien.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // Pounce owns the body for its duration. The lunge is a one-shot replay(): dispatching it every tick restarts
        // it from frame 0 and freezes the body, so edge-detect the flip and let the clip run.
        if (predalien.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = predalien.attackType.get();
        var attackId = predalien.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(predalien, attackType);

                // Prone, the bite has its own clip rather than borrowing the standing one.
                if (attackType == Predalien.CRAWL_BITE) {
                    dispatcher.crawlBiteAttack(speed);
                } else if (attackType == Predalien.BITE) {
                    dispatcher.biteAttack(speed);
                } else if (attackType == Predalien.CLAW) {
                    dispatcher.rightClawAttack(speed);
                } else if (attackType == Predalien.TAIL) {
                    dispatcher.tailAttack(speed);
                } else if (attackType == Predalien.BACKHAND) {
                    dispatcher.backhandAttack(speed);
                } else if (attackType == Predalien.CRAWL_CLAW) {
                    dispatcher.crawlAttack(speed);
                }

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(predalien, this)) {
            return;
        }

        // Airborne, ahead of every gait. Jump fires once when the floor is crossed and holds; land only plays if a jump
        // did. Needs vertical motion too, not just !onGround, or flickering ground contact locks the mob in the jump
        // pose.
        // Swimming and crawling never count as airborne: a swimming xeno is never onGround and dives fast enough to
        // pass the vertical test, which would hold the jump frame over the swim clip.
        if (
            predalien.onGround()
                || Math.abs(predalien.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON
                || predalien.isUnderWater()
                || predalien.getCrawlingManager().isCrawling()
        ) {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    predalien,
                    PredalienAnimationRefs.LAND_ANIMATION_NAME,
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
        var isMovingOnGround = predalien.isMovingHorizontally.get() && predalien.onGround();
        var isCrawling = predalien.getCrawlingManager().isCrawling();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !predalien.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (predalien.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(predalien));
            } else if (predalien.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Predalien predalien, AttackType attackType) {
        String animationName;

        if (attackType == Predalien.BITE) {
            animationName = PredalienAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        } else if (attackType == Predalien.CLAW) {
            // Mirrored pair, same length - the right clip stands in for both.
            animationName = PredalienAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        } else if (attackType == Predalien.TAIL) {
            animationName = PredalienAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        } else if (attackType == Predalien.BACKHAND) {
            // Mirrored pair, same length - the right clip stands in for both.
            animationName = PredalienAnimationRefs.ATTACK_BACKHAND_RIGHT_ANIMATION_NAME;
        } else if (attackType == Predalien.CRAWL_CLAW) {
            animationName = PredalienAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        } else if (attackType == Predalien.CRAWL_BITE) {
            animationName = PredalienAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
        } else {
            animationName = null;
        }

        var durationInTicks = predalien.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(predalien, animationName);

        // A missing clip must never NPE the render thread; see DroneAnimator.calculateAttackSpeed.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
