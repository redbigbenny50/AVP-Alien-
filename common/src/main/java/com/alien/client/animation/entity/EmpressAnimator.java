package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.EmpressAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenScreamDefense;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class EmpressAnimator extends AzEntityAnimator<Empress> {

    private static final String NAME = "empress";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private int previousAttackId = Integer.MIN_VALUE;

    /**
     * Crawl-edge tracker for the posture transitions. Null until first observed so a mid-crawl load doesn't replay a
     * drop.
     */
    private Boolean previousCrawling;

    /** How long the sit/getoff one-shots own the track: both clips are 1.5 s (30 ticks) in empress.animation.json. */
    private static final int SACK_TRANSITION_TICKS = 30;

    /** Ticks the current crawl transition one-shot still owns the track. */
    private int crawlOneShotHoldTicks;

    /**
     * Explicit selectors: the no-arg tracker's "molting" loop doesn't exist in this art. Emerge-oriented, since she is
     * only ever a molt destination; the tracker reverses the emerge for the cocooning half.
     */
    private final CocoonAnimationStateTracker<Empress> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        empress -> EmpressAnimationRefs.MOLT_LOOP_ANIMATION_NAME,
        empress -> EmpressAnimationRefs.MOLT_EMERGE_ANIMATION_NAME
    );

    /**
     * Edge detection for the scream; the id is bumped server-side each time she screams. Unset until the first look:
     * the id is not reset, so a new animator (tracking range, relog, resource reload) seeds it instead of replaying an
     * old scream.
     */
    private int previousScreamId = Integer.MIN_VALUE;

    private int screamHoldTicks;

    /**
     * Her sack is a three-stage sequence (the queen has one loop): sit as the sack appears, the loop while on it, and
     * getoff if she leaves it. Edge-detected on hasOvipositor so each one-shot fires once instead of restarting.
     */
    private Boolean previousHasOvipositor;

    private int sackOneShotHoldTicks;

    public EmpressAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Empress> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Empress animatable) {
        return ANIMATION;
    }

    /** Spring physics on the tail via the BLib pose system; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Empress> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.ROYAL);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    @Override
    public void setCustomAnimations(Empress animatable, float partialTicks) {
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

        var bakedModel = context().boneCache().getBakedModel();
        var eggSack = bakedModel.getBoneOrNull("root2");

        if (eggSack != null) {
            eggSack.setHidden(true);
        }
    }

    private void runPassiveAnimations(Empress empress) {
        var dispatcher = empress.getAnimationDispatcher();

        // The scream outranks everything: its stun lasts exactly as long as the clip.
        var screamId = empress.screamId.get();

        if (previousScreamId == Integer.MIN_VALUE) {
            previousScreamId = screamId;
        } else if (screamId != previousScreamId) {
            previousScreamId = screamId;

            if (screamId > 0) {
                dispatcher.screamAttack();
                screamHoldTicks = QueenScreamDefense.SCREAM_DURATION_TICKS;
                return;
            }
        }

        // Incapacitated outranks everything below. Edge-triggered like the queen's: drop once, loop while down, rise
        // once.
        var downNow = empress.isIncapacitated();
        if (downNow && !previousIncapacitated) {
            previousIncapacitated = true;
            dispatcher.incapacitatedDrop();
            incapacitatedHoldTicks = INCAPACITATED_DROP_TICKS;
            return;
        }
        if (!downNow && previousIncapacitated) {
            previousIncapacitated = false;
            dispatcher.incapacitatedRise();
            incapacitatedHoldTicks = INCAPACITATED_RISE_TICKS;
            return;
        }
        if (incapacitatedHoldTicks > 0) {
            incapacitatedHoldTicks -= tickGate.step();
            return;
        }
        if (downNow) {
            dispatcher.incapacitated();
            return;
        }

        // Digging: same shape as the queen's, one-shots on the edges and a loop between. Driven off isDiggingSynced,
        // since the digging state itself is server-only.
        var diggingNow = empress.isDiggingSynced.get();
        if (diggingNow && !previousDigging) {
            previousDigging = true;
            dispatcher.digDown();
            digOneShotHoldTicks = DIG_DOWN_TICKS;
            return;
        }
        if (!diggingNow && previousDigging) {
            previousDigging = false;
            dispatcher.digUp();
            digOneShotHoldTicks = DIG_UP_TICKS;
            return;
        }
        if (digOneShotHoldTicks > 0) {
            digOneShotHoldTicks -= tickGate.step();
            return;
        }
        if (diggingNow) {
            dispatcher.digging();
            return;
        }

        // The carve: same edge-driven triptych off its own synced flag (plant, stand-dig loop, pull-out), set by
        // CarveSiteWork.
        var standDiggingNow = empress.isStandDigging();
        if (standDiggingNow && !previousStandDigging) {
            previousStandDigging = true;
            dispatcher.digStandStart();
            digOneShotHoldTicks = DIG_STAND_START_TICKS;
            return;
        }
        if (!standDiggingNow && previousStandDigging) {
            previousStandDigging = false;
            dispatcher.digStandStop();
            digOneShotHoldTicks = DIG_STAND_STOP_TICKS;
            return;
        }
        if (standDiggingNow) {
            dispatcher.standDigging();
            return;
        }

        if (screamHoldTicks > 0) {
            screamHoldTicks -= tickGate.step();
            return;
        }

        // Sack transitions: blocking one-shots, like the crawl pair below.
        if (sackOneShotHoldTicks > 0) {
            sackOneShotHoldTicks -= tickGate.step();
            return;
        }

        var hasOvipositor = empress.getEmpressOvipositorManager().hasOvipositor();

        if (previousHasOvipositor == null) {
            previousHasOvipositor = hasOvipositor;
        } else if (previousHasOvipositor != hasOvipositor) {
            previousHasOvipositor = hasOvipositor;

            if (hasOvipositor) {
                dispatcher.sitOntoOvipositor();
            } else {
                dispatcher.getOffOvipositor();
            }

            sackOneShotHoldTicks = SACK_TRANSITION_TICKS;
            return;
        }

        // Crawl posture transitions, edge-driven off the synced crawl flag; a leg-loss collapse plays the drop clip at
        // double speed with half the hold. Above the attack block so a posture change pre-empts a swing; the server
        // blocks new attacks for the same window.
        if (crawlOneShotHoldTicks > 0) {
            crawlOneShotHoldTicks -= tickGate.step();
            return;
        }
        boolean crawlingNow = empress.getCrawlingManager().isCrawling();
        if (previousCrawling == null) {
            previousCrawling = crawlingNow;
        } else if (crawlingNow != previousCrawling) {
            previousCrawling = crawlingNow;
            if (crawlingNow) {
                var collapse = empress.getCrawlingManager().isLegForcedCrawl();
                dispatcher.crawlDrop(collapse ? 2.0F : 1.0F);
                crawlOneShotHoldTicks = collapse
                    ? Math.max(1, EmpressAnimationRefs.CRAWL_DROP_TICKS / 2)
                    : EmpressAnimationRefs.CRAWL_DROP_TICKS;
            } else {
                dispatcher.crawlRise();
                crawlOneShotHoldTicks = EmpressAnimationRefs.CRAWL_RISE_TICKS;
            }
            return;
        }

        var attackType = empress.attackType.get();
        var attackId = empress.attackId.get();

        if (!attackType.isNone()) {
            if (attackId != previousAttackId) {
                var speed = calculateAttackSpeed(empress, attackType);

                // Posture first. Underwater the claws are one both-arms clip with the bite as fallback; crawling uses
                // the crawl
                // clips or the body snaps upright for the swing.
                if (attackType == Empress.SWIM_CLAWS)
                    dispatcher.swimClawsAttack();
                else if (empress.isUnderWater())
                    dispatcher.swimBiteAttack();
                else if (attackType == Empress.CRAWL_BITE)
                    dispatcher.crawlBiteAttack(speed);
                else if (attackType == Empress.CRAWL_ATTACK)
                    dispatcher.crawlAttack(speed);
                else if (attackType == Empress.HEAD_RAM)
                    dispatcher.headRamAttack(speed);
                else if (attackType == Empress.BITE)
                    dispatcher.biteAttack(speed);
                else if (attackType == Empress.SWIPE_DOWN)
                    dispatcher.swipeDownAttack(speed);
                else if (attackType == Empress.BACKHAND)
                    dispatcher.backhandAttack(speed);
                else if (attackType == Empress.TAIL_STRIKE)
                    dispatcher.tailStrikeAttack(speed);

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one, the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(empress, this)) {
            return;
        }

        var isMovingOnGround = empress.isMovingHorizontally.get() && empress.onGround();
        var isCrawling = empress.getCrawlingManager().isCrawling();
        Runnable animFunction;

        if (hasOvipositor) {
            animFunction = dispatcher::sitOnOvipositor;
        } else if (empress.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(empress));
            } else if (empress.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlHold : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Empress empress, AttackType attackType) {
        String animationName = null;

        if (attackType == Empress.SWIPE_DOWN)
            // Mirrored pair of the same length; the right clip stands in for both.
            animationName = EmpressAnimationRefs.SWIPEDOWN_RIGHT_ANIMATION_NAME;
        else if (attackType == Empress.BACKHAND)
            animationName = EmpressAnimationRefs.BACKHAND_RIGHT_ANIMATION_NAME;
        else if (attackType == Empress.TAIL_STRIKE)
            animationName = EmpressAnimationRefs.TAILSTRIKE_RIGHT_ANIMATION_NAME;

        else if (attackType == Empress.BITE)
            animationName = EmpressAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Empress.CRAWL_BITE)
            animationName = EmpressAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
        else if (attackType == Empress.CRAWL_ATTACK)
            animationName = EmpressAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        else if (attackType == Empress.HEAD_RAM)
            animationName = EmpressAnimationRefs.ATTACK_HEADRAM_ANIMATION_NAME;
        else if (attackType == Empress.SWIM_CLAWS)
            animationName = EmpressAnimationRefs.SWIM_ATTACK_CLAWS_ANIMATION_NAME;

        var durationInTicks = empress.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(empress, animationName);

        // A missing clip must never NPE the render thread: getAnimation returns null for a clip the loader discarded
        // (one bad Molang expression drops the whole clip).
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    /**
     * Lengths of the empress's dig and incapacitation one-shots, in ticks (see empress.animation.json). The same values
     * as the queen's today, but kept separately: each matches its own clip file.
     */
    private static final int DIG_DOWN_TICKS = 7;

    private static final int DIG_UP_TICKS = 15;

    private static final int DIG_STAND_START_TICKS = 5;

    private static final int DIG_STAND_STOP_TICKS = 5;

    private static final int INCAPACITATED_DROP_TICKS = 15;

    private static final int INCAPACITATED_RISE_TICKS = 53;

    private boolean previousDigging;

    private boolean previousStandDigging;

    private boolean previousIncapacitated;

    private int digOneShotHoldTicks;

    private int incapacitatedHoldTicks;
}
