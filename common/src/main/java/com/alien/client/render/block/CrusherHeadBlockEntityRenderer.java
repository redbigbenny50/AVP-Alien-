package com.alien.client.render.block;

import com.alien.common.gameplay.block.crusher.CrusherHeadBlock;
import com.alien.common.gameplay.block.crusher.CrusherHeadVariant;
import com.alien.common.gameplay.block.crusher.CrusherWallHeadBlock;
import com.alien.common.gameplay.block.entity.crusher.CrusherHeadBlockEntity;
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
 * Renders placed {@link CrusherHeadBlockEntity}s through the crusher-head item's
 * {@link com.blib.api.client.render.v1.item.BLibGeoBoneItemRenderer}, via
 * {@link net.minecraft.client.renderer.entity.ItemRenderer#renderStatic} with {@link ItemDisplayContext#FIXED}.
 * <p>
 * Floor heads turn by the 16-step {@code ROTATION} blockstate; wall heads face out from {@code FACING}.
 */
public class CrusherHeadBlockEntityRenderer implements BlockEntityRenderer<CrusherHeadBlockEntity> {

    public CrusherHeadBlockEntityRenderer() {
        // No Context needed; the loader hooks create one renderer per block entity type.
    }

    @Override
    public void render(
        @NotNull CrusherHeadBlockEntity entity,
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

        if (block instanceof CrusherHeadBlock) {
            // Floor: centre on the block and turn by ROTATION_16 segments to match the placer's facing. The rest of the
            // pose comes from the renderer's fixed(...) transform.
            poseStack.translate(0.5, 0.0, 0.5);
            int seg = state.getValue(CrusherHeadBlock.ROTATION);
            float yawDeg = RotationSegment.convertToDegrees(seg);
            poseStack.mulPose(Axis.YP.rotationDegrees(-yawDeg));
            isWall = false;
        } else if (block instanceof CrusherWallHeadBlock) {
            // Wall: anchor at the block centre and face the head outward. Tilt and fine positioning come from the
            // renderer's fixedWall(...) transform, which BLib selects when RENDER_AS_WALL_BLOCK is set.
            poseStack.translate(0.5, 0.5, 0.5);
            Direction facing = state.getValue(CrusherWallHeadBlock.FACING);
            float yawDeg = facing.toYRot();
            poseStack.mulPose(Axis.YP.rotationDegrees(180f - yawDeg));
            isWall = true;
        } else {
            poseStack.popPose();
            return;
        }

        // Set BLib's fixed-surface flags so the item renderer picks the block-placement transform. try/finally so an
        // exception can't leak the flag to later renders.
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
    private static final java.util.Map<CrusherHeadVariant, ItemStack> STACKS = new java.util.EnumMap<>(CrusherHeadVariant.class);

    private static ItemStack itemStackFor(CrusherHeadVariant variant) {
        return STACKS.computeIfAbsent(variant, CrusherHeadBlockEntityRenderer::newStack);
    }

    private static ItemStack newStack(CrusherHeadVariant variant) {
        return switch (variant) {
            case CRUSHER -> new ItemStack(AlienItems.CRUSHER_HEAD.get());
            case ABERRANT -> new ItemStack(AlienItems.ABERRANT_CRUSHER_HEAD.get());
            case IRRADIATED -> new ItemStack(AlienItems.IRRADIATED_CRUSHER_HEAD.get());
            case NETHER -> new ItemStack(AlienItems.NETHER_CRUSHER_HEAD.get());
        };
    }
}
