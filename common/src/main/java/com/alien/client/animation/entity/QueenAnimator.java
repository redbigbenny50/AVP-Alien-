package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonSourceForm;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenBindManager;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.keyframe.AzKeyframeCallbacks;
import com.blib.api.client.animation.v1.keyframe.event.AzSoundKeyframeEvent;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import com.blib.api.common.dismemberment.v1.DismembermentManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

public class QueenAnimator extends AzEntityAnimator<Queen> {

    private static final String NAME = "queen";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private static final ResourceLocation LEFT_ARM_LIMB_ID = AlienResources.location("queen_left_arm");

    private static final ResourceLocation QUEEN_TAIL_LIMB_ID = AlienResources.location("queen_tail");

    private static final ResourceLocation RIGHT_ARM_LIMB_ID = AlienResources.location("queen_right_arm");

    private int previousAttackId = Integer.MIN_VALUE;

    /**
     * Edge detection for the scream; the id is bumped server-side each time she screams. Unset until the first look:
     * the id is not reset, so a new animator (tracking range, relog, resource reload) seeds it instead of replaying an
     * old scream.
     */
    private int previousScreamId = Integer.MIN_VALUE;

    private int screamHoldTicks;

    /** Lengths of the incapacitation one-shots, in ticks (see queen.animation.json). EmpressAnimator keeps its own. */
    private static final int INCAPACITATED_DROP_TICKS = 15;

    private static final int INCAPACITATED_RISE_TICKS = 53;

    private int incapacitatedHoldTicks;

    /**
     * Crawl-edge tracker for the posture transitions. Null until first observed so a mid-crawl load doesn't replay a
     * drop.
     */
    private Boolean previousCrawling;

    /**
     * Ticks a dig or posture one-shot still needs before anything else may dispatch. Without the hold, the next tick's
     * dispatch replaced the one-shot after one tick and it was never seen.
     */
    private int digOneShotHoldTicks = 0;

    /** Lengths of the dig one-shots, in ticks (see queen.animation.json). */
    private static final int DIG_DOWN_TICKS = 7;

    private static final int DIG_UP_TICKS = 15;

    private static final int DIG_STAND_START_TICKS = 5;

    private static final int DIG_STAND_STOP_TICKS = 5;

    private boolean previousDigging = false;

    private boolean previousStandDigging = false;

    private boolean previousIncapacitated = false;

    /**
     * The queen is both a molt destination (from a praetorian or crusher) and a molt source (into an empress). The
     * emerge-oriented two-selector form serves both: it plays the selected clip forwards when emerging and backwards
     * when cocooning, so the empress clip plays reversed as she wraps up.
     * <p>
     * Don't pass an enter selector: a third selector switches the tracker to "both halves authored" mode, which never
     * reverses anything.
     */
    private final CocoonAnimationStateTracker<Queen> cocoonAnimationStateTracker =
        new CocoonAnimationStateTracker<>(QueenAnimator::selectLoopAnimation, QueenAnimator::selectEmergeAnimation);

