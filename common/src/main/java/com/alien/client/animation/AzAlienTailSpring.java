package com.alien.client.animation;

import com.blib.api.client.animation.v1.pose.AzBoneChain;
import com.blib.api.client.animation.v1.pose.AzEntityModelSpace;
import com.blib.api.client.animation.v1.pose.AzPoseContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.Arrays;

/**
 * Nov 2 - the xenomorph tail spring, reacting ONLY to the body moving.
 * <p>
 * [stated] Nov 2: "lets do your recommended fix" - the tail keeps every keyframe exactly as animated, and the spring
 * adds lag and overshoot only when the xeno itself moves, turns or stops.
 * </p>
 * <h2>WHY NOT BLib's AzSpringBone AS IT IS</h2> AzSpringBone aims at the CLIP's joints and reaches them late through
 * its spring. The xeno tail clips all sway the tail themselves (every one of the drone's 27 clips keyframes it), so the
 * spring chased each of those sways late and overshot it - the tail was moved twice, once by the keyframes and once by
 * the spring reacting to them. That was the whipping at speed. (AzureDoom, Nov 2: "it's being added on top of the
 * keyframes".)
 * <h2>THE ONE CHANGE</h2> This is AzSpringBone's simulation step reproduced exactly - same spring, damping,
 * segment-length hold and velocity derivation, same entity-space frame - with one addition: before each step, every
 * particle is CARRIED by how far the clip moved its joint this frame, turned into the world-aligned simulation space.
 * So the clip's own motion passes through with no lag and no overshoot, while the body's movement (the inertia shift)
 * and turning (the frame rotating with the body's yaw, which is NOT carried) still knock the tail off its pose for the
 * spring to settle. Only the options the tails use are here: a tip, stiffness, damping, inertia - no colliders,
 * constraints, gravity or ground.
 */
public final class AzAlienTailSpring<T> implements AzPoseModifier<T> {

    private final String[] bones;

    private final float tipZ;

    private final float stiffness;

    private final float damping;

    private final float inertia;

    private final AzEntityModelSpace space = AzEntityModelSpace.DEFAULT;

    /**
     * Nov 2 - [stated] "tail physics are all over the place". However the spring is excited, a joint may sit at most
     * this fraction of its distance along the tail (from the root) away from where the clip puts it - about 17 degrees
     * of bend. Follow-through stays; a wild swing cannot happen.
     */
    private static final float MAX_LAG = 0.3F;

    private final Vector3f scratch = new Vector3f(), scratch2 = new Vector3f();

    public AzAlienTailSpring(String[] bones, float tipZ, float stiffness, float damping, float inertia) {
        this.bones = bones.clone();
        this.tipZ = tipZ;
        this.stiffness = stiffness;
        this.damping = damping;
        this.inertia = inertia;
    }

    @Override
    public void apply(AzPoseContext<T> pose) {
        State state = pose.state(State::new);

        if (state.chain == null) {
            if (state.failed) {
                return;
            }

            state.chain = AzBoneChain.resolve(pose, bones);

            if (state.chain == null) {
                state.failed = true;
                return;
            }

            state.allocate(state.chain.size() + 1);
        }

        AzBoneChain chain = state.chain;
        chain.reset();

        int points = chain.size() + 1;
        Entity entity = pose.animatable() instanceof Entity e ? e : null;
        float partialTick = pose.partialTick();

        // Where the animation puts each joint: in the model (to measure the clip's own motion) and in simulation space.
        for (int j = 0; j < points; j++) {
            chainPoint(chain, j, scratch);
            state.model[j * 3] = scratch.x;
            state.model[j * 3 + 1] = scratch.y;
            state.model[j * 3 + 2] = scratch.z;

            if (entity != null) {
                space.modelToEntity(entity, partialTick, scratch);
            }

            state.target[j * 3] = scratch.x;
            state.target[j * 3 + 1] = scratch.y;
            state.target[j * 3 + 2] = scratch.z;
        }

        double ex = 0, ey = 0, ez = 0;

        if (entity != null) {
            Vec3 position = entity.getPosition(partialTick);
            ex = position.x;
            ey = position.y;
            ez = position.z;
        }

        if (pose.isDiscontinuous() || !state.initialized) {
            System.arraycopy(state.target, 0, state.position, 0, points * 3);
            Arrays.fill(state.velocity, 0);
            state.initialized = true;
        } else {
            // Particles keep their place in the world while the simulation frame follows the entity (AzSpringBone).
            float sx = (float) (ex - state.lastX) * inertia;
            float sy = (float) (ey - state.lastY) * inertia;
            float sz = (float) (ez - state.lastZ) * inertia;

            for (int j = 1; j < points; j++) {
                int o = j * 3;
                // ⭐ THE CHANGE: carry each particle by the clip's own motion of its joint, so keyframed sway is never
                // chased. modelToEntity is linear (a turn and a scale), so it maps the motion as well as a point.
                scratch.set(
                    state.model[o] - state.lastModel[o],
                    state.model[o + 1] - state.lastModel[o + 1],
                    state.model[o + 2] - state.lastModel[o + 2]
                );

                if (entity != null) {
                    space.modelToEntity(entity, partialTick, scratch);
                }

                state.position[o] += scratch.x - sx;
                state.position[o + 1] += scratch.y - sy;
                state.position[o + 2] += scratch.z - sz;
            }

            simulate(state, points, (float) pose.deltaTicks());
            limitLag(state, points);
        }

        System.arraycopy(state.model, 0, state.lastModel, 0, points * 3);
        state.lastX = ex;
        state.lastY = ey;
        state.lastZ = ez;

        // Turn each bone so the next joint lands on its particle (AzSpringBone).
        for (int i = 0; i < points - 1; i++) {
            chainPoint(chain, i + 1, scratch);
            scratch2.set(state.position[(i + 1) * 3], state.position[(i + 1) * 3 + 1], state.position[(i + 1) * 3 + 2]);

            if (entity != null) {
                space.entityToModel(entity, partialTick, scratch2);
            }

            chain.aim(i, scratch, scratch2, 1);
        }

        chain.apply();
    }

