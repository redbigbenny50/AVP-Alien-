package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.pose.locomotion.AzPlantedFeet;

import java.util.function.Predicate;

/**
 * Procedural planted limbs for the xenomorph castes, using BLib's {@link AzPlantedFeet} as the facehugger does
 * ({@link FacehuggerPlantedFeet}). Each caste picks a {@link Profile}. Three sets, one at a time: four limbs on a wall
 * or ceiling (diagonal pairs), two legs walking upright, and four limbs on all fours on the ground. Limbs rest where
 * the playing clip puts them and step when left too far behind; the clip takes back over for lunges, molts, nets,
 * sleep, death and attacks on a surface. Toggled per player with {@code /avp plantedfeet on|off} (off by default).
 */
public final class XenomorphPlantedLimbs {

    /** The pose modifier id for the four limbs on a wall or ceiling. */
    public static final String ID = "avp_alien:xeno_planted_limbs";

    /** The pose modifier id for the two legs walking upright. */
    public static final String WALK_ID = "avp_alien:xeno_planted_legs";

    /** The pose modifier id for the four limbs on all fours on the ground. */
    public static final String QUAD_ID = "avp_alien:xeno_planted_quad";

    private static final double FADE_IN_TICKS = 4.0D;

    private static final double FADE_OUT_TICKS = 3.0D;

    private static final String ACTIVE_KEY = "avp_alien:xeno_planted_limbs_active";

    private static final String WALK_ACTIVE_KEY = "avp_alien:xeno_planted_legs_active";

    private static final String QUAD_ACTIVE_KEY = "avp_alien:xeno_planted_quad_active";

    private static final String AIRBORNE_KEY = "avp_alien:xeno_planted_legs_airborne";

    /**
     * How long the body must be airborne before the walking legs go back to the clip. Matches the animators' jump dial
     * (AIRBORNE_TICKS_BEFORE_JUMP / AIRBORNE_VERTICAL_EPSILON): ground contact flickers on stairs, slabs and resin
     * ribs.
     */
    private static final int AIRBORNE_TICKS_BEFORE_RELEASE = 3;

    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08D;

    private static final String PACE_KEY = "avp_alien:xeno_planted_pace";

    /**
     * Slowest and fastest the walk and run clips may play to match the body ({@link #pace}). Below 0.4 a walk reads as
     * slow motion; above 1.75 the legs blur.
     */
    private static final float PACE_MIN = 0.4f;

    private static final float PACE_MAX = 1.75f;

    /** How much of the way to the wanted pace the clip's speed goes each game tick. */
    private static final float PACE_EASE = 0.3f;

    private XenomorphPlantedLimbs() {}

    /**
     * One caste's limb settings. Tip offsets are Blockbench pixels from the last bone's pivot in the caste's geo space;
     * distances are blocks.
     *
     * @param climbs      whether it has the wall and ceiling set (the boiler does not)
     * @param allFours    whether it ever goes on all fours on the ground, and so has the four-limb ground set
     * @param handTipX    the palm, sideways from the LEFT forearm's pivot (mirrored for the right)
     * @param handTipY    the palm, down the forearm
     * @param handTipZ    the palm, forward or back
     * @param footTipX    the ankle's end, sideways from the LEFT ankle's pivot (mirrored for the right)
     * @param footTipY    the ankle's end, down the ankle
     * @param footTipZ    the ankle's end, forward or back
     * @param size        scale against the drone for strides, reaches, lifts, claw bite and rest distance
     * @param slowerSteps ticks added to both ends of every step's length (heavier bodies step slower)
     * @param walkPace    ground the walk clip covers per tick, played as authored; re-measure if the clip changes
     * @param runPace     the same for the run clip
     */
    public record Profile(
        boolean climbs,
        boolean allFours,
        float handTipX,
        float handTipY,
        float handTipZ,
        float footTipX,
        float footTipY,
        float footTipZ,
        float size,
        float slowerSteps,
        float walkPace,
        float runPace
    ) {

        /** Drone and warrior: one rig. Palm about nine pixels down the forearm, ankle eight pixels long. */
        public static final Profile STANDARD = new Profile(
            true,
            false,
            0.35f,
            -9.0f,
            0.3f,
            0.0f,
            -8.0f,
            0.0f,
            1.0f,
            0.0f,
            // Walk: the foot travels 1.24 blocks on the ground in a 30-tick clip. Run: 1.83 in 16.7.
            0.083f,
            0.220f
        );

        /** Runner, prowler, burster: the drone's rig, but their walk, run and idle clips are on all fours. */
        public static final Profile QUADRUPED = new Profile(
            true,
            true,
            0.35f,
            -9.0f,
            0.3f,
            0.0f,
            -8.0f,
            0.0f,
            1.0f,
            0.0f,
            // Walk: 0.98 blocks in a 20-tick clip. Run: 1.46 in 10.
            0.098f,
            0.293f
        );

        /**
         * The spitter: the same rig a pixel taller (a nine-pixel ankle). Upright or on all fours depending on what it
         * does.
         */
        public static final Profile SPITTER = new Profile(
            true,
            true,
            0.35f,
            -9.0f,
            0.3f,
            0.0f,
            -9.0f,
            0.0f,
            1.0f,
            0.0f,
            // Walk: 1.29 blocks in a 30-tick clip. Run (on all fours): 1.53 in 10.
            0.086f,
            0.307f
        );

        /** The boiler: the drone's legs and no wall set, since boilers never climb. */
        public static final Profile BOILER = new Profile(
            false,
            false,
            0.35f,
            -9.0f,
            0.3f,
            0.0f,
            -8.0f,
            0.0f,
            1.0f,
            0.0f,
            // The drone's clips: 1.24 blocks in 30 ticks, 1.83 in 16.7.
            0.083f,
            0.220f
        );

        /**
         * The praetorian: palm fifteen pixels down the forearm, ankle ten pixels long. Leg 1.43 times the drone's, arm
         * 1.59, so scaled by 1.45 and a tick slower per step. It climbs walls only; the climbing code decides that.
         */
        public static final Profile PRAETORIAN = new Profile(
            true,
            false,
            0.3f,
            -15.0f,
            0.1f,
            0.5f,
            -10.0f,
            -0.5f,
            1.45f,
            1.0f,
            // Walk: the foot travels 1.82 blocks on the ground, the clip is 30 ticks. Run: 2.79 in 16.7.
            0.121f,
            0.335f
        );
    }

