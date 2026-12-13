package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.client.render.entity.carrier.CarrierSpineBoneCache;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.CarrierAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.CarrierSpine;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.joml.Vector3f;

public class CarrierAnimator extends AzEntityAnimator<Carrier> {

    private static final String NAME = "carrier";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    private double prevEntityX;

    private double prevEntityY;

    private double prevEntityZ;

    private boolean hasPrevEntityPosition;

    /**
     * The carrier ships an emerge-oriented molt ({@code molt.emerge}, no {@code molt.enter}) since it is only ever a
     * molt destination, so the tracker reverses the emerge for the cocooning half. The loop name comes from the Refs.
     */
    private final CocoonAnimationStateTracker<Carrier> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        carrier -> CarrierAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        carrier -> CarrierAnimationRefs.MOLT_EMERGE_ANIMATION_NAME
    );

    /** Ticks airborne before the jump clip plays; raise it if carriers hop over every stair. Same as other castes. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /** Latched so the collapse is dispatched once; re-sending it every frame would restart the clip. */
    private boolean collapsePlayed;

    /** Edge detection for the blocking crawl transitions; null until the first posture is seen. */
    private Boolean previousCrawling;

    public CarrierAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Carrier> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Carrier animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail via the BLib pose system; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Carrier> modifiers) {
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
    public void setCustomAnimations(Carrier animatable, float partialTicks) {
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
        updateSpineBoneData(animatable);
    }

    private void runPassiveAnimations(Carrier carrier) {
        var dispatcher = carrier.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // Dying beats everything: the body drops as the brood scatters, and nothing else may animate the corpse.
        // deathTime is driven client-side by the vanilla death event, so no sync is needed.
        if (carrier.deathTime > 0) {
            if (!collapsePlayed) {
                // Posture is read once here, so a body that leaves its crawl mid-death keeps the clip it started.
                dispatcher.collapse(carrier.getCrawlingManager().isCrawling());
                collapsePlayed = true;
            }
            return;
        }

        var attackType = carrier.attackType.get();
        var attackId = carrier.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                // Posture first: underwater uses its mirrored swim attack, and crawling must use the crawl clips.
                if (carrier.isUnderWater() && attackType != Carrier.THROW && attackType != Carrier.SCREAM)
                    dispatcher.swimAttack();
                else if (
                    // Prone includes holding a wall or ceiling.
                    carrier.isProne()
                        && attackType != Carrier.THROW
                        && attackType != Carrier.SCREAM
                ) {
                    if (attackType == Carrier.CRAWL_BITE)
                        dispatcher.crawlBiteAttack();
                    else
                        dispatcher.crawlAttack(calculateAttackSpeed(carrier, attackType));
                } else if (attackType == Carrier.BITE)
                    dispatcher.biteAttack(calculateAttackSpeed(carrier, attackType));
                else if (attackType == Carrier.CLAW)
                    dispatcher.clawAttack(calculateAttackSpeed(carrier, attackType));
                else if (attackType == Carrier.TAIL)
                    dispatcher.tailAttack(calculateAttackSpeed(carrier, attackType));
                else if (attackType == Carrier.THROW)
                    dispatcher.throwAttack();
                else if (attackType == Carrier.SCREAM)
                    dispatcher.screamAttack();

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(carrier, this)) {
            return;
        }

        var isCrawling = carrier.getCrawlingManager().isCrawling();

        // Crawl transitions: both blocking, dispatched once on the flip. A lost leg plays the same drop clip faster.
        if (previousCrawling == null) {
            previousCrawling = isCrawling;
        } else if (previousCrawling != isCrawling) {
            previousCrawling = isCrawling;

            if (isCrawling) {
                var dropSpeed = carrier.getCrawlingManager().isLegForcedCrawl() ? 2.0F : 1.0F;
                dispatcher.crawlDrop(dropSpeed);
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    carrier,
                    CarrierAnimationRefs.CRAWL_DROP_ANIMATION_NAME,
                    dropSpeed
                );
            } else {
                dispatcher.crawlRise();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    carrier,
                    CarrierAnimationRefs.CRAWL_RISE_ANIMATION_NAME,
                    1.0F
                );
            }
            return;
        }

        // Airborne: a time floor (AIRBORNE_TICKS_BEFORE_JUMP). Requires real vertical motion, not just !onGround, or
        // flickering ground contact would hold the jump frame and freeze every gait below.
        var verticallyAirborne = Math.abs(carrier.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!carrier.onGround() && verticallyAirborne && !carrier.isUnderWater() && !isCrawling) {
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
                    carrier,
                    CarrierAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        var isMovingOnGround = carrier.isMovingHorizontally.get() && carrier.onGround();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !carrier.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        if (carrier.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(carrier));
            } else if (carrier.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private void updateSpineBoneData(Carrier carrier) {
        if (!hasPrevEntityPosition) {
            saveCurrentEntityPosition(carrier);
            CarrierSpineBoneCache.remove(carrier.getId());
            return;
        }

        var bakedModel = context().boneCache().getBakedModel();
        // Filled in place: the arrays and vectors are this carrier's from earlier frames, so nothing is allocated.
        var data = CarrierSpineBoneCache.getOrCreate(carrier.getId(), CarrierSpine.COUNT);
        var offsets = data.modelPositions();
        var rotations = data.rotations();

        for (var spine : CarrierSpine.values()) {
            var bone = bakedModel.getBoneOrNull(spine.getBoneName());
            var index = spine.getPassengerIndex();

            if (bone == null) {
                offsets[index] = null;
                rotations[index] = null;
                continue;
            }

            bone.setTrackingMatrices(true);
            // The world-space matrix's translation, read directly (what getWorldPosition works out, without
            // allocating).
            var world = bone.getWorldSpaceMatrix();

            // Matrix tracking updates after this pass, during rendering, so the world position here is from the
            // previous render. Subtract that render's tick position, not the interpolated one, so the facehugger
            // renderer applies interpolation exactly once.
            if (offsets[index] == null) {
                offsets[index] = new Vector3d();
            }
            offsets[index].set(world.m30() - prevEntityX, world.m31() - prevEntityY, world.m32() - prevEntityZ);

            if (rotations[index] == null) {
                rotations[index] = new Vector3f();
            }
            rotations[index].set(bone.getRotX(), bone.getRotY(), bone.getRotZ());
        }

        saveCurrentEntityPosition(carrier);
    }

    private void saveCurrentEntityPosition(Carrier carrier) {
        prevEntityX = carrier.getX();
        prevEntityY = carrier.getY();
        prevEntityZ = carrier.getZ();
        hasPrevEntityPosition = true;
    }

    private float calculateAttackSpeed(Carrier carrier, AttackType attackType) {
        String animationName;

        if (attackType == Carrier.BITE)
            animationName = CarrierAnimationRefs.ATTACKBITE_ANIMATION_NAME;
        else if (attackType == Carrier.CLAW)
            // Mirrored pair of the same length; the right clip stands in for both.
            animationName = CarrierAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Carrier.TAIL)
            animationName = CarrierAnimationRefs.ATTACKTAIL_ANIMATION_NAME;
        else if (attackType == Carrier.SCREAM)
            animationName = CarrierAnimationRefs.SPECIAL_ATTACK_SCREAM_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = carrier.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(carrier, animationName);

        // A missing clip must never NPE the render thread; see DroneAnimator.calculateAttackSpeed.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
