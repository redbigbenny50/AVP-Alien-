package com.alien.client.render.block;

import com.alien.client.animation.block.ResinContainerAnimator;
import com.alien.common.gameplay.block.entity.container.ResinContainerBlockEntity;
import com.blib.api.client.render.v1.block.AzBlockEntityRenderer;
import com.blib.api.client.render.v1.block.AzBlockEntityRendererConfig;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import org.jetbrains.annotations.NotNull;
import org.joml.Quaternionf;

/**
 * Draws the resin container and its opening ribs. All strains share one geo; the texture is picked from the block the
 * block entity sits in, which is why one block entity type serves them all. Wall and ceiling orientation is done in the
 * pose stack here, so the blockstate needs no extra model variants.
 */
public class ResinContainerBlockEntityRenderer extends AzBlockEntityRenderer<ResinContainerBlockEntity> {

    private static final ResourceLocation MODEL =
        ResourceLocation.fromNamespaceAndPath("avp_alien", "geo/block/resin_container.geo.json");

    /**
     * The animator goes through {@code setAnimatorProvider}, not an override of {@code getAnimator()}: the pipeline
     * calls the supplier once and reuses the result, while a fresh instance per call has no context set and crashes
     * {@code AzAnimator.animate} with a null.
     */
    public ResinContainerBlockEntityRenderer() {
        super(
            AzBlockEntityRendererConfig.<ResinContainerBlockEntity>builder(
                container -> MODEL,
                ResinContainerBlockEntityRenderer::textureFor
            ).setAnimatorProvider(ResinContainerAnimator::new).build()
        );
    }

    @Override
    public void render(
        ResinContainerBlockEntity container,
        float partialTick,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight,
        int packedOverlay
    ) {
        // BLib applies the FACING yaw itself (rotateBlock only issues Y rotations), so this adds only the tilt: on
        // walls the top faces outward, on the ceiling it faces down. Adding a yaw here as well breaks the facing.
        var state = container.getBlockState();
        var face = state.getValue(FaceAttachedHorizontalDirectionalBlock.FACE);

        if (face != AttachFace.FLOOR) {
            var facing = state.getValue(HorizontalDirectionalBlock.FACING);

            // Rotate about the block centre: this composes after the pipeline's transform, so without the wrap it
            // pivots on the block origin and swings into the neighbour.
            poseStack.translate(0.5, 0.5, 0.5);

            if (face == AttachFace.CEILING) {
                // 180 about the facing axis, not X: a fixed-axis flip would mirror the facing and undo the pipeline's
                // yaw.
                poseStack.mulPose(ceilingRoll(facing));
            } else {
                // 90 about FACING.getCounterClockWise(), which tips the top from up to outward along FACING.
                poseStack.mulPose(wallTilt(facing));
            }

            poseStack.translate(-0.5, -0.5, -0.5);
        }

        super.render(container, partialTick, poseStack, source, packedLight, packedOverlay);
    }

    /** One texture name per container block, built once rather than every frame for every container. */
    private static final java.util.Map<Block, ResourceLocation> TEXTURES = new java.util.concurrent.ConcurrentHashMap<>();

    /** Keyed on the block, so a container knows its own strain without a synced field. */
    private static ResourceLocation textureFor(ResinContainerBlockEntity container) {
        return TEXTURES.computeIfAbsent(
            container.getBlockState().getBlock(),
            block -> ResourceLocation.fromNamespaceAndPath("avp_alien", "textures/block/" + blockName(block) + ".png")
        );
    }

    private static String blockName(Block block) {
        var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block);

        return key.getPath();
    }

    /**
     * Tips the top from up to outward along {@code facing}, for a wall mount: +90 about
     * {@code facing.getCounterClockWise()} carries +Y onto FACING.
     */
    private static Quaternionf wallTilt(Direction facing) {
        return switch (facing) {
            case NORTH -> Axis.XN.rotationDegrees(90.0F);
            case SOUTH -> Axis.XP.rotationDegrees(90.0F);
            case EAST -> Axis.ZN.rotationDegrees(90.0F);
            case WEST -> Axis.ZP.rotationDegrees(90.0F);
            default -> Axis.XP.rotationDegrees(0.0F);
        };
    }

    /** 180 about the FACING axis: keeps the yaw, turns the top down. Sign is irrelevant at 180 degrees. */
    private static Quaternionf ceilingRoll(Direction facing) {
        return facing.getAxis() == Direction.Axis.X
            ? Axis.XP.rotationDegrees(180.0F)
            : Axis.ZP.rotationDegrees(180.0F);
    }
}