    private void chainPoint(AzBoneChain chain, int j, Vector3f dest) {
        if (j < chain.size()) {
            chain.joint(j, dest);
        } else {
            chain.pointOnBone(chain.size() - 1, 0, 0, tipZ, dest);
        }
    }

    /**
     * Holds every joint within {@link #MAX_LAG} of its distance along the tail from where the clip puts it; the part of
     * its velocity that pushed it past is dropped, so it settles there instead of bouncing back.
     */
    private static void limitLag(State state, int points) {
        float[] p = state.position, t = state.target, v = state.velocity;
        float along = 0;

        for (int j = 1; j < points; j++) {
            int o = j * 3, q = o - 3;
            float sx = t[o] - t[q], sy = t[o + 1] - t[q + 1], sz = t[o + 2] - t[q + 2];
            along += (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            float dx = p[o] - t[o], dy = p[o + 1] - t[o + 1], dz = p[o + 2] - t[o + 2];
            float off = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
            float max = MAX_LAG * along;

            if (off > max && off > 1e-6f) {
                float k = max / off;
                p[o] = t[o] + dx * k;
                p[o + 1] = t[o + 1] + dy * k;
                p[o + 2] = t[o + 2] + dz * k;
                // drop the outward part of the velocity (along the offset)
                float nx = dx / off, ny = dy / off, nz = dz / off;
                float out = v[o] * nx + v[o + 1] * ny + v[o + 2] * nz;
                if (out > 0) {
                    v[o] -= out * nx;
                    v[o + 1] -= out * ny;
                    v[o + 2] -= out * nz;
                }
            }
        }
    }

    /** AzSpringBone's step, unchanged (without its colliders and gravity, which the tails never use). */
    private void simulate(State state, int points, float deltaTicks) {
        float[] p = state.position;
        float[] v = state.velocity;
        float[] t = state.target;

        // The root follows the animation exactly.
        p[0] = t[0];
        p[1] = t[1];
        p[2] = t[2];

        float remaining = deltaTicks;

        while (remaining > 1e-4f) {
            float dt = Math.min(remaining, 1f);
            float keep = Math.max(0, 1 - damping * dt);

            for (int j = 1; j < points; j++) {
                int o = j * 3;
                int q = o - 3;
                state.previous[o] = p[o];
                state.previous[o + 1] = p[o + 1];
                state.previous[o + 2] = p[o + 2];
                float restX = t[o] - t[q] + p[q];
                float restY = t[o + 1] - t[q + 1] + p[q + 1];
                float restZ = t[o + 2] - t[q + 2] + p[q + 2];
                v[o] = (v[o] + (restX - p[o]) * stiffness * dt) * keep;
                v[o + 1] = (v[o + 1] + (restY - p[o + 1]) * stiffness * dt) * keep;
                v[o + 2] = (v[o + 2] + (restZ - p[o + 2]) * stiffness * dt) * keep;
                p[o] += v[o] * dt;
                p[o + 1] += v[o + 1] * dt;
                p[o + 2] += v[o + 2] * dt;
            }

            // Hold every segment at its animated length.
            for (int j = 1; j < points; j++) {
                int o = j * 3;
                int q = o - 3;
                float rx = t[o] - t[q], ry = t[o + 1] - t[q + 1], rz = t[o + 2] - t[q + 2];
                float rest = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
                float dx = p[o] - p[q], dy = p[o + 1] - p[q + 1], dz = p[o + 2] - p[q + 2];
                float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

                if (length > 1e-6f) {
                    float k = rest / length;
                    p[o] = p[q] + dx * k;
                    p[o + 1] = p[q + 1] + dy * k;
                    p[o + 2] = p[q + 2] + dz * k;
                }
            }

            // Velocity from the corrected motion, so the tail settles instead of bouncing.
            for (int j = 1; j < points; j++) {
                int o = j * 3;
                v[o] = (p[o] - state.previous[o]) / dt;
                v[o + 1] = (p[o + 1] - state.previous[o + 1]) / dt;
                v[o + 2] = (p[o + 2] - state.previous[o + 2]) / dt;
            }

            remaining -= dt;
        }
    }

    /** One xeno's tail: kept in its own pose layer by BLib, so two xenos never share it. */
    private static final class State {

        private AzBoneChain chain;

        private boolean failed, initialized;

        private float[] position, previous, velocity, target, model, lastModel;

        private double lastX, lastY, lastZ;

        void allocate(int points) {
            position = new float[points * 3];
            previous = new float[points * 3];
            velocity = new float[points * 3];
            target = new float[points * 3];
            model = new float[points * 3];
            lastModel = new float[points * 3];
        }
    }
}