    /**
     * Registers the modifiers, at weight 0 until switched on. Called from the animator's registerPoseModifiers.
     *
     * @param modifiers the animator's modifiers
     * @param profile   the caste's settings
     * @param <T>       the caste
     */
    public static <T extends Xenomorph> void register(AzPoseModifierRegistry<T> modifiers, Profile profile) {
        var k = profile.size();
        var slow = profile.slowerSteps();

        if (profile.climbs()) {
            modifiers.add(
                ID,
                AzPlantedFeet.<T>builder()
                    // Set A: left hand, right foot. The end bone (hand, foot) is held steady while planted.
                    // reach(ahead, behind) in blocks: hands 0.65 / 0.25, feet 0.55 / 0.30 - about all the leg has. Keep
                    // each pair's sum close (0.90 vs 0.85) or hands and feet fall out of step.
                    .leg(0, profile.handTipX(), profile.handTipY(), profile.handTipZ(), "gLeftShoulder", "gLeftBicep", "gLeftForearm")
                    .endBone("gLeftHand")
                    .reach(0.65f * k, 0.25f * k)
                    .leg(0, -profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gRightLeg", "gRightShin", "gRightAnkle")
                    .endBone("gRightFoot")
                    .reach(0.55f * k, 0.30f * k)
                    // Set B: right hand, left foot.
                    .leg(1, -profile.handTipX(), profile.handTipY(), profile.handTipZ(), "gRightShoulder", "gRightBicep", "gRightForearm")
                    .endBone("gRightHand")
                    .reach(0.65f * k, 0.25f * k)
                    .leg(1, profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gLeftLeg", "gLeftShin", "gLeftAnkle")
                    .endBone("gLeftFoot")
                    .reach(0.55f * k, 0.30f * k)
                    // Rest where the crawl clip has them, followed over about eight ticks, at most 0.4 blocks off the
                    // face.
                    .restFromClip(8.0f, 0.4f * k)
                    // How far the claws sink into the held face, in blocks. 0.09 is about a pixel and a half; past
                    // about 0.11 the fingers go in too.
                    .clawBite(0.09f * k)
                    // Strides grow with speed; a limb may drift 0.2 to 0.4 blocks sideways from its place before it
                    // steps.
                    .triggerDistance(0.2f * k)
                    .stride(3.0f, 0.4f * k)
                    // A reach takes half as long as the hold after it (2 to 7 ticks) and eases in and out.
                    .stepShare(0.5f)
                    .smoothSteps()
                    .stepHeight(0.2f * k)
                    .stepTicks(2.0f + slow, 7.0f + slow)
                    // The face under each limb: searched from 0.6 blocks out from the held face to 1.1 blocks in past
                    // it.
                    .probe(0.6f * k, 1.1f)
                    .maxDistance(48.0)
                    .build()
            ).defaultWeight(0.0D);
        }

        if (profile.allFours()) {
            modifiers.add(
                QUAD_ID,
                AzPlantedFeet.<T>builder()
                    // Set A: left hand, right foot; set B: right hand, left foot - a trot, the wall set's pairs.
                    .leg(0, profile.handTipX(), profile.handTipY(), profile.handTipZ(), "gLeftShoulder", "gLeftBicep", "gLeftForearm")
                    .endBone("gLeftHand")
                    .leg(0, -profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gRightLeg", "gRightShin", "gRightAnkle")
                    .endBone("gRightFoot")
                    .leg(1, -profile.handTipX(), profile.handTipY(), profile.handTipZ(), "gRightShoulder", "gRightBicep", "gRightForearm")
                    .endBone("gRightHand")
                    .leg(1, profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gLeftLeg", "gLeftShin", "gLeftAnkle")
                    .endBone("gLeftFoot")
                    // The rest matches the walking legs below, so the four-limb gait steps and finds the ground the
                    // same way.
                    .restFromClip(6.0f, 0.25f * k)
                    .triggerDistance(0.2f * k)
                    .stride(5.0f, 0.55f * k)
                    .stepHeight(0.25f * k)
                    .stepTicks(2.0f + slow, 6.0f + slow)
                    // In step with the walk or run clip; see the walking legs below.
                    .clipTimed()
                    // In the run clip's leap all four leave the ground with the body, then land on their holds again.
                    .clipFlight()
                    .smoothSteps()
                    .probe(1.2f, 1.0f)
                    .maxDistance(48.0)
                    .build()
            ).defaultWeight(0.0D);
        }

        modifiers.add(
            WALK_ID,
            AzPlantedFeet.<T>builder()
                .leg(0, profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gLeftLeg", "gLeftShin", "gLeftAnkle")
                .endBone("gLeftFoot")
                .leg(1, -profile.footTipX(), profile.footTipY(), profile.footTipZ(), "gRightLeg", "gRightShin", "gRightAnkle")
                .endBone("gRightFoot")
                // Rest where the walk, run or idle clip has the ankles, followed over about six ticks, at most 0.25
                // blocks up.
                .restFromClip(6.0f, 0.25f * k)
                // Stride grows from 0.2 blocks standing to 0.55 walking; a quarter-block lift clears a slab or a stair
                // lip.
                .triggerDistance(0.2f * k)
                .stride(5.0f, 0.55f * k)
                .stepHeight(0.25f * k)
                .stepTicks(2.0f + slow, 6.0f + slow)
                // A foot lifts and lands when the walk or run clip's does, so the steps stay in time with the body bob.
                .clipTimed()
                .smoothSteps()
                // The ground under each foot: from 1.2 blocks above (over a block it is stepping onto) to a block
                // below.
                .probe(1.2f, 1.0f)
                .maxDistance(48.0)
                .build()
        ).defaultWeight(0.0D);
    }

    /**
     * Called every frame from the animator: fades each set of limbs in while it applies, out otherwise.
     *
     * @param context     the animation context
     * @param xeno        the xenomorph
     * @param profile     the caste's settings, as registered
     * @param posedByClip true while the animator is playing a pose that must stay exact (molt, cocoon)
     * @param <T>         the caste
     */
    public static <T extends Xenomorph> void update(
        AzAnimationContext<T> context,
        T xeno,
        Profile profile,
        boolean posedByClip
    ) {
        update(context, xeno, profile, posedByClip, x -> profile.allFours());
    }

    /**
     * {@link #update(AzAnimationContext, Xenomorph, Profile, boolean)} for a caste that is on all fours only some of
     * the time (the spitter).
     *
     * @param context     the animation context
     * @param xeno        the xenomorph
     * @param profile     the caste's settings, as registered
     * @param posedByClip true while the animator is playing a pose that must stay exact (molt, cocoon)
     * @param onAllFours  true while it stands, walks or runs on all fours on the ground (ignored for a profile without
     *                    {@link Profile#allFours})
     * @param <T>         the caste
     */
    public static <T extends Xenomorph> void update(
        AzAnimationContext<T> context,
        T xeno,
        Profile profile,
        boolean posedByClip,
        Predicate<T> onAllFours
    ) {
        var able = FacehuggerPlantedFeet.isEnabled() && !posedByClip && canPlant(xeno);

        // Counted every frame, whatever else is true, so the count is never stale.
        var groundBound = isGroundBound(context, xeno);

        if (profile.climbs()) {
            fade(context, ID, ACTIVE_KEY, able && shouldPlantOnSurface(xeno));
        }

        var onGround = able && groundBound && shouldPlantWalking(xeno);
        var quad = profile.allFours() && onAllFours.test(xeno);
        // On all fours the hands join in - except mid-attack, when the swing has an arm and the feet carry on alone.
        var quadLimbs = onGround && quad && xeno.attackType.get().isNone();

        if (profile.allFours()) {
            fade(context, QUAD_ID, QUAD_ACTIVE_KEY, quadLimbs);
        }

        fade(context, WALK_ID, WALK_ACTIVE_KEY, onGround && !quadLimbs);
    }

    /**
     * How fast to play the walk or run clip so its steps match the ground the body covers. With feet timed to the clip,
     * a body slower than the clip takes tiny steps; faster, it slides. Faster: speed up to {@link #PACE_MAX}. Slower
     * with planted feet: slow by the square root of the ratio (steps also shorten). Slower without: slow by the whole
     * ratio. Both clamp at {@link #PACE_MIN}. Eased each tick; reset when the gait changes or the body has just set
     * off.
     *
     * @param context the animation context
     * @param xeno    the xenomorph
     * @param profile the caste's settings
     * @param running true for the run clip, false for a walk clip (walk, walk carry)
     * @param <T>     the caste
     * @return the playback speed, 1 as authored
     */
    public static <T extends Xenomorph> float pace(
        AzAnimationContext<T> context,
        T xeno,
        Profile profile,
        boolean running
    ) {
        var natural = (running ? profile.runPace() : profile.walkPace()) * xeno.getScale();

        if (!(natural > 1.0E-4f)) {
            return 1.0f;
        }

        var dx = xeno.getX() - xeno.xo;
        var dz = xeno.getZ() - xeno.zo;
        var ratio = (float) Math.sqrt(dx * dx + dz * dz) / natural;
        // Planted feet shorten their steps as well as slowing them; feet that just play the clip can only slow it.
        var shortens = ratio < 1.0f && FacehuggerPlantedFeet.isEnabled();
        var wanted = Math.max(PACE_MIN, Math.min(PACE_MAX, shortens ? (float) Math.sqrt(ratio) : ratio));
        // {the pace, the tick it was last worked out, 1 if for the run clip}
        var memo = (float[]) context.attachments().get(PACE_KEY);
        var gait = running ? 1.0f : 0.0f;
        var tick = (float) xeno.tickCount;

        if (memo == null || memo[2] != gait || tick - memo[1] > 5.0f || tick < memo[1]) {
            memo = new float[] { wanted, tick, gait };
            context.attachments().put(PACE_KEY, memo);
        } else if (memo[1] != tick) {
            // Once a game tick, however many frames are drawn in it.
            memo[0] += (wanted - memo[0]) * PACE_EASE;
            memo[1] = tick;
        }

        return memo[0];
    }

    /**
     * {@return whether the body counts as on the ground for its walking legs} True until it has been off the ground and
     * moving vertically for {@link #AIRBORNE_TICKS_BEFORE_RELEASE} ticks in a row, so a slab-lip stumble is ignored.
     */
    private static <T extends Xenomorph> boolean isGroundBound(AzAnimationContext<T> context, T xeno) {
        var grounded = xeno.onGround() || Math.abs(xeno.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON;
        // {the tick last counted, airborne ticks in a row}
        var memo = (int[]) context.attachments().computeIfAbsent(AIRBORNE_KEY, key -> new int[] { xeno.tickCount, 0 });

        if (grounded) {
            memo[1] = 0;
        } else if (memo[0] != xeno.tickCount) {
            memo[1]++;
        }

        memo[0] = xeno.tickCount;

        return memo[1] < AIRBORNE_TICKS_BEFORE_RELEASE;
    }

    private static <T> void fade(AzAnimationContext<T> context, String id, String key, boolean want) {
        var previous = (Boolean) context.attachments().put(key, want);

        if (previous == null) {
            context.poseLayer().setWeight(id, want ? 1.0D : 0.0D);
        } else if (previous != want) {
            context.poseLayer().fadeWeight(id, want ? 1.0D : 0.0D, want ? FADE_IN_TICKS : FADE_OUT_TICKS);
        }
    }

    /** What rules either set out: dead, carried, switched off, in liquid, mid-lunge, asleep, netted. */
    private static boolean canPlant(Xenomorph xeno) {
        if (!xeno.isAlive() || xeno.deathTime > 0 || xeno.isPassenger() || xeno.isNoAi()) {
            return false;
        }

        if (xeno.isInWater() || xeno.isInLava() || xeno.isLunging.get() || xeno.isHibernating.get()) {
            return false;
        }

        return !PredatorNetProxy.isNetted(xeno) && !xeno.isResonanceAsleep();
    }

    /** Holding a wall or ceiling, and not attacking: an attack there plays a crawl clip that swings an arm. */
    private static boolean shouldPlantOnSurface(Xenomorph xeno) {
        return xeno.isClimbingSurface() && xeno.attackType.get().isNone();
    }

    /** Upright: not on a surface, not crawling. (In the air is {@link #isGroundBound}'s to say.) */
    private static boolean shouldPlantWalking(Xenomorph xeno) {
        return !xeno.isClimbingSurface() && !xeno.getCrawlingManager().isCrawling();
    }
}
