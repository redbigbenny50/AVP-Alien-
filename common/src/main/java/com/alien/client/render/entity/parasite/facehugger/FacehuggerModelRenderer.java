package com.alien.client.render.entity.parasite.facehugger;

import com.alien.client.render.entity.carrier.CarrierSpineBoneCache;
import com.alien.client.render.entity.head.EntityHeadData;
import com.alien.client.render.entity.head.EntityHeadDataCache;
import com.alien.client.render.entity.head.HeadAttachmentClientCache;
import com.alien.client.render.entity.parasite.attachment.ParasiteHeadAttachmentOffsetDataCache;
import com.alien.common.gameplay.entity.living.alien.parasite.LyingHost;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.client.render.v1.AzLayerRenderer;
import com.blib.api.client.render.v1.entity.model.AzEntityModelRenderer;
import com.blib.api.client.render.v1.entity.pipeline.AzEntityRendererPipeline;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;

import java.util.UUID;

public class FacehuggerModelRenderer extends AzEntityModelRenderer<Facehugger> {

    public FacehuggerModelRenderer(
        AzEntityRendererPipeline<Facehugger> entityRendererPipeline,
        AzLayerRenderer<UUID, Facehugger> layerRenderer
    ) {
        super(entityRendererPipeline, layerRenderer);
    }

    @Override
    protected void applyRotations(
        Facehugger facehugger,
        PoseStack poseStack,
        float ageInTicks,
        float rotationYaw,
        float partialTick,
        float nativeScale
    ) {
        if (facehugger.getVehicle() instanceof Carrier carrier) {
            applySpineRidingRotations(facehugger, poseStack, partialTick, carrier);
            return;
        }

        if (!facehugger.getAttachmentManager().isAttachedToHost()) {
            super.applyRotations(facehugger, poseStack, ageInTicks, rotationYaw, partialTick, 1);
            return;
        }

        if (facehugger.isDeadOrDying()) {
            super.applyRotations(facehugger, poseStack, ageInTicks, rotationYaw, partialTick, 1);
            return;
        }

        var host = (LivingEntity) facehugger.getVehicle();

        if (host == null) {
            return;
        }

        var data = HeadAttachmentClientCache.get(host.getType());

        if (data != null) {
            applyHuggingRotations(facehugger, poseStack, partialTick, host, data);
            return;
        }

        // Compatibility tier: sibling mods (avp_human, avp_predator) register their own mobs into the legacy
        // code-driven cache during client setup. Honored second so a head_data JSON can always override.
        var legacyData = EntityHeadDataCache.get(host.getType());

        if (legacyData != null) {
            applyLegacyHuggingRotations(facehugger, poseStack, partialTick, host, legacyData);
            return;
        }

        // No head profile for this host type (typically a third-party mob nobody has written a
        // data/<ns>/head_data JSON for yet): approximate the face from the host's eye height and hitbox so the
        // hugger still latches somewhere sensible instead of floating at the vanilla passenger position.
        applyFallbackHuggingRotations(facehugger, poseStack, partialTick, host);
    }

    private void applySpineRidingRotations(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        Carrier carrier
    ) {
        var spineData = CarrierSpineBoneCache.get(carrier.getId());

        if (spineData == null) {
            return;
        }

        var facehuggers = carrier.getPassengers()
            .stream()
            .filter(p -> p.getType().is(AlienEntityTypeTags.FACEHUGGERS))
            .toList();

        var index = facehuggers.indexOf(facehugger);

        if (index < 0 || index >= spineData.modelPositions().length) {
            return;
        }

        var offset = spineData.modelPositions()[index];

        if (offset == null) {
            return;
        }

        var carrierX = Mth.lerp(partialTick, carrier.xOld, carrier.getX());
        var carrierY = Mth.lerp(partialTick, carrier.yOld, carrier.getY());
        var carrierZ = Mth.lerp(partialTick, carrier.zOld, carrier.getZ());

        var entityX = Mth.lerp(partialTick, facehugger.xOld, facehugger.getX());
        var entityY = Mth.lerp(partialTick, facehugger.yOld, facehugger.getY());
        var entityZ = Mth.lerp(partialTick, facehugger.zOld, facehugger.getZ());

        poseStack.translate(
            carrierX + offset.x - entityX,
            carrierY + offset.y - entityY,
            carrierZ + offset.z - entityZ
        );

        var carrierYaw = Mth.rotLerp(partialTick, carrier.yBodyRotO, carrier.yBodyRot);
        poseStack.mulPose(Axis.YN.rotationDegrees(carrierYaw));

        var rotation = spineData.rotations()[index];

        if (rotation != null) {
            poseStack.mulPose(Axis.ZP.rotation(rotation.z));
            poseStack.mulPose(Axis.YP.rotation(rotation.y));
            poseStack.mulPose(Axis.XP.rotation(rotation.x));
        }
    }

