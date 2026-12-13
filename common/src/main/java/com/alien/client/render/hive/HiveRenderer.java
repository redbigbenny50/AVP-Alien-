package com.alien.client.render.hive;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.phys.Vec3;

/**
 * Loader-agnostic draw logic for the hive debug overlay. Each loader's world-render hook supplies the pose stack,
 * buffer source and camera position, then calls {@link #render}.
 * <p>
 * Three see-through wireframe layers per cached hive: claimed chunk columns (cyan), the [floorY, ceilingY] slab band
 * (red) and the 4-block bleed margin (magenta). The lines are drawn on their own with depth testing off, not through
 * the shared buffer: RenderType.lines() switches depth testing back on as it draws, which hid them behind terrain.
 */
public final class HiveRenderer {

    private static final int BLEED = 4;

    // r, g, b, a. Claim columns are dimmer so the slab reads as the prominent layer.
    private static final float[] CLAIM_RGBA = { 0.2f, 0.7f, 1.0f, 0.35f };

    private static final float[] SLAB_RGBA = { 1.0f, 0.15f, 0.15f, 1.0f };

    private static final float[] BLEED_RGBA = { 0.95f, 0.2f, 0.95f, 0.7f };

    private HiveRenderer() {}

    public static void render(PoseStack poseStack, MultiBufferSource.BufferSource buffers, Vec3 camera) {
        var hives = ClientHiveRenderCache.current();
        if (hives.isEmpty()) {
            return;
        }

        var level = Minecraft.getInstance().level;
        var worldBottom = level != null ? level.getMinBuildHeight() : -64;
        var worldTop = level != null ? level.getMaxBuildHeight() : 320;

        var consumer = Tesselator.getInstance().begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);

        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);

        for (var hive : hives) {
            var floorY = hive.floorY();
            var ceilingY = hive.ceilingY();

            for (var chunk : hive.chunks()) {
                var minX = (double) chunk.getMinBlockX();
                var minZ = (double) chunk.getMinBlockZ();
                var maxX = (double) chunk.getMaxBlockX() + 1;
                var maxZ = (double) chunk.getMaxBlockZ() + 1;

                // Claimed chunk column (cyan) - full world height: true ownership extent.
                box(poseStack, consumer, minX, worldBottom, minZ, maxX, worldTop, maxZ, CLAIM_RGBA);
                // Slab band (red): the outer box plus a rectangle at every Y level, so it reads as a dense band.
                box(poseStack, consumer, minX, floorY, minZ, maxX, ceilingY, maxZ, SLAB_RGBA);
                for (var y = floorY; y <= ceilingY; y++) {
                    // A near-flat box at height y is a horizontal rectangle loop at that level.
                    box(poseStack, consumer, minX, y, minZ, maxX, y, maxZ, SLAB_RGBA);
                }
                // Bleed zone (magenta): one box expanded by BLEED on every axis around the slab. Adjacent chunks'
                // shells overlap, which reads as one margin round the footprint; fine for a debug overlay.
                box(
                    poseStack,
                    consumer,
                    minX - BLEED,
                    floorY - BLEED,
                    minZ - BLEED,
                    maxX + BLEED,
                    ceilingY + BLEED,
                    maxZ + BLEED,
                    BLEED_RGBA
                );
            }
        }

        poseStack.popPose();

        var mesh = consumer.build();

        if (mesh == null) {
            return;
        }

        // Depth testing off so the wireframe shows through terrain; blending on for the dimmer layers.
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getRendertypeLinesShader);
        RenderSystem.lineWidth(2.5F);

        BufferUploader.drawWithShader(mesh);

        RenderSystem.lineWidth(1.0F);
        RenderSystem.enableCull();
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void box(
        PoseStack poseStack,
        com.mojang.blaze3d.vertex.VertexConsumer consumer,
        double minX,
        double minY,
        double minZ,
        double maxX,
        double maxY,
        double maxZ,
        float[] rgba
    ) {
        LevelRenderer.renderLineBox(
            poseStack,
            consumer,
            minX,
            minY,
            minZ,
            maxX,
            maxY,
            maxZ,
            rgba[0],
            rgba[1],
            rgba[2],
            rgba[3]
        );
    }
}
