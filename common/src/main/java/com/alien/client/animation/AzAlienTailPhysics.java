package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzEntityModelSpace;
import com.blib.api.client.animation.v1.pose.AzPoseContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifier;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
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

    /**
     * [stated] Nov 1: OFF unless switched on in game with {@code /avp tailphysics on} (and off again with
     * {@code /avp tailphysics off}); every restart starts off. With the springs on, tails whipped around at speed
     * (drone idle) and were pulled out straight and "super long" (queen), so off is the normal state: every tail plays
     * its clip exactly. While on, {@link Diagnostics} also writes one {@code [TAIL-DIAG]} line per second per xeno
     * within 32 blocks to latest.log, to find the right settings. This client only (it is drawn here); set from
     * {@code AlienClientPacketListener#handleTailPhysics}.
     */
    private static volatile boolean enabled;

    /** Bumped on every switch-on, so each xeno's spring starts fresh instead of from wherever it was left. */
    private static volatile int generation;

    public static void setEnabled(boolean on) {
        if (on && !enabled) {
            generation++;
            Diagnostics.reset();
        }
        enabled = on;
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /** The diagnostics modifier's id: weight 1 while the springs are on, 0 (skipped by BLib) otherwise. */
    private static final String DIAG_ID = "tail_diag";

    /** Key for the switch-on generation a xeno's spring was last reset at. */
    private static final Object GENERATION_KEY = new Object();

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
        // Always registered, but at weight 0 until switched on: BLib skips a weight-0 modifier entirely, so while off
        // the tail is exactly the clip and the spring costs nothing.
        modifiers.add(
            ID,
            // Nov 2 - reacts to the body only; the clip's own tail sway passes through untouched (see
            // AzAlienTailSpring).
            new AzAlienTailSpring<T>(profile.bones, profile.tip, profile.stiffness, profile.damping, profile.inertia)
        ).defaultWeight(0.0D);
        // Added after the spring, so it runs after it (same priority, later order) and sees its result.
        modifiers.add(DIAG_ID, new Diagnostics<>(profile)).defaultWeight(0.0D);
    }

    /**
     * Called every frame from an animator's {@code setCustomAnimations}.
     *
     * @param posedByClip {@code true} while the animator is playing a pose that must stay exact (molt / cocoon / net)
     */
    public static <T extends LivingEntity> void update(AzAnimationContext<T> context, T entity, boolean posedByClip) {
        var layer = context.poseLayer();
        if (!enabled) {
            layer.setWeight(ID, 0.0D);
            layer.setWeight(DIAG_ID, 0.0D);
            context.attachments().remove(RESTING_KEY);
            return;
        }
        layer.setWeight(DIAG_ID, 1.0D);

        // Switched (back) on: start this xeno's spring fresh from its current pose.
        var seen = (Integer) context.attachments().put(GENERATION_KEY, generation);
        if (seen == null || seen != generation) {
            layer.resetState(ID);
            context.attachments().remove(RESTING_KEY);
        }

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

    /**
     * Reads, never writes: per xeno, over each second of animation time, how the spring moved its tail. The spring's
     * own state is private to BLib, so it is measured from the outside - the tail as the clip posed it
     * ({@code animatedRotation}) against the tail after the spring ({@code currentRotation}).
     */
    static final class Diagnostics<T extends LivingEntity> implements AzPoseModifier<T> {

        private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("avp_alien/tail-diag");

        private static final double WINDOW_TICKS = 20.0D;

        private static final double RANGE_SQR = 32.0D * 32.0D;

        private static final int MAX_LINES_PER_SECOND = 8;

        private static final java.util.Set<Profile> ANNOUNCED = java.util.EnumSet.noneOf(Profile.class);

        private static long lineSecond;

        private static int linesThisSecond;

        private final Profile profile;

        Diagnostics(Profile profile) {
            this.profile = profile;
        }

        static synchronized void reset() {
            ANNOUNCED.clear();
        }

        static synchronized void announce(Profile profile) {
            if (ANNOUNCED.add(profile)) {
                LOGGER.info(
                    "[TAIL-DIAG] spring ON - body-only spring (Nov 2) - {} bones={}..{} ({}) tip={} stiffness={} damping={} inertia={}",
                    profile,
                    profile.bones[0],
                    profile.bones[profile.bones.length - 1],
                    profile.bones.length,
                    profile.tip,
                    profile.stiffness,
                    profile.damping,
                    profile.inertia
                );
            }
        }

        private static final class Window {

            double start = Double.NaN;

            long wallStart;

            int calls, discontinuities, noBones;

            double dtMin = Double.MAX_VALUE, dtMax, dtSum;

            float yawMax, moveMax, devMax, whipMax, weightMin = 1, weightMax;

            String devBone = "-";

            double lastYaw = Double.NaN, lastX, lastY, lastZ;

            float[] lastOffset;
        }

        @Override
        public void apply(AzPoseContext<T> pose) {
            announce(profile);
            T entity = pose.animatable();
            var w = pose.state(Window::new);
            double now = pose.animTime();
            if (Double.isNaN(w.start)) {
                w.start = now;
                w.wallStart = System.nanoTime();
                w.lastOffset = new float[profile.bones.length];
            }
            w.calls++;

            if (pose.isDiscontinuous()) {
                w.discontinuities++;
            } else {
                double dt = pose.deltaTicks();
                w.dtMin = Math.min(w.dtMin, dt);
                w.dtMax = Math.max(w.dtMax, dt);
                w.dtSum += dt;
            }

            float partial = pose.partialTick();
            double yaw = AzEntityModelSpace.renderYaw(entity, partial);
            var position = entity.getPosition(partial);
            if (!Double.isNaN(w.lastYaw)) {
                w.yawMax = Math.max(w.yawMax, Math.abs(net.minecraft.util.Mth.wrapDegrees((float) (yaw - w.lastYaw))));
                w.moveMax = Math.max(
                    w.moveMax,
                    (float) Math.sqrt(
                        Math.pow(position.x - w.lastX, 2) + Math.pow(position.y - w.lastY, 2) + Math.pow(position.z - w.lastZ, 2)
                    )
                );
            }
            w.lastYaw = yaw;
            w.lastX = position.x;
            w.lastY = position.y;
            w.lastZ = position.z;

            float weight = (float) pose.animationContext().poseLayer().getWeight(ID);
            w.weightMin = Math.min(w.weightMin, weight);
            w.weightMax = Math.max(w.weightMax, weight);

            var found = false;
            for (int i = 0; i < profile.bones.length; i++) {
                var bone = pose.bone(profile.bones[i]);
                if (!bone.exists()) {
                    continue;
                }
                found = true;
                var animated = bone.animatedRotation();
                var current = bone.currentRotation();
                // How far the spring has turned this segment away from the clip, in degrees (largest axis).
                float offset = (float) Math.toDegrees(
                    Math.max(
                        Math.abs(current.x() - animated.x()),
                        Math.max(Math.abs(current.y() - animated.y()), Math.abs(current.z() - animated.z()))
                    )
                );
                if (offset > w.devMax) {
                    w.devMax = offset;
                    w.devBone = profile.bones[i];
                }
                w.whipMax = Math.max(w.whipMax, Math.abs(offset - w.lastOffset[i]));
                w.lastOffset[i] = offset;
            }
            if (!found) {
                w.noBones++;
            }

            if (now - w.start >= WINDOW_TICKS || now < w.start) {
                report(entity, w, now);
                var lastOffset = w.lastOffset;
                var fresh = new Window();
                fresh.start = now;
                fresh.wallStart = System.nanoTime();
                fresh.lastOffset = lastOffset;
                fresh.lastYaw = w.lastYaw;
                fresh.lastX = w.lastX;
                fresh.lastY = w.lastY;
                fresh.lastZ = w.lastZ;
                copy(fresh, w);
            }
        }

        private static void copy(Window from, Window to) {
            to.start = from.start;
            to.wallStart = from.wallStart;
            to.calls = 0;
            to.discontinuities = 0;
            to.noBones = 0;
            to.dtMin = Double.MAX_VALUE;
            to.dtMax = 0;
            to.dtSum = 0;
            to.yawMax = 0;
            to.moveMax = 0;
            to.devMax = 0;
            to.whipMax = 0;
            to.weightMin = 1;
            to.weightMax = 0;
            to.devBone = "-";
            to.lastOffset = from.lastOffset;
        }

        private void report(T entity, Window w, double now) {
            var player = net.minecraft.client.Minecraft.getInstance().player;
            if (player == null || player.distanceToSqr(entity) > RANGE_SQR) {
                return;
            }
            synchronized (Diagnostics.class) {
                long second = System.nanoTime() / 1_000_000_000L;
                if (second != lineSecond) {
                    lineSecond = second;
                    linesThisSecond = 0;
                }
                if (++linesThisSecond > MAX_LINES_PER_SECOND) {
                    return;
                }
            }
            double seconds = Math.max(1e-6, (System.nanoTime() - w.wallStart) / 1e9);
            int timed = Math.max(1, w.calls - w.discontinuities);
            LOGGER.info(
                String.format(
                    java.util.Locale.ROOT,
                    "[TAIL-DIAG] %s#%d %s posed/s=%.0f fps=%d dt min/avg/max=%.3f/%.3f/%.3f disc=%d weight=%.2f..%.2f"
                        + " yawMax=%.1f deg/frame moveMax=%.3f blocks/frame springMax=%.1f deg@%s whipMax=%.1f deg/frame"
                        + " noBones=%d speed=%.3f",
                    net.minecraft.world.entity.EntityType.getKey(entity.getType()).getPath(),
                    entity.getId(),
                    profile,
                    w.calls / seconds,
                    net.minecraft.client.Minecraft.getInstance().getFps(),
                    w.dtMin == Double.MAX_VALUE ? 0 : w.dtMin,
                    w.dtSum / timed,
                    w.dtMax,
                    w.discontinuities,
                    w.weightMin,
                    w.weightMax,
                    w.yawMax,
                    w.moveMax,
                    w.devMax,
                    w.devBone,
                    w.whipMax,
                    w.noBones,
                    entity.getDeltaMovement().horizontalDistance()
                )
            );
        }
    }

    private AzAlienTailPhysics() {}
}
