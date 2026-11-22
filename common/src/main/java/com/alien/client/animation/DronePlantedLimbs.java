package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.pose.locomotion.AzPlantedFeet;

/**
 * Nov 13 - the drone test of procedural limbs: BLib's planted feet ({@link AzPlantedFeet}), as the facehugger has them
 * ({@link FacehuggerPlantedFeet}). [stated] "I want to apply the limb logic like we did to the face hugger the
 * procedural", and, asked which castes first: "Drone only, as a test". Then, once the wall test was in: "I want the
 * feet of drones to do the planted as well when walking and for walls and ceilings like you said hands and feet".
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
 * </ul>
 * <p>
 * Each limb rests where the playing clip puts it, not where the bind pose does (the bind pose is a drone standing
 * upright; on a wall its limbs are out beside it) - {@code AzPlantedFeet.Builder.restFromClip}.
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
 * switch for both, so the same scene can be watched both ways. {@code /blib debug climbing on} marks each planted limb
 * and logs where its tip is against the block (AzPlantedFeet.debugLimb).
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
 * slabs and resin ribs (DroneAnimator's own note on its jump dial), and every flick started a fade to the clip and
 * back. Now the legs are handed back only after the drone has been in the air as long as it takes the animator to call
 * it a jump; until then a foot that can no longer reach the ground lets go by itself.</li>
 * </ul>
 * <p>
 * 🚨 <b>Nov 21 - "a pitter patter rather than a actual climbing motion".</b> [tester, clips of Nov 20] "They appear to
 * be rather stubby when it comes to returning back down to the block they climb ... the movement of their arms reaching
 * up to grasp and pull themselves in fluid motions". Run on the crawl clip with the settings of Nov 20: a hand came
 * down 0.29 of a block above the shoulder line with the arm at 61% of its length, held for 0.71 of a block of climb and
 * went again, 2.1 to 3.7 times a second, in a straight line at one speed. What changed HERE, on the wall and ceiling
 * set only (the walking legs are untouched):
 * </p>
 * <ul>
 * <li>Each limb has its OWN stride ({@code reach}): a hand comes down 0.65 above the shoulder line and lets go 0.25
 * below it; a foot comes down 0.55 ahead and lets go 0.30 behind. Run the same way: the hand lands with the arm at 84%
 * of its length, holds for 0.89 of a block, 1.5 to 3.3 reaches a second. (And the feet stop being torn off the wall:
 * the old single distance, 0.4, was more than a leg can be left behind.)</li>
 * <li>A reach takes half the time of a hold instead of two fifths ({@code stepShare}) and eases out of one hold and
 * into the next ({@code smoothSteps}).</li>
 * </ul>
 * <p>
 * Both are for going head-first - up, down or along, the way the body points. Sliding sideways or backwards (a shove, a
 * turn not yet finished) the limbs step as they did on Nov 20.
 * </p>
 */
public final class DronePlantedLimbs {

    /** The pose modifier id for the four limbs on a wall or ceiling. */
    public static final String ID = "avp_alien:drone_planted_limbs";

    /** The pose modifier id for the two legs walking upright. */
    public static final String WALK_ID = "avp_alien:drone_planted_legs";

    private static final double FADE_IN_TICKS = 4.0D;

    private static final double FADE_OUT_TICKS = 3.0D;

    private static final String ACTIVE_KEY = "avp_alien:drone_planted_limbs_active";

    private static final String WALK_ACTIVE_KEY = "avp_alien:drone_planted_legs_active";

    private static final String AIRBORNE_KEY = "avp_alien:drone_planted_legs_airborne";

    /**
     * Nov 20 - how long the drone must be off the ground before its walking legs are handed back to the clip. The same
     * two figures as DroneAnimator's jump dial (AIRBORNE_TICKS_BEFORE_JUMP and AIRBORNE_VERTICAL_EPSILON), for the same
     * reason: ground contact flickers on stairs, slabs and resin ribs. If that dial is changed, change these.
     */
    private static final int AIRBORNE_TICKS_BEFORE_RELEASE = 3;

    private static final double AIRBORNE_VERTICAL_EPSILON = 0.08D;

    private DronePlantedLimbs() {}

