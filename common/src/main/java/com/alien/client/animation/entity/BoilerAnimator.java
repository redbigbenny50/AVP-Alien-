package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.boiler.Boiler;
import com.alien.common.gameplay.entity.living.alien.xenomorph.boiler.BoilerAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class BoilerAnimator extends AzEntityAnimator<Boiler> {

    private static final String NAME = "boiler";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    /** Ticks airborne before the jump clip plays. Raise it if boilers hop over every stair and slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /**
     * Explicit selectors: the default tracker asks for a {@code molting} clip the boiler art doesn't have. The loop is
     * {@code molt.loop}; both transitions use {@code molt.enter}: forwards to cocoon, reversed to emerge.
     */
    private final CocoonAnimationStateTracker<Boiler> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        boiler -> BoilerAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        boiler -> BoilerAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    public BoilerAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Boiler> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, BoilerAnimationRefs.FULL_BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Boiler animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Boiler> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs with the boiler profile (walking legs only, boilers never climb); weight 0 unless
        // /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.BOILER);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Boiler animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip (attacking, netted, etc.).
        AzAlienTailPhysics.update(context(), animatable, posedByClip);
        XenomorphPlantedLimbs.update(context(), animatable, XenomorphPlantedLimbs.Profile.BOILER, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(Boiler boiler) {
        var dispatcher = boiler.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }
        var isCrawling = boiler.getCrawlingManager().isCrawling();

        // Airborne needs real vertical motion, not just !onGround: ground contact flickers on uneven floors, and a
        // false jump would hold its last frame and block every gait clip below, freezing the pose mid-walk.
        var verticallyAirborne = Math.abs(boiler.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!boiler.onGround() && verticallyAirborne && !boiler.isUnderWater() && !isCrawling) {
            airborneTicks += tickGate.step();

            // Fire once, on the tick the count reaches the floor; re-dispatching restarts the clip.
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
                    boiler,
                    BoilerAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMovingOnGround = boiler.isMovingHorizontally.get() && boiler.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !boiler.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (boiler.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(boiler));
            } else if (boiler.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), boiler, XenomorphPlantedLimbs.Profile.BOILER, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), boiler, XenomorphPlantedLimbs.Profile.BOILER, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            // TODO: idle crawl
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }
}
