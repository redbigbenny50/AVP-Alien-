package com.alien.common.util;

import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.model.v1.AzBone;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class AzAlienHeadAnimationUtil {

    /** The furthest the head look tilts up or down, in degrees. */
    private static final float MAX_HEAD_PITCH = 60.0F;

    public static void applyHeadLookFromBindPose(
        LivingEntity entity,
        AzAnimationContext<?> context,
        float partialTicks,
        String headBoneName
    ) {
        // Clamped like a vanilla head: attacks aim the pitch straight at their target, which can be up to 90 degrees,
        // and a neck bent that far reads as the head snapping back.
        var headPitch = -Mth.clamp(Mth.lerp(partialTicks, entity.xRotO, entity.getXRot()), -MAX_HEAD_PITCH, MAX_HEAD_PITCH)
            * Mth.DEG_TO_RAD;
        var lerpBodyRot = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot);
        var lerpHeadRot = Mth.rotLerp(partialTicks, entity.yHeadRotO, entity.yHeadRot);
        var netHeadYaw = -(lerpHeadRot - lerpBodyRot) * Mth.DEG_TO_RAD;

        applyHeadLook(context, headBoneName, netHeadYaw, headPitch);
    }

    /**
     * The head look for a caller that already knows the two angles: the turning half of
     * {@link #applyHeadLookFromBindPose}. A spitter aiming from a wall computes them from its target (SpitterAnimator),
     * since a body against a wall has no meaningful yaw.
     *
     * @param context      the animation context
     * @param headBoneName the bone that turns
     * @param netHeadYaw   the turn about the model's up axis, in radians; negative turns toward the model's +X
     * @param headPitch    the turn about the model's side axis, in radians; positive looks toward the model's +Y
     */
    public static void applyHeadLook(AzAnimationContext<?> context, String headBoneName, float netHeadYaw, float headPitch) {
        var head = context.boneCache().getBakedModel().getBoneOrNull(headBoneName);

        if (head == null) {
            return;
        }

        // Walk parents once, in AzureLib's Rz*Ry*Rx order: parentBind is the bind posture only (for the target),
        // parentCurrent includes animation (for the inverse, so parent animation doesn't move the head's look).
        var parentBind = new Quaternionf();
        var parentCurrent = new Quaternionf();

        for (AzBone p = head.getParent(); p != null; p = p.getParent()) {
            var pSnap = p.getInitialAzSnapshot();
            var pqBind = new Quaternionf()
                .rotateZ(pSnap.getRotZ())
                .rotateY(pSnap.getRotY())
                .rotateX(pSnap.getRotX());
            parentBind = pqBind.mul(parentBind);

            var pqCurrent = new Quaternionf()
                .rotateZ(p.getRotZ())
                .rotateY(p.getRotY())
                .rotateX(p.getRotX());
            parentCurrent = pqCurrent.mul(parentCurrent);
        }

        // Read the head's pose from the animation snapshot, not the bone: the bone can hold our own last-frame write,
        // which would compound the look into a drift.
        var snapshot = context.boneCache().getBoneSnapshotsByName().get(headBoneName);
        var headPose = snapshot != null ? snapshot : head.getInitialAzSnapshot();
        var headCurrent = new Quaternionf()
            .rotateZ(headPose.getRotZ())
            .rotateY(headPose.getRotY())
            .rotateX(headPose.getRotX());

        // Target rotation in body frame: yaw and pitch on top of the bone's pose and the bind chain above it.
        var target = new Quaternionf()
            .rotateY(netHeadYaw)
            .rotateX(headPitch)
            .mul(parentBind)
            .mul(headCurrent);

        // Solve for L with parentCurrent * L = target, so parent animation doesn't leak into the head.
        var local = new Quaternionf(parentCurrent).invert().mul(target);

        // Decompose to Euler angles in AzureLib's render order Rz*Ry*Rx.
        var euler = local.getEulerAnglesZYX(new Vector3f());

        head.setRotX(euler.x);
        head.setRotY(euler.y);
        head.setRotZ(euler.z);
    }

    private AzAlienHeadAnimationUtil() {
        throw new UnsupportedOperationException();
    }
}