    private void applyHuggingRotations(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        LivingEntity host,
        HeadAttachmentClientCache.BakedHeadAttachment data
    ) {
        var bodyYaw = Mth.rotLerp(partialTick, host.yBodyRotO, host.yBodyRot);
        var headYaw = Mth.rotLerp(partialTick, host.yHeadRotO, host.yHeadRot) - bodyYaw;
        var headPitch = Mth.rotLerp(partialTick, host.getXRot(), host.xRotO);
        var hostHeight = standingHeight(host);

        // Per-individual size adaptation: when the profile declares the hitbox height it was tuned against,
        // measure this specific host and scale the whole placement to match (mods like MCA give the same entity
        // type a different size per individual, and keep the hitbox honest via refreshDimensions). Without a
        // declared reference, fall back to the vanilla SCALE attribute, which is 1.0 for ordinary mobs.
        var scale = data.referenceHeight() != null
            ? hostHeight / data.referenceHeight()
            : (double) host.getScale();
        scale = Mth.clamp(scale, 0.25, 4.0);

        var xPivot = data.pivot().x * scale;
        var yPivot = data.pivot().y * scale;
        var zPivot = data.pivot().z * scale;
        var ySize = data.size().y * scale;
        var zSize = data.size().z * scale;

        enterHostBodyFrame(facehugger, poseStack, partialTick, host, bodyYaw, hostHeight);

        poseStack.translate(xPivot, yPivot - hostHeight, -zPivot);
        poseStack.mulPose(Axis.YN.rotationDegrees(headYaw));
        poseStack.mulPose(Axis.XP.rotationDegrees(headPitch));
        poseStack.translate(-xPivot, -yPivot + hostHeight, zPivot);

        var yOffset = data.verticalOffset() != null ? data.verticalOffset() * scale : -ySize;
        var zOffset = data.faceOffset() != null ? data.faceOffset() * scale : zSize;

        // Profiles are authored against the standard facehugger; larger or smaller hugger variants push out or pull
        // in by their height difference so one JSON stays correct for every parasite size. Deliberately unscaled —
        // this term is about the parasite, not the host.
        zOffset += facehugger.getBbHeight() - AlienEntityTypes.FACEHUGGER_HEIGHT;

        poseStack.translate(0, yOffset, zOffset);
    }

    /**
     * Pre-datapack placement path, kept verbatim for entries the sibling mods still register into
     * {@link EntityHeadDataCache} in code. Identical math to the original renderer, including the optional per-mob
     * offset suppliers from {@link ParasiteHeadAttachmentOffsetDataCache}.
     */
    private void applyLegacyHuggingRotations(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        LivingEntity host,
        EntityHeadData data
    ) {
        var bodyYaw = Mth.rotLerp(partialTick, host.yBodyRotO, host.yBodyRot);
        var headYaw = Mth.rotLerp(partialTick, host.yHeadRotO, host.yHeadRot) - bodyYaw;
        var headPitch = Mth.rotLerp(partialTick, host.getXRot(), host.xRotO);

        var xPivot = data.pivot().x;
        var yPivot = data.pivot().y;
        var zPivot = data.pivot().z;
        var ySize = data.size().y;
        var zSize = data.size().z;
        var hostHeight = standingHeight(host);

        enterHostBodyFrame(facehugger, poseStack, partialTick, host, bodyYaw, hostHeight);

        poseStack.translate(xPivot, yPivot - hostHeight, -zPivot);
        poseStack.mulPose(Axis.YN.rotationDegrees(headYaw));
        poseStack.mulPose(Axis.XP.rotationDegrees(headPitch));
        poseStack.translate(-xPivot, -yPivot + hostHeight, zPivot);

        var offsetSuppliers = ParasiteHeadAttachmentOffsetDataCache.get(host.getType());

        if (offsetSuppliers != null) {
            var yOffset = offsetSuppliers.verticalOffsetSupplier().apply(data, facehugger);
            var zOffset = offsetSuppliers.faceOffsetSupplier().apply(data, facehugger);
            poseStack.translate(0, yOffset, zOffset);
        } else {
            poseStack.translate(0, -ySize, zSize);
        }
    }

