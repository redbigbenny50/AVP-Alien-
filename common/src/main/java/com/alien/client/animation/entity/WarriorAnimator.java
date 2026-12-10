package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.XenomorphPlantedLimbs;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.warrior.Warrior;
import com.alien.common.gameplay.entity.living.alien.xenomorph.warrior.WarriorAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class WarriorAnimator extends AzEntityAnimator<Warrior> {

    private static final String NAME = "warrior";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /** Edge detection for the lunge one-shot - see runPassiveAnimations. */
    private boolean wasLunging;

    /**
     * Warrior molt: {@code molt.enter}, {@code molt.loop}, then the enter clip reversed to emerge. Only the loop name
     * is overridden (the shared default is still {@code molting}). Enter-oriented ({@code true}); false would run the
     * molt in reverse.
     */
    private final CocoonAnimationStateTracker<Warrior> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        warrior -> WarriorAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        warrior -> WarriorAnimationRefs.MOLT_ENTER_ANIMATION_NAME,
        true
    );

    /**
     * Airborne ticks before the jump clip plays (same as {@code DroneAnimator}). Raise it if warriors look like they
     * hop over every stair; a time floor, because the animator only knows how long it has been airborne.
     */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks = 0;

    /** Only land if a jump actually played; a one-tick stumble plays neither. */
    private boolean jumpPlayed = false;

    public WarriorAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Warrior> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Warrior animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail via the BLib pose system; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Warrior> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.STANDARD);
        // Procedural limbs with the drone's settings (hands and feet on walls and ceilings, feet walking); weight 0
        // unless /avp plantedfeet is on.
        XenomorphPlantedLimbs.register(modifiers, XenomorphPlantedLimbs.Profile.STANDARD);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    @Override
    public void setCustomAnimations(Warrior animatable, float partialTicks) {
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

    private void runPassiveAnimations(Warrior warrior) {
        var dispatcher = warrior.getAnimationDispatcher();

        // The lunge is a replay() one-shot: dispatch it once on the rising edge, since re-sending it every tick
        // restarts
        // it from frame 0 and freezes the pose.
        if (warrior.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        var attackType = warrior.attackType.get();
        var attackId = warrior.attackId.get();

        if (!attackType.isNone()) {
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(warrior, attackType);

                // Prone attacks: the server limits a crawling caste to crawl AttackTypes, so these mean it is prone.
                if (attackType == Warrior.CRAWL_BITE) {
                    dispatcher.crawlBiteAttack();
                } else if (attackType == Warrior.CRAWL_CLAW) {
                    dispatcher.crawlAttack();
                } else if (attackType == Warrior.BITE) {
                    dispatcher.biteAttack(speed);
                } else if (attackType == Warrior.CLAW) {
                    dispatcher.rightClawAttack(speed);
                } else if (attackType == Warrior.TAIL) {
                    dispatcher.tailAttack(speed);
                }

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(warrior)) {
            return;
        }

        // Airborne, ahead of every gait: jump fires once past the floor and holds its last frame, land fires on
        // touchdown.
        // Requires real vertical motion, not just !onGround, or flickering ground contact on uneven floors would freeze
        // the pose on the held jump frame.
        if (warrior.onGround() || Math.abs(warrior.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON) {
            if (jumpPlayed) {
                dispatcher.land();
                jumpPlayed = false;
            }
            airborneTicks = 0;
        } else {
            airborneTicks += tickGate.step();

            if (airborneTicks == AIRBORNE_TICKS_BEFORE_JUMP && tickGate.isFirstFrameOfTick()) {
                dispatcher.jump();
                jumpPlayed = true;
            }

            if (jumpPlayed) {
                return;
            }
        }

        var isMoving = warrior.isMovingHorizontally.get() && warrior.onGround();
        var isCrawling = warrior.getCrawlingManager().isCrawling();
        Runnable animFunction;

        if (warrior.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMoving) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(warrior));
            } else if (AzAlienAnimationUtil.isHauling(warrior)) {
                // Laden outranks run, as on the drone; there is no run-carry clip.
                var pace = XenomorphPlantedLimbs.pace(context(), warrior, XenomorphPlantedLimbs.Profile.STANDARD, false);
                animFunction = () -> dispatcher.walkCarry(pace);
            } else if (warrior.isMovingQuickly.get()) {
                var pace = XenomorphPlantedLimbs.pace(context(), warrior, XenomorphPlantedLimbs.Profile.STANDARD, true);
                animFunction = () -> dispatcher.run(pace);
            } else {
                var pace = XenomorphPlantedLimbs.pace(context(), warrior, XenomorphPlantedLimbs.Profile.STANDARD, false);
                animFunction = () -> dispatcher.walk(pace);
            }
        } else {
            // TODO: idle crawl
            if (isCrawling) {
                animFunction = dispatcher::crawlHold;
            } else if (AzAlienAnimationUtil.isHauling(warrior)) {
                animFunction = dispatcher::walkCarryHold; // standing with a load: hold the carry pose
            } else {
                animFunction = dispatcher::idle;
            }
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Warrior warrior, AttackType attackType) {
        String animationName;

        if (attackType == Warrior.BITE) {
            animationName = WarriorAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        } else if (attackType == Warrior.CLAW) {
            animationName = WarriorAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        } else if (attackType == Warrior.TAIL) {
            animationName = WarriorAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        } else {
            animationName = null;
        }

        var durationInTicks = warrior.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(warrior, animationName);
        return (float) (animation.length() / durationInTicks);
    }
}
