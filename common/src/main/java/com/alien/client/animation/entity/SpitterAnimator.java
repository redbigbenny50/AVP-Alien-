package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.Spitter;
import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.SpitterAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class SpitterAnimator extends AzEntityAnimator<Spitter> {

    private static final String NAME = "spitter";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot; see runPassiveAnimations. */
    private boolean wasLunging;

    /**
     * Spitter molt: emerge-oriented. The spitter has no {@code molt.enter}, so the emerge clip plays forwards to emerge
     * and backwards to wrap up; passing {@code true} would run it the wrong way round.
     * <p>
     * The loop is {@code molt.loop}, a held pose. Nothing molts from a spitter, but a netted or resonance-asleep one
     * holds it.
     */
    private final CocoonAnimationStateTracker<Spitter> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        spitter -> SpitterAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        spitter -> SpitterAnimationRefs.MOLT_EMERGE_ANIMATION_NAME,
        false
    );

    /** Ticks airborne before the jump clip plays; same 3-tick floor as the other castes. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks = 0;

    /** How far the neck is turned toward a target while the spitter holds a wall or ceiling, in radians. */
    private float surfaceAimYaw;

    private float surfaceAimPitch;

    /** The time (ticks, with the partial tick) the aim was last eased; NaN before the first. */
    private double surfaceAimEasedAt = Double.NaN;

    /** The furthest the neck turns to either side, and up or down, to aim from a surface. */
    private static final float SURFACE_AIM_MAX_YAW = 100.0F * net.minecraft.util.Mth.DEG_TO_RAD;

    private static final float SURFACE_AIM_MAX_PITCH = 75.0F * net.minecraft.util.Mth.DEG_TO_RAD;

    /** The share of the remaining turn made each tick: the head swings round in about a third of a second. */
    private static final double SURFACE_AIM_EASE_PER_TICK = 0.3;

    private boolean jumpPlayed = false;

    public SpitterAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Spitter> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Spitter animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Spitter> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs (spitter profile); weight 0 unless /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.SPITTER);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    /**
     * Game ticks a one-shot (land, a crawl transition, ...) still owns the body, set to the clip's length when it is
     * dispatched. Counted down every pass; the gait waits for it and an attack plays over it. Without it the gait
     * replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    @Override
    public void setCustomAnimations(Spitter animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(animatable.level());

        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);
        // Biped or quad by what it is doing: on all fours (running, pouncing, or standing still after either) the hands
        // plant too; upright, only the feet.
        XenomorphPlantedLimbs.update(
            context(),
            animatable,
            XenomorphPlantedLimbs.Profile.SPITTER,
            posedByClip,
            spitter -> spitter.isQuadPosture.get()
        );

        if (posedByClip) {
            return;
        }

        // Aiming from a wall or ceiling the neck turns to the target; otherwise the ordinary head look.
        if (!applySurfaceAim(animatable, partialTicks)) {
            AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");
        }

        runPassiveAnimations(animatable);
    }

    /**
     * Turns the neck of a spitter aiming from a wall or ceiling toward its target ({@code Spitter.surfaceAimTargetId}),
     * clamped and eased; the body keeps the placement the climb gave it.
     * <p>
     * The ordinary head look uses head yaw minus body yaw, but a body flat on a wall is placed by its surface (BLib's
     * SurfaceClimbPose), so the target direction is measured in that frame instead.
     *
     * @return true when the neck was turned here, so the ordinary head look must not run
     */
    private boolean applySurfaceAim(Spitter spitter, float partialTicks) {
        var goalYaw = 0.0F;
        var goalPitch = 0.0F;
        var aiming = false;
        var targetId = spitter.surfaceAimTargetId.get();
        var pose = targetId == -1
            ? null
            : com.blib.api.common.pathfinding.v1.movement.SurfaceClimbPose.of(spitter, partialTicks);

        if (pose != null && spitter.level().getEntity(targetId) instanceof net.minecraft.world.entity.LivingEntity target) {
            var from = spitter.getPosition(partialTicks).add(0.0, spitter.getBbHeight() / 2.0, 0.0);
            var direction = target.getEyePosition(partialTicks).subtract(from);

            if (direction.lengthSqr() > 1.0E-6) {
                direction = direction.normalize();
                var side = direction.dot(pose.modelX());
                var up = direction.dot(pose.modelY());
                var back = direction.dot(pose.modelZ());
                // The model looks along -Z; a yaw-then-pitch head turn sends that to
                // (-cos(pitch) sin(yaw), sin(pitch), -cos(pitch) cos(yaw)). Solve for the angles that hit "direction".
                goalYaw = net.minecraft.util.Mth.clamp(
                    (float) Math.atan2(-side, -back),
                    -SURFACE_AIM_MAX_YAW,
                    SURFACE_AIM_MAX_YAW
                );
                goalPitch = net.minecraft.util.Mth.clamp(
                    (float) Math.asin(net.minecraft.util.Mth.clamp(up, -1.0, 1.0)),
                    -SURFACE_AIM_MAX_PITCH,
                    SURFACE_AIM_MAX_PITCH
                );
                aiming = true;
            }
        }

        // Eased by time, not by frame, so the swing takes as long at 30 frames a second as at 240.
        var now = spitter.tickCount + (double) partialTicks;
        var elapsed = Double.isNaN(surfaceAimEasedAt) || now < surfaceAimEasedAt ? 1.0 : Math.min(now - surfaceAimEasedAt, 5.0);
        surfaceAimEasedAt = now;
        var share = (float) (1.0 - Math.pow(1.0 - SURFACE_AIM_EASE_PER_TICK, elapsed));
        surfaceAimYaw += (goalYaw - surfaceAimYaw) * share;
        surfaceAimPitch += (goalPitch - surfaceAimPitch) * share;

        if (!aiming && Math.abs(surfaceAimYaw) < 0.01F && Math.abs(surfaceAimPitch) < 0.01F) {
            surfaceAimYaw = 0.0F;
            surfaceAimPitch = 0.0F;
            return false;
        }

        AzAlienHeadAnimationUtil.applyHeadLook(context(), "gNeck", surfaceAimYaw, surfaceAimPitch);

        return true;
    }

    private void runPassiveAnimations(Spitter spitter) {
        var dispatcher = spitter.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The lunge is a one-shot replay(): dispatching it every tick restarts it from frame 0 and freezes the body.
        // Edge-detect the flip, then let the clip own the track for its length.
        if (spitter.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = spitter.attackType.get();
        var attackId = spitter.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(spitter, attackType);

                // Posture picks the clip set. The flag is frozen server-side for the whole swing, matching the limb
                // hitboxes. The spit is absent here: it has no quad clip and stands the spitter up.
                var quad = spitter.isQuadPosture.get();

                // Prone first: the server only gives a crawling spitter crawl attack types, so one here means it is
                // prone.
                if (attackType == Spitter.CRAWL_BITE) {
                    dispatcher.crawlBiteAttack();
                } else if (attackType == Spitter.CRAWL_CLAW) {
                    dispatcher.crawlAttack();
                } else if (attackType == Spitter.BITE) {
                    if (quad) {
                        dispatcher.biteAttackQuad(speed);
                    } else {
                        dispatcher.biteAttack(speed);
                    }
                } else if (attackType == Spitter.CLAW) {
                    if (quad) {
                        dispatcher.clawAttackQuad(speed);
                    } else {
                        dispatcher.rightClawAttack(speed);
                    }
                } else if (attackType == Spitter.TAIL) {
                    if (quad) {
                        dispatcher.tailAttackQuad(speed);
                    } else {
                        dispatcher.tailAttack(speed);
                    }
                } else if (attackType == Spitter.SPIT) {
                    // From a wall or ceiling: the crawl body with the spit's head, not the standing clip.
                    if (spitter.isClimbingSurface()) {
                        dispatcher.crawlSpitAttack(speed);
                    } else {
                        dispatcher.spitAttack(speed);
                    }
                }

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(spitter, this)) {
            return;
        }

        // Airborne, ahead of every gait (the spitter has jump and land clips). Jump fires once and holds; land only
        // plays if a jump did. Needs vertical motion too, not just !onGround, or flickering ground contact locks it in
        // the jump pose.
        // Swimming and crawling never count as airborne: a swimming xeno is never onGround and dives fast enough to
        // pass the vertical test, which would hold the jump frame over the swim clip.
        if (
            spitter.onGround()
                || Math.abs(spitter.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON
                || spitter.isUnderWater()
                || spitter.getCrawlingManager().isCrawling()
        ) {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    spitter,
                    SpitterAnimationRefs.LAND_ANIMATION_NAME,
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

        var isMovingOnGround = spitter.isMovingHorizontally.get() && spitter.onGround();
        var isCrawling = spitter.getCrawlingManager().isCrawling();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !spitter.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (spitter.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(spitter));
            } else if (spitter.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), spitter, XenomorphPlantedLimbs.Profile.SPITTER, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), spitter, XenomorphPlantedLimbs.Profile.SPITTER, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            // Standing still holds the posture rather than deriving it: a spitter that charged in and
            // stopped stays in quad.idle, keeping follow-up swings in the quad set, until it walks, spits or leaves the
            // ground.
            animFunction = isCrawling
                ? dispatcher::crawlHold
                : spitter.isQuadPosture.get() ? dispatcher::quadIdle : dispatcher::idle;
        }

        animFunction.run();
    }

    /**
     * Fits the chosen clip to the attack's duration.
     * <p>
     * Measures the clip that will actually play: quad and biped clips of one attack can differ in length. Left and
     * right of a mirrored pair match, so the right-hand clip stands in for both.
     */
    private float calculateAttackSpeed(Spitter spitter, AttackType attackType) {
        String animationName;

        var quad = spitter.isQuadPosture.get();

        if (attackType == Spitter.BITE) {
            animationName = quad
                ? SpitterAnimationRefs.QUAD_ATTACK_BITE_ANIMATION_NAME
                : SpitterAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        } else if (attackType == Spitter.CLAW) {
            animationName = quad
                ? SpitterAnimationRefs.QUAD_ATTACK_CLAW_RIGHT_ANIMATION_NAME
                : SpitterAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        } else if (attackType == Spitter.TAIL) {
            animationName = quad
                ? SpitterAnimationRefs.QUAD_ATTACK_TAIL_ANIMATION_NAME
                : SpitterAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        } else if (attackType == Spitter.SPIT) {
            animationName = spitter.isClimbingSurface()
                ? SpitterAnimationRefs.CRAWL_ATTACK_SPIT_ANIMATION_NAME
                : SpitterAnimationRefs.SPECIAL_ATTACK_SPIT_ANIMATION_NAME;
        } else {
            animationName = null;
        }

        var durationInTicks = spitter.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(spitter, animationName);

        // A missing clip must never NPE the render thread. getAnimation returns null for a clip the loader discarded,
        // and one bad Molang expression discards the whole clip.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
