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
 * [stated] Oct 19 - a tied egg shows what ties it: "a lead wrapped around and binding an egg" - one horizontal binding
 * near the top of the egg, not on the petals, and never over the resin. Painted on an overlay at the egg textures' own
 * 128 x 128, on the outside face of the egg walls (all four walls share it): three strands, each built on its own shade
 * (lightest on top, darkest at the bottom) with a twist pattern, in the lead's browns or the titanium cord's tans.
 * Texels where any strain's egg has a hole, and the lighter olive resin strands, are left bare. Drawn as a second pass
 * of the egg's model, the way the molt shell is. Normal and royal eggs share one UV layout, so one overlay per tie fits
 * both.
 */
public class OvomorphTieLayer implements AzRenderLayer<UUID, Ovomorph> {

    private static final ResourceLocation LEAD = AlienResources.entityTextureLocation("ovomorph_tie_lead");

    private static final ResourceLocation CORD = AlienResources.entityTextureLocation("ovomorph_tie_cord");

    /**
     * [stated] Oct 19 - "make sure there is no z fighting". The binding pass redraws the egg's own cubes, so without
     * this it would sit at EXACTLY the shell's depth and flicker against it. Each cube is grown by this much in total
     * (BLib adds it to the cube's extent, half to each side): 0.006 of a block per face, about a tenth of a model pixel
     * - enough to always win the depth test, too little to see a gap. Half the molt shell's inflate.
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
