package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.runner.Runner;
import com.alien.common.gameplay.entity.living.alien.xenomorph.runner.RunnerAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class RunnerAnimator extends AzEntityAnimator<Runner> {

    private static final String NAME = "runner";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot - see runPassiveAnimations. */
    private boolean wasLunging;

    /**
     * Ticks airborne before the jump clip plays (the same 3 as other castes). A time floor, since the animator only
     * knows how long it has been off the ground; stairs, slabs and resin ribs can drop onGround for a tick or two.
     * Raise it if runners hop over every step.
     */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks = 0;

    private boolean jumpPlayed = false;

    /**
     * Runner molt: {@code molt.enter}, {@code molt.loop}, then the enter clip reversed to emerge. Only the loop name is
     * overridden.
     */
    private final CocoonAnimationStateTracker<Runner> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        runner -> RunnerAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        runner -> RunnerAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    public RunnerAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Runner> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Runner animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail via the BLib pose system; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Runner> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs with the quadruped profile (hands and feet on walls and ceilings, all fours on the ground);
        // weight 0 unless /avp plantedfeet is on.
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
    public void setCustomAnimations(Runner animatable, float partialTicks) {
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

    private void runPassiveAnimations(Runner runner) {
        var dispatcher = runner.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The lunge is a replay() one-shot: dispatch it once on the rising edge, since re-sending it every tick
        // restarts
        // it from frame 0 and freezes the pose.
        if (runner.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = runner.attackType.get();
        var attackId = runner.attackId.get();

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(runner, attackType);

                // Prone attacks: the server limits a crawling caste to crawl AttackTypes, so these mean it is prone.
                if (attackType == Runner.CRAWL_BITE)
                    dispatcher.crawlBiteAttack();
                else if (attackType == Runner.CRAWL_CLAW)
                    dispatcher.crawlAttack();
                else if (attackType == Runner.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Runner.CLAW)
                    dispatcher.rightClawAttack(speed);
                else if (attackType == Runner.TAIL_QUAD)
                    dispatcher.tailAttackQuad(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(runner, this)) {
            return;
        }

        // Airborne, ahead of every gait: jump fires once past the floor and holds, land plays only after a jump. Below
        // the
        // floor it falls through to the gait. Requires real vertical motion, not just !onGround, or flickering ground
        // contact would hold the jump frame and freeze the gait.
        // Swimming and crawling never count as airborne: a swimming xeno is never onGround and dives fast enough to
        // pass the vertical test, which would hold the jump frame over the swim clip.
        if (
            runner.onGround()
                || Math.abs(runner.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON
                || runner.isUnderWater()
                || runner.getCrawlingManager().isCrawling()
        ) {
            if (jumpPlayed) {
                dispatcher.land();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    runner,
                    RunnerAnimationRefs.LAND_ANIMATION_NAME,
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
        var isMoving = runner.isMovingHorizontally.get() && runner.onGround();
        var isCrawling = runner.getCrawlingManager().isCrawling();
        // A one-shot (land, a crawl transition, ...) is still playing: the gait waits for it. Water ends it early,
        // since the swim must take over.
        if (oneShotHoldTicks > 0 && !runner.isUnderWater()) {
            return;
        }

        Runnable animFunction;

        // Carve-crew gait, as on the drone: diggers (1) at 70%, placers (2) at 50%. While rostered this is the only
        // passive clip, since switching restarts the long gait and start-stop carve work would freeze it. Lunges and
        // attacks return above this; the roster clears carveDigMode when the runner leaves the crew.
        var carveDigMode = runner.carveDigMode.get();
        if (carveDigMode > 0) {
            animFunction = carveDigMode == 2 ? () -> dispatcher.walkDig(0.5F) : dispatcher::walkDig;
            animFunction.run();
            return;
        }

        if (runner.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMoving) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(runner));
            } else if (runner.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), runner, XenomorphPlantedLimbs.Profile.QUADRUPED, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), runner, XenomorphPlantedLimbs.Profile.QUADRUPED, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            // Prone and still: the crawl idle clip.
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Runner runner, AttackType attackType) {
        String animationName;

        if (attackType == Runner.BITE)
            animationName = RunnerAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Runner.CLAW)
            animationName = RunnerAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == Runner.TAIL_QUAD)
            animationName = RunnerAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        else
            animationName = null;

        var durationInTicks = runner.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(runner, animationName);

        // A missing clip must never NPE the render thread: getAnimation returns null for a clip the loader discarded
        // (one bad Molang expression drops the whole clip).
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
