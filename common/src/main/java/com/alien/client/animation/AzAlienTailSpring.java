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
 * Xenomorph tail spring that reacts only to the body moving. It is AzSpringBone's simulation step with one change: each
 * particle is first carried by how far the clip moved its joint this frame, so keyframed sway passes through with no
 * lag or overshoot (plain AzSpringBone chases the clip's own sway and whips). Body movement and turning still knock the
 * tail off its pose for the spring to settle. Only tip, stiffness, damping and inertia are supported.
 */
public final class AzAlienTailSpring<T> implements AzPoseModifier<T> {

    private final String[] bones;

    private final float tipZ;

    private final float stiffness;

    private final float damping;

    private final float inertia;

    private final AzEntityModelSpace space = AzEntityModelSpace.DEFAULT;

    /**
     * However the spring is excited, a joint may sit at most this fraction of its distance along the tail away from
     * where the clip puts it (about 17 degrees of bend), so follow-through stays but wild swings can't happen.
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
                // Carry each particle by the clip's motion of its joint, so keyframed sway is never chased.
                // modelToEntity is linear
                // (a turn and a scale), so it maps motion as well as points.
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
                // Drop the outward part of the velocity (along the offset).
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