    public QueenAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Queen> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .setKeyframeCallbacks(
                    AzKeyframeCallbacks.<Queen>builder()
                        .setSoundKeyframeHandler(QueenAnimator::onSoundKeyframe)
                        .build()
                )
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Queen animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Queen> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.ROYAL);
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    @Override
    public void setCustomAnimations(Queen animatable, float partialTicks) {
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

        // Shackle bones keep tracking their world matrices so ShackleAnchorLayer can publish chain anchors. Which ones
        // show is decided by the renderer's bone-visibility filter: BLib resets each bone's hidden flag every frame.
        for (var shackleBone : new String[] { "gLeftArmShackle", "gRightArmShackle", "gNeckShackle" }) {
            var bone = bakedModel.getBoneOrNull(shackleBone);
            if (bone != null) {
                bone.setTrackingMatrices(true);
            }
        }
    }

    /**
     * The in-cocoon loop, which depends on which way she is molting. SOURCE_COCOONING means becoming an empress, a
     * different loop from the two she plays while arriving as a queen.
     */
    private static String selectLoopAnimation(Queen queen) {
        if (queen.cocoonState.get() == CocoonState.SOURCE_COCOONING) {
            return QueenAnimationRefs.MOLT_LOOP_EMPRESS_ANIMATION_NAME;
        }

        return queen.cocoonSourceForm.get() == CocoonSourceForm.CRUSHER
            ? QueenAnimationRefs.MOLTING_CRUSHER_ANIMATION_NAME
            : QueenAnimationRefs.MOLTING_PRAE_ANIMATION_NAME;
    }

    /**
     * The clip for the transformation in progress. The tracker reverses this while she is cocooning in, which is why
     * the empress clip is chosen here rather than through an enter selector. SOURCE_COCOONING is becoming an empress;
     * anything else is arriving as a queen from a crusher or praetorian.
     */
    private static String selectEmergeAnimation(Queen queen) {
        if (queen.cocoonState.get() == CocoonState.SOURCE_COCOONING) {
            return QueenAnimationRefs.MOLT_EMERGE_EMPRESS_ANIMATION_NAME;
        }

        return queen.cocoonSourceForm.get() == CocoonSourceForm.CRUSHER
            ? QueenAnimationRefs.EMERGE_CRUSHER_ANIMATION_NAME
            : QueenAnimationRefs.EMERGE_PRAE_ANIMATION_NAME;
    }

    private void runPassiveAnimations(Queen queen) {
        var dispatcher = queen.getAnimationDispatcher();

        // The scream outranks everything, as in EmpressAnimator: the stun it applies lasts as long as the clip, so
        // nothing may animate over it.
        var screamId = queen.screamId.get();

        if (previousScreamId == Integer.MIN_VALUE) {
            previousScreamId = screamId;
        } else if (screamId != previousScreamId) {
            previousScreamId = screamId;

            if (screamId > 0) {
                dispatcher.screamAttack();
                screamHoldTicks = com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenScreamDefense.SCREAM_DURATION_TICKS;
                return;
            }
        }

        // SCREAM_DURATION_TICKS is the same value the stun uses, so the pose holds for exactly as long as she screams.
        if (screamHoldTicks > 0) {
            screamHoldTicks -= tickGate.step();
            return;
        }

        // Incapacitated (defeat collapse) outranks everything below, hibernation included. Driven off the synced flag:
        // a one-shot drop on the rising edge, the loop while down, a one-shot rise on the falling edge.
        boolean incapacitatedNow = queen.isIncapacitated();
        if (incapacitatedNow && !previousIncapacitated) {
            dispatcher.incapacitatedDrop();
            previousIncapacitated = true;
            incapacitatedHoldTicks = INCAPACITATED_DROP_TICKS;
            return;
        }
        if (!incapacitatedNow && previousIncapacitated) {
            dispatcher.incapacitatedRise();
            previousIncapacitated = false;
            incapacitatedHoldTicks = INCAPACITATED_RISE_TICKS;
            return;
        }
        // Let the drop (0.75 s) and the rise (2.6 s) play out before the loop or the idle replaces them.
        if (incapacitatedHoldTicks > 0) {
            incapacitatedHoldTicks -= tickGate.step();
            return;
        }
        if (incapacitatedNow) {
            dispatcher.incapacitated();
            return;
        }

        // Straining against the chains only while fully bound (FULLY_BOUND_CHAINS+) but not yet inhibited or riding her
        // chained eggsack; a subdued captive does not strain.
        if (
            queen.bindChainCount.get() >= QueenBindManager.FULLY_BOUND_CHAINS
                && !queen.isInhibited()
                && !queen.isRidingOvipositor()
        ) {
            dispatcher.boundStruggle();
            return;
        }

        if (queen.isHibernating.get()) {
            dispatcher.hibernate();
            return;
        }

        // Let a dig one-shot finish before anything else takes the track. Higher-priority states (incapacitated,
        // bound struggle, hibernate) sit above this and still interrupt.
        if (digOneShotHoldTicks > 0) {
            digOneShotHoldTicks -= tickGate.step();
            return;
        }

        // Vertical dig: digdown one-shot on start, digging loop while descending, digup one-shot on stop. Driven off
        // the synced flag because the digging state is server-only.
        boolean diggingNow = queen.isDiggingSynced.get();
        if (diggingNow && !previousDigging) {
            dispatcher.digDown();
            previousDigging = true;
            digOneShotHoldTicks = DIG_DOWN_TICKS;
            return;
        }
        if (!diggingNow && previousDigging) {
            dispatcher.digUp();
            previousDigging = false;
            digOneShotHoldTicks = DIG_UP_TICKS;
            return;
        }
        if (diggingNow) {
            dispatcher.digging();
            return;
        }

        // Founding stand-dig, where she carves her own chamber: same edge-driven triptych off its own synced flag.
        boolean standDiggingNow = queen.standDiggingSynced.get();
        if (standDiggingNow && !previousStandDigging) {
            dispatcher.digStandStart();
            previousStandDigging = true;
            digOneShotHoldTicks = DIG_STAND_START_TICKS;
            return;
        }
        if (!standDiggingNow && previousStandDigging) {
            dispatcher.digStandStop();
            previousStandDigging = false;
            digOneShotHoldTicks = DIG_STAND_STOP_TICKS;
            return;
        }
        if (standDiggingNow) {
            dispatcher.standDigging();
            return;
        }

        // Crawl posture transitions, edge-driven like the dig triptychs. A leg-loss collapse plays the same drop clip
        // at double speed with half the hold. Above the attack block so a posture change pre-empts a swing; the server
        // blocks new attacks for the same window.
        boolean crawlingNow = queen.getCrawlingManager().isCrawling();
        if (previousCrawling == null) {
            previousCrawling = crawlingNow;
        } else if (crawlingNow != previousCrawling) {
            previousCrawling = crawlingNow;
            if (crawlingNow) {
                var collapse = queen.getCrawlingManager().isLegForcedCrawl();
                dispatcher.crawlDrop(collapse ? 2.0F : 1.0F);
                digOneShotHoldTicks = collapse
                    ? Math.max(1, QueenAnimationRefs.CRAWL_DROP_TICKS / 2)
                    : QueenAnimationRefs.CRAWL_DROP_TICKS;
            } else {
                dispatcher.crawlRise();
                digOneShotHoldTicks = QueenAnimationRefs.CRAWL_RISE_TICKS;
            }
            return;
        }

        var attackType = queen.attackType.get();
        var attackId = queen.attackId.get();

        if (!attackType.isNone()) {
            if (attackId != previousAttackId) {
                var animationName = selectAttackAnimation(queen, attackType, attackId);
                var speed = calculateAttackSpeed(queen, animationName);

                if (animationName == null) {
                    previousAttackId = attackId;
                    return;
                    // Posture first, as on every caste: underwater she has one bite clip, and the standing limb clips
                    // would look wrong.
                } else if (queen.isUnderWater()) {
                    dispatcher.swimAttack();
                } else if (attackType == Queen.SWIPE_DOWN) {
                    dispatcher.swipeDownAttack(animationName, speed);
                } else if (attackType == Queen.BACKHAND) {
                    dispatcher.backhandAttack(animationName, speed);
                } else if (attackType == Queen.TAIL_STRIKE) {
                    dispatcher.tailStrikeAttack(animationName, speed);
                } else if (attackType == Queen.CRAWL_ATTACK) {
                    dispatcher.crawlAttack(speed);
                } else if (attackType == Queen.HEAD_RAM) {
                    dispatcher.headRamAttack(speed);
                } else if (attackType == Queen.CRAWL_BITE) {
                    dispatcher.crawlBiteAttack(speed);
                } else if (attackType == Queen.BITE) {
                    dispatcher.biteAttack(speed);
                }

                previousAttackId = attackId;
            }
            return;
        }

        // On a wall or ceiling, or dropping from one: the climb owns the body track (crawl / crawl.idle, then land or
        // crawl.rise on touchdown). Attacks and lunges above still win.
        if (com.alien.client.animation.XenomorphClimbAnimation.tick(queen, this)) {
            return;
        }

        var isMovingOnGround = queen.isMovingHorizontally.get() && queen.onGround();
        var isCrawling = queen.getCrawlingManager().isCrawling();
        Runnable animFunction;

        if (queen.getOvipositorManager().hasOvipositor()) {
            animFunction = dispatcher::sitOnOvipositor;
        } else if (queen.isUnderWater()) {
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (isCrawling) {
                animFunction = () -> dispatcher.crawl(AzAlienAnimationUtil.crawlAnimationSpeed(queen));
            } else if (queen.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = isCrawling ? dispatcher::crawlIdle : dispatcher::idle;
        }

        animFunction.run();
    }

    private float calculateAttackSpeed(Queen queen, String animationName) {
        var durationInTicks = queen.attackDurationInTicks.get();

        if (animationName == null || durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(queen, animationName);

        // A missing clip must never NPE the render thread. getAnimation returns null for a clip the loader discarded,
        // and one bad Molang expression discards the whole clip.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }

    private String selectAttackAnimation(Queen queen, AttackType attackType, int attackId) {
        if (attackType == Queen.CRAWL_ATTACK) {
            // Mirrored pair, same length - the right clip stands in for both when measuring.
            return QueenAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
        }

        if (attackType == Queen.HEAD_RAM) {
            return QueenAnimationRefs.ATTACK_HEADRAM_ANIMATION_NAME;
        }

        if (attackType == Queen.BITE) {
            return QueenAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
        }

        if (attackType == Queen.CRAWL_BITE) {
            return QueenAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
        }
        if (attackType == Queen.SWIPE_DOWN) {
            return chooseArmAnimation(
                queen,
                attackId,
                QueenAnimationRefs.LEFT_SWIPE_DOWN_ANIMATION_NAME,
                QueenAnimationRefs.RIGHT_SWIPE_DOWN_ANIMATION_NAME
            );
        } else if (attackType == Queen.BACKHAND) {
            return chooseArmAnimation(
                queen,
                attackId,
                QueenAnimationRefs.LEFT_BACKHAND_ANIMATION_NAME,
                QueenAnimationRefs.RIGHT_BACKHAND_ANIMATION_NAME
            );
        } else if (attackType == Queen.TAIL_STRIKE) {
            return chooseTailAnimation(
                queen,
                attackId,
                QueenAnimationRefs.LEFT_TAIL_STRIKE_ANIMATION_NAME,
                QueenAnimationRefs.RIGHT_TAIL_STRIKE_ANIMATION_NAME
            );
        }

        return null;
    }

    private String chooseArmAnimation(Queen queen, int attackId, String leftAnimationName, String rightAnimationName) {
        var leftArmAttached = !DismembermentManager.isDetached(queen, LEFT_ARM_LIMB_ID);
        var rightArmAttached = !DismembermentManager.isDetached(queen, RIGHT_ARM_LIMB_ID);

        if (leftArmAttached && !rightArmAttached) {
            return leftAnimationName;
        }

        if (rightArmAttached && !leftArmAttached) {
            return rightAnimationName;
        }

        if (!leftArmAttached) {
            return null;
        }

        return chooseAlternatingAnimation(attackId, leftAnimationName, rightAnimationName);
    }

    private String chooseTailAnimation(Queen queen, int attackId, String leftAnimationName, String rightAnimationName) {
        if (DismembermentManager.isDetached(queen, QUEEN_TAIL_LIMB_ID)) {
            return null;
        }

        return chooseAlternatingAnimation(attackId, leftAnimationName, rightAnimationName);
    }

    private String chooseAlternatingAnimation(int attackId, String leftAnimationName, String rightAnimationName) {
        return (attackId & 1) == 0 ? leftAnimationName : rightAnimationName;
    }

    // ---- Chain-strain audio ---------------------------------------------------------------------------------

    /** Keyframe effect name in bound_struggle; see queen.animation.json. */
    private static final String CHAIN_STRUGGLE_KEYFRAME = "queen_chain_struggle";

    /**
     * Which of the two chain clips plays next, per queen. Keyed weakly so a despawned queen drops out on its own. The
     * keyframe callback is static and only gets the queen, so the toggle is looked up by queen here (each queen also
     * has her own animator instance).
     */
    private static final Map<Queen, Boolean> CHAIN_SOUND_TOGGLE = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Fires from the sound keyframe at tick 0 of bound_struggle, so the two chain clips alternate on every loop
     * restart. Keyframes run client-side, so this plays a local sound at her position on each client.
     */
    private static void onSoundKeyframe(AzSoundKeyframeEvent<Queen> event) {
        if (!CHAIN_STRUGGLE_KEYFRAME.equals(event.getKeyframeData().getSound())) {
            return;
        }
        var queen = event.getAnimatable();
        var level = queen.level();
        if (!level.isClientSide) {
            return;
        }
        var playFirst = !Boolean.TRUE.equals(CHAIN_SOUND_TOGGLE.get(queen));
        CHAIN_SOUND_TOGGLE.put(queen, playFirst);
        var sound = playFirst
            ? AlienSoundEvents.ENTITY_QUEEN_CHAIN_STRUGGLE_1.get()
            : AlienSoundEvents.ENTITY_QUEEN_CHAIN_STRUGGLE_2.get();
        level.playLocalSound(
            queen.getX(),
            queen.getY(),
            queen.getZ(),
            sound,
            SoundSource.HOSTILE,
            1.0F,
            1.0F,
            false
        );
    }
}
