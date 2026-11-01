package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.pose.secondary.AzSpringBone;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * Spring physics on every xenomorph tail (BLib pose system, AzureLib 3.2.3 port, Oct 31).
 * <p>
 * The tail still plays its animation: each segment is pulled towards where the clip puts it, so an idle sway or a
 * gallop looks exactly as authored - but now it carries momentum, so the tail trails and whips when the xeno turns,
 * stops or changes direction, and lag builds towards the tip. The first segment stays on the animation and anchors the
 * chain.
 * </p>
 * <p>
 * ⚠ THE TAIL GOES STRAIGHT BACK TO ITS CLIP whenever the clip must be exact: during any attack (tail strikes must land
 * where the hitbox is), while molting or cocooned, netted, resonance-asleep, hibernating, dead, riding something (a
 * facehugger on a face), or with its AI switched off. It fades out in 3 ticks and back in over 10, so nothing snaps.
 * </p>
 * <p>
 * Tuning lives in {@link Profile}: higher stiffness = closer to the animation; damping = how quickly a swing dies out;
 * inertia = how much the tail reacts to the body moving and turning (1 = fully, 0 = only the animation).
 * </p>
 */
public final class AzAlienTailPhysics {

    /** The pose modifier id, for {@code context.poseLayer().setWeight(ID, ...)}. */
    public static final String ID = "tail";

    private static final double FADE_OUT_TICKS = 3.0D;

    private static final double FADE_IN_TICKS = 10.0D;

    /**
     * Key for the last rest state, kept in each animatable's own animation context (so it lives and dies with it, and
     * two entities can never share it), so a fade starts on the change only, never every frame.
     */
    private static final Object RESTING_KEY = new Object();

    /** The tail chain and how it moves, per model family. Bone names checked against every geo file Oct 31. */
    public enum Profile {

        /** drone, warrior, runner, prowler, spitter, boiler, burster: gTail1..gTail12 */
        STANDARD(chain("gTail", 1, 12), 7.7F, 0.30F, 0.30F, 0.8F),
        /** razor claw, ravager, crusher, praetorian, carrier, chrysalis, predalien: gTail1..gTail12, longer */
        LARGE(chain("gTail", 1, 12), 12.7F, 0.35F, 0.30F, 0.7F),
        /** queen, empress, harbinger: gTail1..gTail10, heavy, so stiff */
        ROYAL(chain("gTail", 1, 10), 15.0F, 0.50F, 0.35F, 0.5F),
        /** adolescents (all three): gTail, gTail2..gTail11 */
        JUVENILE(juvenileChain(), 6.5F, 0.25F, 0.25F, 1.0F),
        /** chestbursters (all three): gTail1..gTail11 */
        CHESTBURSTER(chain("gTail", 1, 11), 3.7F, 0.25F, 0.25F, 1.0F),
        /** facehuggers (both): gTail1..gTail11 */
        FACEHUGGER(chain("gTail", 1, 11), 3.1F, 0.30F, 0.30F, 1.0F);

        private final String[] bones;

        /** How far the last segment's tip sits behind its pivot, in pixels (+Z is towards the tail end). */
        private final float tip;

        private final float stiffness;

        private final float damping;

        private final float inertia;

        Profile(String[] bones, float tip, float stiffness, float damping, float inertia) {
            this.bones = bones;
            this.tip = tip;
            this.stiffness = stiffness;
            this.damping = damping;
            this.inertia = inertia;
        }

        private static String[] chain(String prefix, int from, int to) {
            var result = new String[to - from + 1];
            for (int i = from; i <= to; i++) {
                result[i - from] = prefix + i;
            }
            return result;
        }

        private static String[] juvenileChain() {
            var result = chain("gTail", 1, 11);
            result[0] = "gTail";
            return result;
        }
    }

    /** Called from an animator's {@code registerPoseModifiers}. */
    public static <T extends LivingEntity> void register(AzPoseModifierRegistry<T> modifiers, Profile profile) {
        modifiers.add(
            ID,
            AzSpringBone.<T>chain(profile.bones)
                .tip(0, 0, profile.tip)
                .stiffness(profile.stiffness)
                .damping(profile.damping)
                .inertia(profile.inertia)
                .build()
        );
    }

    /**
     * Called every frame from an animator's {@code setCustomAnimations}.
     *
     * @param posedByClip {@code true} while the animator is playing a pose that must stay exact (molt / cocoon / net)
     */
    public static <T extends LivingEntity> void update(AzAnimationContext<T> context, T entity, boolean posedByClip) {
        var rest = posedByClip || mustRest(entity);
        var previous = (Boolean) context.attachments().put(RESTING_KEY, rest);

        if (previous == null) {
            // First frame for this entity: no fade, just the right state.
            context.poseLayer().setWeight(ID, rest ? 0.0D : 1.0D);
        } else if (previous != rest) {
            context.poseLayer().fadeWeight(ID, rest ? 0.0D : 1.0D, rest ? FADE_OUT_TICKS : FADE_IN_TICKS);
        }
    }

    private static boolean mustRest(LivingEntity entity) {
        if (!entity.isAlive() || entity.deathTime > 0 || entity.isPassenger()) {
            return true;
        }

        if (entity instanceof Mob mob && mob.isNoAi()) {
            return true;
        }

        if (PredatorNetProxy.isNetted(entity)) {
            return true;
        }

        if (entity instanceof Alien alien && alien.isResonanceAsleep()) {
            return true;
        }

        if (entity instanceof Xenomorph xenomorph) {
            if (!xenomorph.attackType.get().isNone() || xenomorph.isHibernating.get()) {
                return true;
            }

            var cocoon = xenomorph.getCocoonManager().getState();
            return cocoon != CocoonState.NONE && cocoon != CocoonState.PENDING;
        }

        return false;
    }

    private AzAlienTailPhysics() {}
}
