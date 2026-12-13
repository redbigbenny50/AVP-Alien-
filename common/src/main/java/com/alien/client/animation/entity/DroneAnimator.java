package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.DroneAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class DroneAnimator extends AzEntityAnimator<Drone> {

    /**
     * Ticks the drone must be airborne before the jump clip plays. Raise it if drones hop over every stair and slab.
     * <p>
     * A time floor, not a height: the animator can't know how far a fall will go. Walking off ledges, stairs and slabs
     * can flick {@code onGround} for a tick or two, and each flicker would otherwise fire a jump/land pair. 3 ticks is
     * about a one-block fall; the clip holds its last frame, so starting late is invisible.
     */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    /** Previous ground state, so jump and land fire on the edge rather than every airborne tick. */
    private boolean wasOnGround = true;

    private int airborneTicks = 0;

    /** Only land if a jump actually played; a one-tick stumble produces neither. */
    private boolean jumpPlayed = false;

    private static final String NAME = "drone";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot - see runPassiveAnimations. */
    private boolean wasLunging;

    /**
     * Drone molt: {@code molt.enter} -> {@code molt.loop} -> the warrior's own emerge.
     * <p>
     * Enter-oriented ({@code true}): the drone wraps itself up, so the clip runs forwards to cocoon and backwards to
     * emerge. Passing false would run the whole molt in reverse, which is the queen's orientation (she is only a
     * destination).
     */
    private final CocoonAnimationStateTracker<Drone> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        drone -> DroneAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        drone -> DroneAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    public DroneAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Drone> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Drone animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Drone> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs; weight 0 unless /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.STANDARD);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Drone animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);
        XenomorphPlantedLimbs.update(context(), animatable, XenomorphPlantedLimbs.Profile.STANDARD, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(Drone drone) {
        var dispatcher = drone.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The lunge is a one-shot replay(): dispatching it every tick restarts it from frame 0 and freezes the body in
        // its opening pose. Edge-detect the flip, then let the clip own the track for its length.
        if (drone.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = drone.attackType.get();
        var attackId = drone.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(drone, attackType);

                // Prone attacks: the server only gives a crawling caste crawl attack types, so one here means it is
                // prone.
                if (attackType == Drone.CRAWL_BITE)
                    dispatcher.crawlBiteAttack();
                else if (attackType == Drone.CRAWL_CLAW)
                    dispatcher.crawlAttack();
                else if (attackType == Drone.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Drone.CLAW)
                    dispatcher.rightClawAttack(speed);
                else if (attackType == Drone.TAIL)
                    dispatcher.tailAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(drone, this)) {
            return;
        }

        var isMoving = drone.isMovingHorizontally.get() && drone.onGround();
        var isCrawling = drone.getCrawlingManager().isCrawling();
        // Airborne, ahead of every gait. Jump fires once when the floor is crossed and holds its last frame; land fires
        // on touchdown. Re-dispatching every tick would freeze the clip on its opening frames. Needs vertical motion
        // too, not just !onGround: a mob whose ground contact flickers on uneven floor would otherwise lock into the
        // held jump pose and slide along frozen.
        // Swimming and crawling never count as airborne: a swimming xeno is never onGround and dives fast enough to
        // pass the vertical test, which would hold the jump frame over the swim clip.
        var onGround = drone.onGround()
            || Math.abs(drone.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON
            || drone.isUnderWater()
            || isCrawling;
        wasOnGround = onGround;

        if (onGround) {
            // Land only if the flight was long enough to have played a jump.
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    drone,
                    DroneAnimationRefs.LAND_ANIMATION_NAME,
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

            // Airborne past the floor: hold the last frame and let no gait overwrite it. Below the floor we fall
            // through on purpose, so a one-tick stumble off a slab keeps walking.
            if (jumpPlayed) {
                return;
            }
        }

        var carveDigMode = drone.carveDigMode.get();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !drone.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        // Carve-crew gait: a rostered digger (1) plays walk dig at the default speed, a placer (2) at 0.5.
        // Outranks swim, crawl, carry, run and idle: switching clips restarts the track, and the start-stop carve
        // work would otherwise keep the long gait frozen on its opening frames.
        if (carveDigMode > 0) {
            animFunction = carveDigMode == 2 ? () -> dispatcher.walkDig(0.5F) : dispatcher::walkDig;
        } else if (drone.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMoving) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(drone));
            } else if (AzAlienAnimationUtil.isHauling(drone)) {
                // Laden. Takes precedence over run: there is no "run carry" animation, and a drone hauling an egg or a
                // thrashing villager should not be sprinting anyway.
                var pace = XenomorphPlantedLimbs.pace(context(), drone, XenomorphPlantedLimbs.Profile.STANDARD, false);
                animFunction = () -> dispatcher.walkCarry(pace);
            } else if (drone.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), drone, XenomorphPlantedLimbs.Profile.STANDARD, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), drone, XenomorphPlantedLimbs.Profile.STANDARD, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            // Prone and still: the crawl idle clip.
            if (isCrawling) {
                animFunction = dispatcher::crawlHold;
            } else if (AzAlienAnimationUtil.isHauling(drone)) {
                // Stopped with a load (e.g. queued at a vent to hand a host in): hold the carry pose. The idle clip has
                // no arm keys.
                animFunction = dispatcher::walkCarryHold;
            } else {
                animFunction = dispatcher::idle;
            }
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Drone drone, AttackType attackType) {
        String animationName;

        if (attackType == Drone.CRAWL_BITE)
            animationName = DroneAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Drone.CRAWL_CLAW)
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            animationName = DroneAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        else if (attackType == Drone.BITE)
            animationName = DroneAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Drone.CLAW)
            // Either side will do for timing: the mirrored pair are the same length. Which arm swings is
            // MirroredAttackSide's call.
            animationName = DroneAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Drone.TAIL)
            animationName = DroneAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = drone.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(drone, animationName);

        // A missing clip must never NPE the render thread. getAnimation returns null for a clip the loader discarded,
        // and one bad Molang expression discards the whole clip.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
