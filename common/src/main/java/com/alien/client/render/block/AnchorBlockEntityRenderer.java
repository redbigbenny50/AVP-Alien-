package com.alien.client.render.block;

import com.alien.client.render.QueenShackleAnchorCache;
import com.alien.common.gameplay.block.capture.anchor.AnchorBlock;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.registry.init.item.AlienItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;

/**
 * Draws the anchor geo (as an item, like the head trophies) oriented to its mount surface: floor upright, ceiling
 * flipped, wall tilted onto the surface, each yawed by FACING. All three render with the {@code FIXED} display context.
 */
public class AnchorBlockEntityRenderer implements BlockEntityRenderer<AnchorBlockEntity> {

    /**
     * Always render, even with the anchor block off screen: the chain runs from here to the queen, so culling with the
     * anchor's chunk section made the whole chain vanish while most of it was still in view. Vanilla does the same for
     * beacon beams.
     */
    @Override
    public boolean shouldRenderOffScreen(AnchorBlockEntity blockEntity) {
        return true;
    }

    /**
     * Chains stay visible further out than a normal block entity (vanilla default 64), since players usually back away
     * from the queen while placing them.
     */
    @Override
    public int getViewDistance() {
        return 128;
    }

    /**
     * How far each plate is pushed into its mounting surface to seat flush, in blocks (~0.43 px): down on the floor, up
     * on the ceiling, into the wall along FACING. Tune if a plate floats or sinks.
     */
    private static final double SEAT_OFFSET = 0.027;

    @Override
    public void render(
        @NotNull AnchorBlockEntity entity,
        float partialTick,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight,
        int packedOverlay
    ) {
        var state = entity.getBlockState();
        if (!(state.getBlock() instanceof AnchorBlock)) {
            return;
        }

        var face = state.getValue(FaceAttachedHorizontalDirectionalBlock.FACE);
        var facing = state.getValue(HorizontalDirectionalBlock.FACING);

        poseStack.pushPose();

        switch (face) {
            case FLOOR -> {
                poseStack.translate(0.5, 0.5 - SEAT_OFFSET, 0.5);
                poseStack.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
            }
            case CEILING -> {
                poseStack.translate(0.5, 0.5 + SEAT_OFFSET, 0.5);
                poseStack.mulPose(Axis.ZP.rotationDegrees(180.0F));
                poseStack.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
            }
            case WALL -> {
                poseStack.translate(
                    0.5 - facing.getStepX() * SEAT_OFFSET,
                    0.5,
                    0.5 - facing.getStepZ() * SEAT_OFFSET
                );
                poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - facing.toYRot()));
                poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
            }
        }

        // The item pipeline (vanilla's -0.5 centering plus AzItemRenderer's re-center) puts the geo base half a block
        // up local +Y. Each rotation above points local +Y away from the mount surface, so this one pull-back in local
        // space seats the floor, ceiling and wall plates alike.
        poseStack.translate(0.0, -0.5, 0.0);

        // No wall/ground transform toggling here: AzItemRenderer never reads BLibItemTransformOverrides.
        var mc = Minecraft.getInstance();
        mc.getItemRenderer()
            .renderStatic(
                new ItemStack(AlienItems.ANCHOR.get()),
                ItemDisplayContext.FIXED,
                packedLight,
                packedOverlay,
                poseStack,
                source,
                entity.getLevel(),
                0
            );

        poseStack.popPose();

        renderChainIfBound(entity, partialTick, poseStack, source, packedLight);
    }

    /** Draws the capture chain from the anchor's bind point to the held mob, if any. */
    private void renderChainIfBound(
        AnchorBlockEntity entity,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource source,
        int packedLight
    ) {
        int netId = entity.getBoundMobNetId();
        if (netId < 0 || entity.getLevel() == null) {
            return;
        }
        Entity bound = entity.getLevel().getEntity(netId);
        if (!(bound instanceof LivingEntity mob)) {
            return;
        }

        // Only the mob actually bound here: a network id the client was later given for another entity must not draw
        // this anchor's chain to it.
        var boundUuid = entity.getBoundMobId();
        if (boundUuid != null && !boundUuid.equals(mob.getUUID())) {
            return;
        }

        BlockPos pos = entity.getBlockPos();
        Vec3 origin = new Vec3(pos.getX(), pos.getY(), pos.getZ());

        Vec3 start = entity.chainAnchorPoint().subtract(origin);
        Vec3 mobPoint = shackleAttachPoint(mob, entity.getShackleSlot(), partialTick);
        Vec3 end = mobPoint.subtract(origin);

        Vec3 cameraLocal = Minecraft.getInstance().gameRenderer.getMainCamera()
            .getPosition()
            .subtract(origin);

        ChainRenderer.render(
            poseStack,
            source,
            start,
            end,
            cameraLocal,
            packedLight,
            com.alien.common.gameplay.capture.CaptureChainMetal.chainTexture(entity.getChainMetal())
        );
    }

    // ---- queen shackle attach points ----

    /**
     * World attach point for a chain. A queen shackle slot uses the animated bone position {@code ShackleAnchorLayer}
     * publishes each frame, falling back to a generic body point if she has not rendered recently. Non-queen mobs
     * ({@code slot < 0}) always use the generic point.
     */
    private static Vec3 shackleAttachPoint(LivingEntity mob, int slot, float partialTick) {
        if (slot >= 0) {
            Vec3 bonePos = QueenShackleAnchorCache.get(mob.getId(), boneIndexFor(slot));
            if (bonePos != null) {
                return bonePos;
            }
        }
        return mob.getPosition(partialTick).add(0.0, mob.getBbHeight() * 0.6, 0.0);
    }

    /** Maps a bind slot to its shackle bone: slots 0,4 left arm; 1,5 right arm; 2,3,6,7 neck. */
    private static int boneIndexFor(int slot) {
        return switch (slot % 4) {
            case 0 -> QueenShackleAnchorCache.LEFT_ARM;
            case 1 -> QueenShackleAnchorCache.RIGHT_ARM;
            default -> QueenShackleAnchorCache.NECK;
        };
    }
}
