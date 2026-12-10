package com.alien.client.render.block;

import com.alien.common.gameplay.block.entity.queen.QueenHeadBlockEntity;
import com.alien.common.gameplay.block.queen.QueenHeadBlock;
import com.alien.common.gameplay.block.queen.QueenHeadVariant;
import com.alien.common.gameplay.block.queen.QueenWallHeadBlock;
import com.alien.common.registry.init.item.AlienItems;
import com.blib.api.client.render.v1.item.BLibItemTransformOverrides;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.properties.RotationSegment;
import org.jetbrains.annotations.NotNull;

/**
 * Renders placed {@link QueenHeadBlockEntity}s through the queen-head item's
 * {@link com.blib.api.client.render.v1.item.BLibGeoBoneItemRenderer}, via
 * {@link net.minecraft.client.renderer.entity.ItemRenderer#renderStatic} with {@link ItemDisplayContext#FIXED}. Floor
 * heads rotate by {@code ROTATION_16}; wall heads face out from {@code FACING}.
 */
public class QueenHeadBlockEntityRenderer implements BlockEntityRenderer<QueenHeadBlockEntity> {

    public QueenHeadBlockEntityRenderer() {
        // The Context arg isn't needed; the loader hooks create one renderer per block entity type.
    }

    @Override
    public void render(
        @NotNull QueenHeadBlockEntity entity,
        float partialTick,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight,
        int packedOverlay
    ) {
        var variant = entity.variant();

        if (variant == null) {
            return;
        }

        var stack = itemStackFor(variant);
        var state = entity.getBlockState();
        var block = state.getBlock();
        boolean isWall;

        poseStack.pushPose();

        if (block instanceof QueenHeadBlock) {
            // Floor: rotate by ROTATION_16 around the block center; the rest of the pose comes from the `.fixed(...)`
            // transform.
            poseStack.translate(0.5, 0.0, 0.5);
            int seg = state.getValue(QueenHeadBlock.ROTATION);
            float yawDeg = RotationSegment.convertToDegrees(seg);
            poseStack.mulPose(Axis.YP.rotationDegrees(-yawDeg));
            isWall = false;
        } else if (block instanceof QueenWallHeadBlock) {
            // Wall: anchor at block center and face outward. Tilt and fine placement come from the `.fixedWall(...)`
            // transform,
            // which BLib selects when RENDER_AS_WALL_BLOCK is true.
            poseStack.translate(0.5, 0.5, 0.5);
            Direction facing = state.getValue(QueenWallHeadBlock.FACING);
            float yawDeg = facing.toYRot();
            poseStack.mulPose(Axis.YP.rotationDegrees(180f - yawDeg));
            isWall = true;
        } else {
            poseStack.popPose();
            return;
        }

        // Set BLib's fixed-surface flags so the item renderer picks the block-placement transform; try/finally so an
        // exception in renderStatic can't leak the flag to later renders.
        var mc = Minecraft.getInstance();
        var priorWall = BLibItemTransformOverrides.isRenderAsWallBlock();
        var priorGround = BLibItemTransformOverrides.isRenderAsGroundBlock();
        BLibItemTransformOverrides.setRenderAsWallBlock(isWall);
        BLibItemTransformOverrides.setRenderAsGroundBlock(!isWall);

        try {
            mc.getItemRenderer()
                .renderStatic(
                    stack,
                    ItemDisplayContext.FIXED,
                    packedLight,
                    packedOverlay,
                    poseStack,
                    source,
                    entity.getLevel(),
                    0
                );
        } finally {
            BLibItemTransformOverrides.setRenderAsWallBlock(priorWall);
            BLibItemTransformOverrides.setRenderAsGroundBlock(priorGround);
        }

        poseStack.popPose();
    }

    /** One display stack per head, built once: the renderer draws every frame and only reads the stack. */
    private static final java.util.Map<QueenHeadVariant, ItemStack> STACKS = new java.util.EnumMap<>(QueenHeadVariant.class);

    private static ItemStack itemStackFor(QueenHeadVariant variant) {
        return STACKS.computeIfAbsent(variant, QueenHeadBlockEntityRenderer::newStack);
    }

    private static ItemStack newStack(QueenHeadVariant variant) {
        return switch (variant) {
            case QUEEN -> new ItemStack(AlienItems.QUEEN_HEAD.get());
            case ABERRANT -> new ItemStack(AlienItems.ABERRANT_QUEEN_HEAD.get());
            case IRRADIATED -> new ItemStack(AlienItems.IRRADIATED_QUEEN_HEAD.get());
            case NETHER -> new ItemStack(AlienItems.NETHER_QUEEN_HEAD.get());
        };
    }
}
