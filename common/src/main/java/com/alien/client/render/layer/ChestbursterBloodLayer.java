package com.alien.client.render.layer;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * [stated] Oct 21 - a newborn chestburster comes out covered in its host's blood, which fades over time. The greyscale
 * {@code bw_blood_chest_layer} texture, tinted with the host's blood colour (the guns' splatter colours - red for
 * humans and most mobs, glowing green for a yautja, white for a synthetic ...; see Alien.setBirthBlood), drawn over the
 * body and fading from solid to nothing over two minutes. Yautja blood glows: drawn full-bright. Nothing at all once
 * dry.
 */
public class ChestbursterBloodLayer<T> implements AzRenderLayer<UUID, T> {

    private static final ResourceLocation BLOOD = AlienResources.entityTextureLocation("bw_blood_chest_layer");

    private static final float BLOOD_INFLATE = 0.01F;

    @Override
    public void preRender(AzRendererPipelineContext<UUID, T> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, T> context) {
        if (!(context.animatable() instanceof Alien alien)) {
            return;
        }

        var colour = alien.birthBloodColour();
        var left = alien.birthBloodLeft(context.partialTick());

        if (colour == 0 || left <= 0.0F) {
            return;
        }

        var alphaInt = Math.round(left * 255.0F);

        if (alphaInt <= 0) {
            return;
        }

        var glowing = (colour >>> 24) == 0xFF;
        var renderType = glowing ? RenderType.entityTranslucentEmissive(BLOOD) : RenderType.entityTranslucent(BLOOD);
        var renderColor = (alphaInt << 24) | (colour & 0xFFFFFF);

        var previousRenderType = context.renderType();
        var previousRenderColor = context.renderColor();
        var previousVertexConsumer = context.vertexConsumer();
        var previousCubeInflate = context.cubeInflate();
        var previousLight = context.packedLight();

        context.setRenderType(renderType);
        context.setRenderColor(renderColor);
        context.setVertexConsumer(context.multiBufferSource().getBuffer(renderType));
        context.setCubeInflate(BLOOD_INFLATE);

        if (glowing) {
            context.setPackedLight(LightTexture.FULL_BRIGHT);
        }

        try {
            context.rendererPipeline().reRender(context);
        } finally {
            context.setCubeInflate(previousCubeInflate);
            context.setRenderType(previousRenderType);
            context.setRenderColor(previousRenderColor);
            context.setVertexConsumer(previousVertexConsumer);
            context.setPackedLight(previousLight);
        }
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, T> context, com.blib.api.client.model.v1.AzBone bone) {}
}
