package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.RazorClaw;
import com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.RazorClawAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.RazorClawSweepAttack;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class RazorClawAnimator extends AzEntityAnimator<RazorClaw> {

    private static final String NAME = "razor_claw";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /**
     * Molt loop selector. This caste ships an emerge-oriented clip ({@code molt.emerge}) rather than
     * {@code molt.enter}, so it stays on the emerge-first path: forwards to emerge, reversed to cocoon in. The razor
     * claw is only a molt destination, so it has no enter clip.
     */
    private final CocoonAnimationStateTracker<RazorClaw> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        razorClaw -> RazorClawAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        razorClaw -> RazorClawAnimationRefs.MOLT_EMERGE_ANIMATION_NAME
    );

    /** Ticks airborne before the jump clip plays (same as every other caste). Raise it if they hop over every slab. */
    private static final int AIRBORNE_TICKS_BEFORE_JUMP = 3;

    /** Blocks per tick of vertical motion below which the entity counts as ground-bound, not falling. */
    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08;

    private int airborneTicks;

    private boolean jumpPlayed;

    /**
     * Edge detection for the dodge - the id is bumped server-side on every dodge. Unset until the first look, so a new
     * animator (tracking range, relog, resource reload) seeds it instead of replaying an old dodge.
     */
    private int previousDodgeId = Integer.MIN_VALUE;

    /**
     * Flurry repeat counter. {@code attackId} bumps once for the whole 4-blow flurry, so this tracks when the flurry
     * started and replays the clip on each repeat boundary.
     */
    private int flurryTicksElapsed;

    private int flurryAttackId = -1;

    /** Edge detection for the blocking crawl transitions; null until the first posture is observed. */
    private Boolean previousCrawling;

    /** Game ticks the dodge clip still owns the body (it outranks everything but a new blow). */
    private int dodgeHoldTicks;

    /**
     * Game ticks a posture one-shot (crawl drop/rise, land) still owns the body. Counted down every pass; the gait
     * waits for it, an attack plays over it. Without it the gait replaced the one-shot the next frame.
     */
    private int oneShotHoldTicks;

    public RazorClawAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<RazorClaw> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(RazorClaw animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<RazorClaw> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.LARGE);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    @Override
    public void setCustomAnimations(RazorClaw animatable, float partialTicks) {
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

    private void runPassiveAnimations(RazorClaw razorClaw) {
        var dispatcher = razorClaw.getAnimationDispatcher();

        if (oneShotHoldTicks > 0) {
            oneShotHoldTicks -= tickGate.step();
        }

        // The dodge outranks everything but the razor claw's own next blow: it reacts to a blow already being thrown.
        // Edge-detected on a server-bumped id, so it plays once per dodge, and held for its full clip length.
        var dodgeId = razorClaw.dodgeId.get();

        if (previousDodgeId == Integer.MIN_VALUE) {
            previousDodgeId = dodgeId;
        } else if (dodgeId != previousDodgeId) {
            previousDodgeId = dodgeId;

            if (dodgeId > 0) {
                dispatcher.dodge();
                dodgeHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    razorClaw,
                    RazorClawAnimationRefs.DODGE_ANIMATION_NAME,
                    1.0F
                );
                oneShotHoldTicks = 0;
                return;
            }
        }

        var attackType = razorClaw.attackType.get();
        var attackId = razorClaw.attackId.get();

        // Let the dodge finish; only a blow thrown during it plays over it.
        if (dodgeHoldTicks > 0) {
            if (attackType.isNone()) {
                dodgeHoldTicks -= tickGate.step();
                return;
            }
            dodgeHoldTicks = 0;
        }

        if (!attackType.isNone()) {
            oneShotHoldTicks = 0; // a blow plays over a posture one-shot
            // The flurry replays itself: attackId bumps once for the whole flurry, so count ticks and re-dispatch on
            // each repeat.
            if (attackType == RazorClaw.QUICK) {
                if (attackId != flurryAttackId) {
                    flurryAttackId = attackId;
                    flurryTicksElapsed = 0;
                    previousAttackId = attackId;
                    dispatcher.quickAttack(calculateAttackSpeed(razorClaw, attackType));
                    return;
                }

                flurryTicksElapsed += tickGate.step();

                if (tickGate.crossedMultiple(flurryTicksElapsed, quickTicksPerRepeat(razorClaw))) {
                    dispatcher.quickAttack(calculateAttackSpeed(razorClaw, attackType));
                }
                return;
            }

            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(razorClaw, attackType);

                // While prone (crawling, or holding a wall or ceiling) use the crawl clips; the standing ones snap the
                // body upright. The swim attack and the spin are exempt: each has only one form.
                if (
                    razorClaw.isProne()
                        && attackType != RazorClaw.SWIM_ATTACK
                        && attackType != RazorClawSweepAttack.ATTACK
                ) {
                    if (attackType == RazorClaw.BITE)
                        dispatcher.crawlBiteAttack(
                            crawlClipSpeed(razorClaw, RazorClawAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME)
                        );
                    else
                        dispatcher.crawlAttack(
                            crawlClipSpeed(razorClaw, RazorClawAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME)
                        );
                } else if (attackType == RazorClaw.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == RazorClaw.CLAW)
                    dispatcher.rightClawAttack(speed);
                else if (attackType == RazorClaw.TAIL)
                    dispatcher.tailAttack(speed);
                else if (attackType == RazorClaw.SWIM_ATTACK)
                    dispatcher.swimAttack(speed);
                else if (attackType == RazorClawSweepAttack.ATTACK)
                    dispatcher.specialAttackSpin(speed);
                else if (attackType == RazorClaw.CHARGE)
                    dispatcher.chargeAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track. Attacks and lunges above still
        // win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(razorClaw, this)) {
            return;
        }

        var isCrawling = razorClaw.getCrawlingManager().isCrawling();

        // Crawl transitions are blocking: dispatched once on the flip and allowed to finish. A lost leg plays the same
        // drop clip faster.
        if (previousCrawling == null) {
            previousCrawling = isCrawling;
        } else if (previousCrawling != isCrawling) {
            previousCrawling = isCrawling;

            if (isCrawling) {
                var speed = razorClaw.getCrawlingManager().isLegForcedCrawl() ? 2.0F : 1.0F;
                dispatcher.crawlDrop(speed);
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    razorClaw,
                    RazorClawAnimationRefs.CRAWL_DROP_ANIMATION_NAME,
                    speed
                );
            } else {
                dispatcher.crawlRise();
                oneShotHoldTicks = com.alien.client.animation.AnimationTickGate.clipTicks(
                    this,
                    razorClaw,
                    RazorClawAnimationRefs.CRAWL_RISE_ANIMATION_NAME,
                    1.0F
                );
            }
            return;
        }

        // Airborne: a time floor, not a height (see AIRBORNE_TICKS_BEFORE_JUMP). Needs vertical motion too, not just
        // !onGround, or flickering ground contact locks the mob in the held jump pose and it slides along frozen.
        var verticallyAirborne = Math.abs(razorClaw.getDeltaMovement().y) > AIRBORNE_VERTICAL_EPSILON;

        if (!razorClaw.onGround() && verticallyAirborne && !razorClaw.isUnderWater() && !isCrawling) {
            airborneTicks += tickGate.step();

            // Fire once, on the tick the count reaches the floor; re-dispatching restarts the clip and freezes it.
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
                    razorClaw,
                    RazorClawAnimationRefs.LAND_ANIMATION_NAME,
                    1.0F
                );
                jumpPlayed = false;
                airborneTicks = 0;
                return;
            }

            airborneTicks = 0;
        }

        // A posture one-shot is still playing: the gait waits (water ends it, the swim takes over).
        if (oneShotHoldTicks > 0 && !razorClaw.isUnderWater()) {
            return;
        }

        var isMovingOnGround = razorClaw.isMovingHorizontally.get() && razorClaw.onGround();
        Runnable animFunction;

        if (razorClaw.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(razorClaw));
            } else if (razorClaw.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    /**
     * Speed that stretches a crawl clip over the attack's synced length. Prone swings play the crawl clip, whose length
     * differs from the standing clip the attack was timed against; measured wrong, the clip ends early and the body
     * sags towards its bind pose for the rest of the swing.
     */
    private float crawlClipSpeed(RazorClaw razorClaw, String clipName) {
        var durationInTicks = razorClaw.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(razorClaw, clipName);

        // A missing clip must never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private float calculateAttackSpeed(RazorClaw razorClaw, AttackType attackType) {
        String animationName = null;

        if (attackType == RazorClaw.BITE)
            animationName = RazorClawAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == RazorClaw.CLAW)
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            animationName = RazorClawAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
        else if (attackType == RazorClaw.TAIL)
            animationName = RazorClawAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
        else if (attackType == RazorClaw.SWIM_ATTACK)
            animationName = RazorClawAnimationRefs.SWIM_ATTACK_ANIMATION_NAME;
        else if (attackType == RazorClawSweepAttack.ATTACK)
            animationName = RazorClawAnimationRefs.SPECIAL_ATTACK_SPIN_RIGHT_ANIMATION_NAME;
        else if (attackType == RazorClaw.QUICK)
            animationName = RazorClawAnimationRefs.ATTACK_QUICK_ANIMATION_NAME;
        else if (attackType == RazorClaw.CHARGE)
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            animationName = RazorClawAnimationRefs.SPECIAL_ATTACK_CHARGE_RIGHT_ANIMATION_NAME;

        var durationInTicks = razorClaw.attackDurationInTicks.get();

        // The flurry's duration covers all its repeats, but the clip restarts on every repeat: each play has to fit in
        // one repeat, or only the start of the clip is ever seen.
        if (attackType == RazorClaw.QUICK) {
            durationInTicks = quickTicksPerRepeat(razorClaw);
        }

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(razorClaw, animationName);

        // A missing clip must never NPE the render thread; see DroneAnimator.calculateAttackSpeed.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    /**
     * One flurry repeat as the server runs it. The server scales each repeat by the attack-speed buff (the dodge buff
     * makes it about 3 ticks, not 8), and the synced duration is repeats times that scaled length.
     */
    private static int quickTicksPerRepeat(RazorClaw razorClaw) {
        var durationInTicks = razorClaw.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return RazorClaw.QUICK_TICKS_PER_REPEAT;
        }

        return Math.max(1, durationInTicks / RazorClaw.QUICK_FLURRY_REPEATS);
    }
}
