package com.alien.client.render.layer;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;

import java.util.UUID;

public class MoltLayer<T> implements AzRenderLayer<UUID, T> {

    private static final float MOLT_INFLATE = 0.025F;

    /** Distance from the camera (blocks) where the shell starts fading out. */
    private static final double FADE_START = 16.0;

    /**
     * Distance (blocks) where the shell is gone. It is a second full model pass in a sorted translucent batch, so
     * skipping it far away saves the most; fading avoids popping.
     */
    private static final double FADE_END = 32.0;

    private static final double FADE_START_SQR = FADE_START * FADE_START;

    private static final double FADE_END_SQR = FADE_END * FADE_END;

    /**
     * Tint for the shed skin. It multiplies the alien's texture, so it must be near-black to read as a dark translucent
     * shell; a light tint makes a pale, swollen-looking copy. Not zero, so it doesn't flatten into a pure silhouette
     * against dark hive walls.
     */
    private static final int MOLT_TINT_R = 12;

    private static final int MOLT_TINT_G = 12;

    private static final int MOLT_TINT_B = 12;

    @Override
    public void preRender(AzRendererPipelineContext<UUID, T> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, T> context) {
        var animatable = context.animatable();

        if (!(animatable instanceof Alien alien)) {
            return;
        }

        var alpha = alien.moltAlpha.get();

        if (alpha <= 0.001F) {
            return;
        }

        // Distance fade: checked before any render state is touched, so far-away molting aliens cost nothing here.
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        var distanceSqr = alien.distanceToSqr(camera);

        if (distanceSqr >= FADE_END_SQR) {
            return;
        }

        if (distanceSqr > FADE_START_SQR) {
            var distance = Math.sqrt(distanceSqr);
            alpha *= (float) Mth.clamp((FADE_END - distance) / (FADE_END - FADE_START), 0.0, 1.0);
        }

        var alphaInt = (int) (alpha * 128);

        if (alphaInt <= 0) {
            return;
        }

        var config = context.rendererPipeline().config();
        var textureLocation = config.textureLocation(context.currentEntity(), animatable);
        var renderType = RenderType.entityTranslucent(textureLocation);
        var renderColor = (alphaInt << 24) | (MOLT_TINT_R << 16) | (MOLT_TINT_G << 8) | MOLT_TINT_B;

        var previousRenderType = context.renderType();
        var previousRenderColor = context.renderColor();
        var previousVertexConsumer = context.vertexConsumer();
        var previousCubeInflate = context.cubeInflate();

        context.setRenderType(renderType);
        context.setRenderColor(renderColor);
        context.setVertexConsumer(context.multiBufferSource().getBuffer(renderType));
        context.setCubeInflate(MOLT_INFLATE);

        try {
            context.rendererPipeline().reRender(context);
        } finally {
            // Leave the context as later layers expect it (e.g. a glow layer re-rendering after this one).
            context.setCubeInflate(previousCubeInflate);
            context.setRenderType(previousRenderType);
            context.setRenderColor(previousRenderColor);
            context.setVertexConsumer(previousVertexConsumer);
        }
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, T> context, AzBone bone) {}
}
