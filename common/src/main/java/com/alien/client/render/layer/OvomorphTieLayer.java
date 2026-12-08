package com.alien.client.render.layer;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * Draws the lead or titanium cord binding a tied egg: a second pass of the egg model with a tie overlay texture (128 x
 * 128, same UVs as the egg textures). The binding wraps the egg walls near the top, never the petals or resin. Normal
 * and royal eggs share one UV layout, so one overlay per tie fits both.
 */
public class OvomorphTieLayer implements AzRenderLayer<UUID, Ovomorph> {

    private static final ResourceLocation LEAD = AlienResources.entityTextureLocation("ovomorph_tie_lead");

    private static final ResourceLocation CORD = AlienResources.entityTextureLocation("ovomorph_tie_cord");

    /**
     * Inflate for the binding pass so it never z-fights the egg's own cubes: 0.006 blocks per face, too small to see.
     * Half the molt shell's inflate.
     */
    private static final float TIE_INFLATE = 0.012F;

    @Override
    public void preRender(AzRendererPipelineContext<UUID, Ovomorph> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, Ovomorph> context) {
        var egg = context.animatable();
        var tie = egg.tiedWith.get();

        if (tie == Ovomorph.TIED_NONE) {
            return;
        }

        var renderType = RenderType.entityCutoutNoCull(tie == Ovomorph.TIED_CORD ? CORD : LEAD);
        var previousRenderType = context.renderType();
        var previousVertexConsumer = context.vertexConsumer();
        var previousSkipFlatCubes = context.skipFlatCubes();
        var previousCubeInflate = context.cubeInflate();

        context.setRenderType(renderType);
        context.setVertexConsumer(context.multiBufferSource().getBuffer(renderType));
        // The vein planes on the floor are not tied.
        context.setSkipFlatCubes(true);
        context.setCubeInflate(TIE_INFLATE);

        try {
            context.rendererPipeline().reRender(context);
        } finally {
            context.setCubeInflate(previousCubeInflate);
            context.setSkipFlatCubes(previousSkipFlatCubes);
            context.setRenderType(previousRenderType);
            context.setVertexConsumer(previousVertexConsumer);
        }
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, Ovomorph> context, AzBone bone) {}
}
