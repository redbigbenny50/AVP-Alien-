package com.alien.client.render;

import com.alien.client.render.block.ChainRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Draws the capture-chain tether from the player's hand to a held mob, before it is bound to an anchor. Uses the same
 * sagging ribbon as the anchor; {@code MixinEntityRenderer_CaptureChainLeash} calls {@link #render}.
 */
public final class CaptureChainLeashRenderer {

    private CaptureChainLeashRenderer() {}

    /**
     * Draws the chain from {@code holder}'s rope-hold position to {@code entity}'s body. The pose stack is at the
     * entity's render origin (as in vanilla {@code EntityRenderer#renderLeash}), so coordinates are entity-local.
     */
    public static void render(
        Entity entity,
        Entity holder,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource buffer
    ) {
        Vec3 entityPos = entity.getPosition(partialTick);

        // Attach to the body centre line, not vanilla's leash offset (built for cow-sized mobs, it floats above a
        // queen). 0.6 height matches AnchorBlockEntityRenderer's fallback so the chain doesn't jump when anchored.
        Vec3 start = new Vec3(0.0, entity.getBbHeight() * 0.6, 0.0);

        // Holder hand and camera, in the same entity-local frame.
        Vec3 end = holder.getRopeHoldPosition(partialTick).subtract(entityPos);
        Vec3 camLocal = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().subtract(entityPos);

        int light = LevelRenderer.getLightColor(entity.level(), entity.blockPosition());

        ChainRenderer.render(
            poseStack,
            buffer,
            start,
            end,
            camLocal,
            light,
            com.alien.common.gameplay.capture.CaptureChainMetal.chainTexture(CaptureHoldClientState.metalOf(entity))
        );
    }
}
