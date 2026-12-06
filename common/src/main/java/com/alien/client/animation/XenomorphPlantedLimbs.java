package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.pose.locomotion.AzPlantedFeet;

import java.util.function.Predicate;

/**
 * Procedural limbs for the xenomorph castes: BLib's planted feet ({@link AzPlantedFeet}), as the facehugger has them
 * ({@link FacehuggerPlantedFeet}).
 * <p>
 * Nov 13 - the drone test. [stated] "I want to apply the limb logic like we did to the face hugger the procedural",
 * and, asked which castes first: "Drone only, as a test". Then, once the wall test was in: "I want the feet of drones
 * to do the planted as well when walking and for walls and ceilings like you said hands and feet".
 * </p>
 * <p>
 * Nov 30 - the tester said the drone "looks good now", and [stated] "apply the same settings to the runner, prowler,
 * burster, and warrior models. you can apply the walking to the boiler too but remember they dont climb. also will need
 * to now apply the setting to the praetorian if the spitter uses the same model style as the drone and warrior apply
 * the settings to it as well." This class was the drone's own (DronePlantedLimbs) until then; it is now shared, and the
 * drone's settings are {@link Profile#STANDARD}, unchanged. Each caste picks a {@link Profile}:
 * </p>
 * <ul>
 * <li>{@link Profile#STANDARD} - drone, warrior. Their models have the same arms and legs, bone for bone and pixel for
 * pixel, so they get the drone's numbers as they are.</li>
 * <li>{@link Profile#QUADRUPED} - runner, prowler, burster. The same rig and numbers, but they walk, run and stand on
 * all fours, so on the ground they get the FOUR-LIMB ground set below instead of the two walking legs.</li>
 * <li>{@link Profile#SPITTER} - the same model style, standing a pixel taller: its ankle is nine pixels long, not
 * eight, so only the foot's tip moves. [stated] "the spitter can be biped or quad depending on what its doing": upright
 * it gets the two walking legs, on all fours (running, pouncing, or standing still after either) the four-limb ground
 * set.</li>
 * <li>{@link Profile#BOILER} - the walking legs only. [stated] boilers never climb, so no wall set.</li>
 * <li>{@link Profile#PRAETORIAN} - the same rig, much bigger: the leg is 1.43 times the drone's, the arm 1.59 times.
 * Its strides, reaches, lifts and the claws' bite are the drone's scaled by about 1.45, and its steps take a little
 * longer (a heavier body). [stated] it climbs walls only, never ceilings - the climbing code decides that; this only
 * places its hands and feet on whatever it holds.</li>
 * </ul>
 * <p>
 * <b>Why.</b> [video, Nov 13, the pit] on a stepped wall the crawl clip plays as if the wall were flat: hands and feet
 * hang in the air in front of a recessed step, or sink into a ledge that stands out. With this on, each hand and foot
 * is pinned to the block face really under it and stays there while the body moves on; a limb lifts only when it has
 * been left too far behind, and steps to the surface a little ahead. The body, tail and head still play their clip.
 * </p>
 * <p>
 * <b>Two sets of limbs</b>, never both at once:
 * </p>
 * <ul>
 * <li>ON A WALL OR CEILING - four: both arms (shoulder, bicep, forearm; the tip is the palm) and both legs (thigh,
 * shin, ankle; the tip is the ankle's end, where the foot is). They step as a climber's do, in diagonal pairs: left
 * hand with right foot, right hand with left foot.</li>
 * <li>WALKING UPRIGHT ON THE GROUND - the two legs only, one then the other. The arms, the body's bob and everything
 * else are the walk, run or idle clip's. Standing still on a slope or a stair, each foot comes down on the block really
 * under it.</li>
 * <li>ON ALL FOURS ON THE GROUND (Nov 30) - both hands and both feet, stepping in the same diagonal pairs as on a wall:
 * left hand with right foot, right hand with left foot, as a trotting animal does. The steps, lift and ground search
 * are the walking legs' own; the hands rest ON the ground (no claw bite, as the walking feet have none). For an attack
 * the hands go back to the clip (the quad swings use an arm) and the feet carry on alone as the walking legs, so they
 * stay planted under the swing as an upright caste's do.</li>
 * </ul>
 * <p>
 * [stated] Nov 30, asked whether the new castes already took into account that runners walk on their hands and feet:
 * they did not - only the feet were planted. Yes to the four-limb ground set, "also the spitter can be biped or quad
 * depending on what its doing also do the same for it as well".
 * </p>
 * <p>
 * Each limb rests where the playing clip puts it, not where the bind pose does (the bind pose is standing upright; on a
 * wall its limbs are out beside it) - {@code AzPlantedFeet.Builder.restFromClip}.
 * </p>
 * <p>
 * <b>Not yet.</b> Crawling on the ground (in a low tunnel, or with a leg lost): its clip plays as before. In the air -
 * a jump, a fall, a lunge (from the third tick off the ground, Nov 20) - and in water the clip has the limbs too.
 * </p>
 * <p>
 * <b>Handed back to the clip</b>, faded over a few ticks: on a surface, for any attack (the crawl attack clips swing an
 * arm); everywhere, for a lunge, a molt or cocoon, a net, sleep, and death. Upright on the ground the legs STAY planted
 * through an attack - the swing is the upper body's, and feet that hold still under it are the point.
 * </p>
 * <p>
 * <b>The switch.</b> The facehugger's: {@code /avp plantedfeet on|off}, per player, off by default, not saved. One
 * switch for all of them, so the same scene can be watched both ways. {@code /blib debug climbing on} marks each
 * planted limb and logs where its tip is against the block (AzPlantedFeet.debugLimb).
 * </p>
 * <p>
 * 🚨 <b>Nov 20 - "the procedural climbing ... its wonky".</b> [tester clips, Nov 15: legs as long straight poles
 * reaching far below and behind the body.] The faults were in BLib's AzPlantedFeet and are listed, with their
 * measurements, in its class description and in climb_regression_ledger.txt section 20. What changed HERE:
 * </p>
 * <ul>
 * <li>Each limb names its END BONE - the foot on the ankle, the hand on the forearm. Those kept playing the clip (the
 * walk clip turns the foot through 97 degrees a stride, the crawl clip the hand through 78) on a limb that was standing
 * still; now they are held at the attitude the clip gives them while that limb is the one on the ground.</li>
 * <li>Strides grow with speed ({@code stride}): short steps standing and turning, so the legs do not cross; up to 0.55
 * of a block walking, 0.4 on a surface - what the leg and the arm actually reach from where the clips carry the hip and
 * the shoulder (measured: 0.60-0.76 of room walking, 0.31-0.50 crawling).</li>
 * <li>The walking legs no longer blink off on a stair. {@code onGround} flicks false for a tick or two crossing stairs,
 * slabs and resin ribs (the animators' own note on their jump dial), and every flick started a fade to the clip and
 * back. Now the legs are handed back only after the body has been in the air as long as it takes the animator to call
 * it a jump; until then a foot that can no longer reach the ground lets go by itself.</li>
 * </ul>
 * <p>
 * 🚨 <b>Nov 21 - "a pitter patter rather than a actual climbing motion".</b> [tester, clips of Nov 20] "They appear to
 * be rather stubby when it comes to returning back down to the block they climb ... the movement of their arms reaching
 * up to grasp and pull themselves in fluid motions". Run on the crawl clip with the settings of Nov 20: a hand came
 * down 0.29 of a block above the shoulder line with the arm at 61% of its length, held for 0.71 of a block of climb and
 * went again, 2.1 to 3.7 times a second, in a straight line at one speed. What changed, on the wall and ceiling set
 * only (the walking legs are untouched):
 * </p>
 * <ul>
 * <li>Each limb has its OWN stride ({@code reach}): a hand comes down 0.65 above the shoulder line and lets go 0.25
 * below it; a foot comes down 0.55 ahead and lets go 0.30 behind. Run the same way: the hand lands with the arm at 84%
 * of its length, holds for 0.89 of a block, 1.5 to 3.3 reaches a second.</li>
 * <li>A reach takes half the time of a hold instead of two fifths ({@code stepShare}) and eases out of one hold and
 * into the next ({@code smoothSteps}).</li>
 * </ul>
 * <p>
 * Both are for going head-first - up, down or along, the way the body points. Sliding sideways or backwards (a shove, a
 * turn not yet finished) the limbs step as they did on Nov 20.
 * </p>
 * <p>
 * 🚨 <b>Dec 4 - "they take tiny steps ... the legs sometimes bend weird".</b> [video, Dec 4: praetorians shuffling with
 * both feet under the body and the knees folded.] Since Dec 2 a foot lifts and lands when the walk clip's does, so how
 * far a step goes is simply the ground the body covers in one beat of the clip - and the clip always played at one
 * speed. Measured off the clips (the foot's travel on the ground, per cycle): the drone's walk covers 2.48 blocks in 30
 * ticks, the praetorian's 3.64. A body creeping along at a fifth of that - the last blocks of a path, a turn, a shove
 * from another mob; the walk clip plays for any movement at all - took the same number of steps a fifth as long, with
 * the hips still carried as low as a full stride needs: tiny steps on folded legs. Now the walk, run and walk-carry
 * clips are played at the speed the body is really going ({@link #pace}), so the steps are whole ones - and, from later
 * the same day, for every player with or without planted feet, so a walk no longer slides.
 * </p>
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
     * Nov 20 - how long the body must be off the ground before its walking legs are handed back to the clip. The same
     * two figures as every xenomorph animator's jump dial (AIRBORNE_TICKS_BEFORE_JUMP and AIRBORNE_VERTICAL_EPSILON - 3
     * and 0.08 in all of them, checked Nov 30), for the same reason: ground contact flickers on stairs, slabs and resin
     * ribs. If that dial is changed, change these.
     */
    private static final int AIRBORNE_TICKS_BEFORE_RELEASE = 3;

    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08D;

    private static final String PACE_KEY = "avp_alien:xeno_planted_pace";

    /**
     * ⭐ THE PACE DIALS. Dec 4 - how slow and how fast the walk and run clips may be played to match the body
     * ({@link #pace}). 0.4: below that a walk reads as slow motion, so a body going slower still takes shorter steps
     * instead (and BLib measures a clip's beat only up to 64 ticks: AzPlantedFeet.CLIP_PHASE_MAX). 1.75: above that the
     * legs blur (a walk clip at 1.75 is already stepping as often as the run clip does).
     */
    private static final float PACE_MIN = 0.4f;

    private static final float PACE_MAX = 1.75f;

    /** How much of the way to the wanted pace the clip's speed goes each game tick. */
    private static final float PACE_EASE = 0.3f;

    private XenomorphPlantedLimbs() {}

    /**
     * One caste's limb settings. Tip offsets are Blockbench pixels from the last bone's pivot, in the model's geo
     * space, read off the caste's .geo.json. Distances are blocks.
     *
     * @param climbs      whether it has the wall and ceiling set at all (the boiler does not)
     * @param allFours    whether it ever goes on all fours on the ground, and so has the four-limb ground set
     * @param handTipX    the palm, sideways from the LEFT forearm's pivot (mirrored for the right)
     * @param handTipY    the palm, down the forearm
     * @param handTipZ    the palm, forward or back
     * @param footTipX    the ankle's end, sideways from the LEFT ankle's pivot (mirrored for the right)
     * @param footTipY    the ankle's end, down the ankle
     * @param footTipZ    the ankle's end, forward or back
     * @param size        how much bigger than the drone: strides, reaches, lifts, the claws' bite and how far a limb
     *                    may rest off a face are the drone's times this
     * @param slowerSteps ticks added to both ends of every step's length (a heavier body steps a little slower)
     * @param walkPace    Dec 4 - the ground the WALK clip covers, blocks a tick, played as authored: twice the foot's
     *                    travel on the ground, over the clip's length. Read off the clip; if the clip is re-timed or
     *                    its stride changed, measure again ({@link #pace})
     * @param runPace     the same for the RUN clip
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

        /**
         * Drone and warrior - one rig, the drone's numbers as tested. The forearm's pivot is at y 22.7 and the palm is
         * about nine pixels down it; the ankle's pivot is at y 3.1 and its far end, where the foot joins, is eight
         * pixels down.
         */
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
            // Walk: the foot travels 1.24 blocks on the ground, the clip is 30 ticks. Run: 1.83 in 16.7.
            0.083f,
            0.220f
        );

        /**
         * Runner, prowler, burster - the drone's rig to the pixel (forearm to hand 7.45, ankle 8 long), on all fours:
         * their walk, run and idle clips carry the shoulders forward 64 to 112 degrees, hands down at the ground.
         */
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

        /** The spitter - the same rig a pixel taller; its ankle runs nine pixels (4.1 down to -4.9), not eight. */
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

        /** The boiler - the drone's legs, and no wall set: [stated] boilers never climb. */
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
         * The praetorian. Forearm pivot y 41.0, hand pivot 12.9 below it and the hand 4.4 long: the palm at fifteen
         * pixels down, as the drone's sits nine down a 10.5 reach. Ankle pivot y 6.3, its far end ten pixels down and
         * half a pixel out and back (the ankle cube is x -1.5..2.5, z -2.5..1.5). Leg 1.43 times the drone's, arm 1.59:
         * scaled by 1.45, and a tick slower per step.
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
                    // Set A: left hand, right foot. Each limb's end bone (hand, foot) is held steady while it is
                    // planted.
                    //
                    // ⭐ THE REACH DIALS. Nov 21 - reach(ahead, behind), in blocks: how far in front of its resting
                    // place (for a hand, level with the shoulder) a limb comes DOWN, and how far behind it the limb
                    // LETS
                    // GO. HANDS 0.65 / 0.25: the arm lands at 84% of its length and lets go a quarter of a block below
                    // the shoulder. For a longer reach up, raise the first (the arm is at full stretch by about 0.75);
                    // for a longer pull down past the shoulder, raise the second.
                    // FEET 0.55 / 0.30: about all the leg has - by 0.6 the knee cannot fold further, by 0.37 the leg
                    // cannot stretch further.
                    // Keep the two figures of a hand adding up to about the same as the two of a foot (here 0.90 and
                    // 0.85), or the hands and the feet fall out of step with each other.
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
                    // Where the crawl clip has them (the middle of each left-right pair), a change of posture followed
                    // over about eight ticks; a palm or an ankle held at most 0.4 of a block off the face.
                    .restFromClip(8.0f, 0.4f * k)
                    // ⭐ THE CLAW DIAL. Nov 20 - how far the claws sink into the wall or ceiling they hold, in blocks.
                    // [stated] with the hands resting ON the face: "it might be a bit too high can we lower it a bit
                    // more so the claws dig in a bit but dont completely swallow the hand". 0.09 is a pixel and a half:
                    // measured on the drone, moving, the claws are 0.09 in, the fingers just off the face and the hand
                    // 0.10 off it. RAISE it for deeper claws (at about 0.11 the fingers start to go in too); 0 puts
                    // them on the face. The praetorian's claws run 2.3 pixels past its palm, the drone's 1.5: 0.13.
                    .clawBite(0.09f * k)
                    // Nov 20 - strides grow with speed: half length when barely moving, full length from a slow crawl
                    // up. (Nov 21: the lengths themselves are each limb's reach, above. These two lines are now only
                    // that growth, and how far to the SIDE of its place a limb may be left before it steps: 0.2 to
                    // 0.4.)
                    .triggerDistance(0.2f * k)
                    .stride(3.0f, 0.4f * k)
                    // Nov 21 - a reach takes half as long as the hold that follows it (it was two fifths), between 2
                    // and 7 ticks, and eases out of the old hold and into the new one. The hand or foot comes a fifth
                    // of a block off the face on the way, as before.
                    .stepShare(0.5f)
                    .smoothSteps()
                    .stepHeight(0.2f * k)
                    .stepTicks(2.0f + slow, 7.0f + slow)
                    // The face really under each limb: looked for from 0.6 of a block out from the held face to 1.1
                    // blocks in past it - a ledge standing out toward the body, or a step set back one block.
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
                    // Everything below is the walking legs' own (next modifier), so the four-limb gait steps, lifts and
                    // finds the ground the way the tested two-leg one does: rest where the walk, run or idle clip has
                    // the palms and ankles, at most a quarter of a block off the ground; a fifth of a block standing,
                    // 0.55 from a slow walk up; a quarter-block lift; ground looked for 1.2 above to 1 below.
                    .restFromClip(6.0f, 0.25f * k)
                    .triggerDistance(0.2f * k)
                    .stride(5.0f, 0.55f * k)
                    .stepHeight(0.25f * k)
                    .stepTicks(2.0f + slow, 6.0f + slow)
                    // Dec 2 - in step with the walk or run clip, and eased in and out of each step: see the walking
                    // legs below.
                    .clipTimed()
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
                // Where the walk, run or idle clip has the ankles (the middle of the pair), a change of posture
                // followed over about six ticks; the ankle rides as far off the ground as the clip carries it at its
                // lowest (the foot is under it), at most a quarter of a block.
                .restFromClip(6.0f, 0.25f * k)
                // Nov 20 - a stride that grows with speed: a fifth of a block standing and turning on the spot, 0.55
                // from a slow walk up (the drone's walk clip's own half-stride is 0.62; the leg has 0.60-0.76 of
                // room). The foot lifts a quarter of a block - enough to clear a slab or the lip of a stair.
                .triggerDistance(0.2f * k)
                .stride(5.0f, 0.55f * k)
                .stepHeight(0.25f * k)
                .stepTicks(2.0f + slow, 6.0f + slow)
                // Dec 2 - [tester] "xeno legs also seem a little awkward with the planted feet setting like if they
                // were learning to balance on their legs". The feet stepped whenever each fell far enough behind, out
                // of time with the clip's body bob, hips and arms, and moved at one speed and stopped dead. Now a foot
                // lifts when the walk or run clip lifts it, comes down when the clip's does, eases in and out of the
                // step, and standing still tidies up only once (BLib AzPlantedFeet.Builder.clipTimed).
                .clipTimed()
                .smoothSteps()
                // The ground really under each foot: from 1.2 blocks above where the clip has it - over the top of a
                // full block it is about to step up on to - down to a block below (a step or a slab down).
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
     * Dec 4 - how fast to play the walk or run clip so its steps match the ground the body is covering.
     * <p>
     * [stated] "Seems they take tiny steps i dont know if that means they need the animation sped up or their speed
     * increased. Its not a normal step like a person or the animation its like little steps and it looks like in the
     * video the legs sometimes bend weird". Neither: the clip was too FAST for the body. With the feet timed to the
     * clip (Dec 2) one step covers what the body covers in one beat of it, so a body going slower than the clip was
     * drawn for takes that many short steps.
     * </p>
     * <p>
     * The body's speed over the last game tick against the clip's own ({@link Profile#walkPace},
     * {@link Profile#runPace}, times the body's scale):
     * </p>
     * <ul>
     * <li>FASTER than the clip - the clip is played that much faster, up to {@link #PACE_MAX}: the strides stay the
     * length the legs were drawn to reach. (A full chase, 11 to 16 blocks a second, is past that for the run clip and
     * still glides a little.)</li>
     * <li>SLOWER, with planted feet on - the clip slows by the square root of the difference, down to
     * {@link #PACE_MIN}, and the steps shorten by the same: at half speed, steps 0.7 as long, 0.7 as often. Slowing the
     * clip all the way would turn a creep into slow motion; not slowing it at all is the tiny steps.</li>
     * <li>SLOWER, with planted feet off - the clip slows by the whole difference, down to {@link #PACE_MIN}: feet that
     * only play the clip cannot shorten their step, and anything less leaves them paddling faster than the ground
     * passes.</li>
     * </ul>
     * <p>
     * Dec 4, later the same day - FOR EVERYONE, not only with planted feet on. [stated] "some times players describe
     * the walk without the feet as a slide", and, shown the figures (a drone travelling at 4.3 blocks a second on a
     * walk clip drawn for 1.66): "Yes adjust these so the animations and speed match". The run clip also takes over
     * much sooner for these castes (Alien.PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER), so neither clip is stretched
     * far. Only the clip's speed: nothing here moves the body.
     * </p>
     * <p>
     * Eased over a few ticks so a stumble does not jerk the clip; taken at once when the gait changes (walk to run) or
     * the body has only just set off.
     * </p>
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
     * {@return whether the body counts as on the ground for its walking legs} Nov 20. True until it has been truly
     * airborne - off the ground AND moving vertically - for {@link #AIRBORNE_TICKS_BEFORE_RELEASE} game ticks in a row.
     * A one-tick stumble off a slab lip no longer fades the legs to the clip and back.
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