    /**
     * Registers both modifiers, at weight 0 until switched on. Called from the animator's registerPoseModifiers.
     *
     * @param modifiers the animator's modifiers
     */
    public static void register(AzPoseModifierRegistry<Drone> modifiers) {
        // Tip offsets are Blockbench pixels from the last bone's pivot, read off drone.geo.json: the forearm's pivot is
        // at y 22.7 and the palm is about nine pixels down it; the ankle's pivot is at y 3.1 and its far end, where the
        // foot joins, is eight pixels down.
        modifiers.add(
            ID,
            AzPlantedFeet.<Drone>builder()
                // Set A: left hand, right foot. Each limb's end bone (hand, foot) is held steady while it is planted.
                //
                // ⭐ THE REACH DIALS. Nov 21 - reach(ahead, behind), in blocks: how far in front of its resting place
                // (for a hand, level with the shoulder) a limb comes DOWN, and how far behind it the limb LETS GO.
                // HANDS 0.65 / 0.25: the arm lands at 84% of its length and lets go a quarter of a block below the
                // shoulder. For a longer reach up, raise the first (the arm is at full stretch by about 0.75); for a
                // longer pull down past the shoulder, raise the second.
                // FEET 0.55 / 0.30: about all the leg has - by 0.6 the knee cannot fold further, by 0.37 the leg cannot
                // stretch further.
                // Keep the two figures of a hand adding up to about the same as the two of a foot (here 0.90 and
                // 0.85), or the hands and the feet fall out of step with each other.
                .leg(0, 0.35f, -9.0f, 0.3f, "gLeftShoulder", "gLeftBicep", "gLeftForearm")
                .endBone("gLeftHand")
                .reach(0.65f, 0.25f)
                .leg(0, 0.0f, -8.0f, 0.0f, "gRightLeg", "gRightShin", "gRightAnkle")
                .endBone("gRightFoot")
                .reach(0.55f, 0.30f)
                // Set B: right hand, left foot.
                .leg(1, -0.35f, -9.0f, 0.3f, "gRightShoulder", "gRightBicep", "gRightForearm")
                .endBone("gRightHand")
                .reach(0.65f, 0.25f)
                .leg(1, 0.0f, -8.0f, 0.0f, "gLeftLeg", "gLeftShin", "gLeftAnkle")
                .endBone("gLeftFoot")
                .reach(0.55f, 0.30f)
                // Where the crawl clip has them (the middle of each left-right pair), a change of posture followed over
                // about eight ticks; a palm or an ankle held at most 0.4 of a block off the face.
                .restFromClip(8.0f, 0.4f)
                // ⭐ THE CLAW DIAL. Nov 20 - how far the claws sink into the wall or ceiling they hold, in blocks.
                // [stated] with the hands resting ON the face: "it might be a bit too high can we lower it a bit more
                // so
                // the claws dig in a bit but dont completely swallow the hand". 0.09 is a pixel and a half: measured on
                // the model, moving, the claws are 0.09 in, the fingers just off the face and the hand 0.10 off it.
                // RAISE it for deeper claws (at about 0.11 the fingers start to go in too); 0 puts them on the face.
                .clawBite(0.09f)
                // Nov 20 - strides grow with speed: half length when barely moving, full length from a slow crawl up.
                // (Nov 21: the lengths themselves are each limb's reach, above. These two lines are now only that
                // growth, and how far to the SIDE of its place a limb may be left before it steps: 0.2 to 0.4.)
                .triggerDistance(0.2f)
                .stride(3.0f, 0.4f)
                // Nov 21 - a reach takes half as long as the hold that follows it (it was two fifths), between 2 and
                // 7 ticks, and eases out of the old hold and into the new one. The hand or foot comes a fifth of a
                // block off the face on the way, as before.
                .stepShare(0.5f)
                .smoothSteps()
                .stepHeight(0.2f)
                .stepTicks(2.0f, 7.0f)
                // The face really under each limb: looked for from 0.6 of a block out from the held face to 1.1 blocks
                // in past it - a ledge standing out toward the body, or a step set back one block.
                .probe(0.6f, 1.1f)
                .maxDistance(48.0)
                .build()
        ).defaultWeight(0.0D);

        modifiers.add(
            WALK_ID,
            AzPlantedFeet.<Drone>builder()
                .leg(0, 0.0f, -8.0f, 0.0f, "gLeftLeg", "gLeftShin", "gLeftAnkle")
                .endBone("gLeftFoot")
                .leg(1, 0.0f, -8.0f, 0.0f, "gRightLeg", "gRightShin", "gRightAnkle")
                .endBone("gRightFoot")
                // Where the walk, run or idle clip has the ankles (the middle of the pair), a change of posture
                // followed over about six ticks; the ankle rides as far off the ground as the clip carries it at its
                // lowest (the foot is under it), at most a quarter of a block.
                .restFromClip(6.0f, 0.25f)
                // Nov 20 - a stride that grows with speed: a fifth of a block standing and turning on the spot, 0.55
                // from a slow walk up (the walk clip's own half-stride is 0.62; the leg has 0.60-0.76 of room). The
                // foot lifts a quarter of a block - enough to clear a slab or the lip of a stair.
                .triggerDistance(0.2f)
                .stride(5.0f, 0.55f)
                .stepHeight(0.25f)
                .stepTicks(2.0f, 6.0f)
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
     * @param drone       the drone
     * @param posedByClip true while the animator is playing a pose that must stay exact (molt, cocoon)
     */
    public static void update(AzAnimationContext<Drone> context, Drone drone, boolean posedByClip) {
        var able = FacehuggerPlantedFeet.isEnabled() && !posedByClip && canPlant(drone);

        // Counted every frame, whatever else is true, so the count is never stale.
        var groundBound = isGroundBound(context, drone);

        fade(context, ID, ACTIVE_KEY, able && shouldPlantOnSurface(drone));
        fade(context, WALK_ID, WALK_ACTIVE_KEY, able && groundBound && shouldPlantWalking(drone));
    }

    /**
     * {@return whether the drone counts as on the ground for its walking legs} Nov 20. True until it has been truly
     * airborne - off the ground AND moving vertically - for {@link #AIRBORNE_TICKS_BEFORE_RELEASE} game ticks in a row.
     * A one-tick stumble off a slab lip no longer fades the legs to the clip and back.
     */
    private static boolean isGroundBound(AzAnimationContext<Drone> context, Drone drone) {
        var grounded = drone.onGround() || Math.abs(drone.getDeltaMovement().y) <= AIRBORNE_VERTICAL_EPSILON;
        // {the tick last counted, airborne ticks in a row}
        var memo = (int[]) context.attachments().computeIfAbsent(AIRBORNE_KEY, key -> new int[] { drone.tickCount, 0 });

        if (grounded) {
            memo[1] = 0;
        } else if (memo[0] != drone.tickCount) {
            memo[1]++;
        }

        memo[0] = drone.tickCount;

        return memo[1] < AIRBORNE_TICKS_BEFORE_RELEASE;
    }

    private static void fade(AzAnimationContext<Drone> context, String id, String key, boolean want) {
        var previous = (Boolean) context.attachments().put(key, want);

        if (previous == null) {
            context.poseLayer().setWeight(id, want ? 1.0D : 0.0D);
        } else if (previous != want) {
            context.poseLayer().fadeWeight(id, want ? 1.0D : 0.0D, want ? FADE_IN_TICKS : FADE_OUT_TICKS);
        }
    }

    /** What rules either set out: dead, carried, switched off, in liquid, mid-lunge, asleep, netted. */
    private static boolean canPlant(Drone drone) {
        if (!drone.isAlive() || drone.deathTime > 0 || drone.isPassenger() || drone.isNoAi()) {
            return false;
        }

        if (drone.isInWater() || drone.isInLava() || drone.isLunging.get() || drone.isHibernating.get()) {
            return false;
        }

        return !PredatorNetProxy.isNetted(drone) && !drone.isResonanceAsleep();
    }

    /** Holding a wall or ceiling, and not attacking: an attack there plays a crawl clip that swings an arm. */
    private static boolean shouldPlantOnSurface(Drone drone) {
        return drone.isClimbingSurface() && drone.attackType.get().isNone();
    }

    /** Upright: not on a surface, not crawling. (In the air is {@link #isGroundBound}'s to say.) */
    private static boolean shouldPlantWalking(Drone drone) {
        return !drone.isClimbingSurface() && !drone.getCrawlingManager().isCrawling();
    }
}