    private void applyFallbackHuggingRotations(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        LivingEntity host
    ) {
        var bodyYaw = Mth.rotLerp(partialTick, host.yBodyRotO, host.yBodyRot);
        var headYaw = Mth.rotLerp(partialTick, host.yHeadRotO, host.yHeadRot) - bodyYaw;
        var headPitch = Mth.rotLerp(partialTick, host.getXRot(), host.xRotO);

        var hostX = Mth.lerp(partialTick, host.xOld, host.getX());
        var hostY = Mth.lerp(partialTick, host.yOld, host.getY());
        var hostZ = Mth.lerp(partialTick, host.zOld, host.getZ());

        var entityX = Mth.lerp(partialTick, facehugger.xOld, facehugger.getX());
        var entityY = Mth.lerp(partialTick, facehugger.yOld, facehugger.getY());
        var entityZ = Mth.lerp(partialTick, facehugger.zOld, facehugger.getZ());

        if (LyingHost.isLyingDown(host)) {
            // A lying host (a bed, or bound to an altar): lay the hugger's frame along the body, then rise to the
            // eye point along it - the same latch as standing, turned with the body.
            layAlongLyingBody(facehugger, poseStack, partialTick, host);
            poseStack.translate(0, host.getEyeHeight(Pose.STANDING), 0);
        } else {
            // Re-anchor the hugger at the host's eye point, rotate with the host's body and head there, then push it
            // forward onto the front of the hitbox — a plausible face latch for any mob shape.
            poseStack.translate(
                hostX - entityX,
                hostY + host.getEyeHeight() - entityY,
                hostZ - entityZ
            );

            poseStack.mulPose(Axis.YN.rotationDegrees(bodyYaw));
        }

        poseStack.mulPose(Axis.YN.rotationDegrees(headYaw));
        poseStack.mulPose(Axis.XP.rotationDegrees(headPitch));

        poseStack.translate(0, -facehugger.getBbHeight() / 2.0, standingWidth(host) / 2.0);
    }

    /**
     * The host's height on its feet. A lying host's own bounding box is the tiny sleeping box, but the head profiles
     * are all measured against the standing body.
     *
     * @param host the host
     * @return its standing height in blocks
     */
    private static double standingHeight(LivingEntity host) {
        return LyingHost.isLyingDown(host) ? host.getDimensions(Pose.STANDING).height() : host.getBbHeight();
    }

    /**
     * The host's width on its feet (see {@link #standingHeight}).
     *
     * @param host the host
     * @return its standing width in blocks
     */
    private static double standingWidth(LivingEntity host) {
        return LyingHost.isLyingDown(host) ? host.getDimensions(Pose.STANDING).width() : host.getBbWidth();
    }

    /**
     * Puts the pose stack into the host's body frame at the top of its standing hitbox, where every head profile is
     * measured from. Standing, the hugger already rides there (a passenger sits on top of its vehicle) and only the
     * body yaw is needed. Lying down, it is laid along the body first.
     */
    private static void enterHostBodyFrame(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        LivingEntity host,
        float bodyYaw,
        double hostHeight
    ) {
        if (LyingHost.isLyingDown(host)) {
            layAlongLyingBody(facehugger, poseStack, partialTick, host);
            poseStack.translate(0, hostHeight, 0);
            return;
        }

        poseStack.mulPose(Axis.YN.rotationDegrees(bodyYaw));
    }

    /**
     * Moves the pose stack from the hugger to the lying host's feet and turns it exactly as the host's own renderer
     * turns a sleeper, so that "up" runs along the body toward the head and "forward" points out of the face (up, for a
     * body on its back). Read from vanilla's LivingEntityRenderer and BLib's AzEntityModelRenderer, which agree:
     * <ul>
     * <li>in a bed, the body is drawn shifted (standing eye height - 0.1) toward the foot of the bed and turned by the
     * bed's direction (south 90, west 0, north 270, east 180);</li>
     * <li>anywhere else (an altar), with no shift, turned by the body yaw;</li>
     * <li>then Y(turn), Z(90), Y(270).</li>
     * </ul>
     * A standing host's renderer turns Y(180 - yaw) where the hugger's frame turns Y(-yaw); the closing Y(180) is that
     * same difference, so every head profile keeps the latch it was tuned for, only lying down.
     */
    private static void layAlongLyingBody(
        Facehugger facehugger,
        PoseStack poseStack,
        float partialTick,
        LivingEntity host
    ) {
        poseStack.translate(
            Mth.lerp(partialTick, host.xOld, host.getX()) - Mth.lerp(partialTick, facehugger.xOld, facehugger.getX()),
            Mth.lerp(partialTick, host.yOld, host.getY()) - Mth.lerp(partialTick, facehugger.yOld, facehugger.getY()),
            Mth.lerp(partialTick, host.zOld, host.getZ()) - Mth.lerp(partialTick, facehugger.zOld, facehugger.getZ())
        );

        var bed = host.getBedOrientation();
        float turn;

        if (bed != null) {
            var shift = host.getEyeHeight(Pose.STANDING) - 0.1F;
            poseStack.translate(-bed.getStepX() * shift, 0, -bed.getStepZ() * shift);
            turn = LyingHost.sleepTurn(bed);
        } else {
            turn = Mth.rotLerp(partialTick, host.yBodyRotO, host.yBodyRot);
        }

        poseStack.mulPose(Axis.YP.rotationDegrees(turn));
        poseStack.mulPose(Axis.ZP.rotationDegrees(90.0F));
        poseStack.mulPose(Axis.YP.rotationDegrees(270.0F));
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F));
    }

}
