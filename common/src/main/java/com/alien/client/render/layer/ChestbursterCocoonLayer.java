package com.alien.client.render.layer;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * The chestburster's posed model drawn again in its strain's cocoon texture, fading in over {@code cocoon.grow} and
 * solid after ({@link ChestbursterCocoon#fade}). A strain without its own texture uses the base one. Drawn slightly
 * inflated so it wins the depth test over the skin beneath.
 */
public class ChestbursterCocoonLayer<T> implements AzRenderLayer<UUID, T> {

    private static final float COCOON_INFLATE = 0.02F;

    private static final ResourceLocation BASE = AlienResources.entityTextureLocation("chestburster_cocoon");

    /** Resolved once per strain: the strain's own texture if a resource pack or the mod has it, else the base. */
    private static final Map<AlienVariant, ResourceLocation> RESOLVED = new EnumMap<>(AlienVariant.class);

    private static ResourceLocation textureFor(AlienVariant variant) {
        return RESOLVED.computeIfAbsent(variant, strain -> {
            var prefix = switch (strain) {
                case NORMAL, IRRADIATED -> "";
                case ABERRANT -> "aberrant_";
                case NETHER -> "nether_";
            };

            if (prefix.isEmpty()) {
                return BASE;
            }

            var own = AlienResources.entityTextureLocation(prefix + "chestburster_cocoon");
            return Minecraft.getInstance().getResourceManager().getResource(own).isPresent() ? own : BASE;
        });
    }

    @Override
    public void preRender(AzRendererPipelineContext<UUID, T> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, T> context) {
        if (!(context.animatable() instanceof Alien alien) || !(alien instanceof ChestbursterCocoon.Holder holder)) {
            return;
        }

        var clock = holder.getCocoonClock();

        if (!clock.isCocooning()) {
            return;
        }

        var alpha = ChestbursterCocoon.fade(clock.ticks(context.partialTick()));
        var alphaInt = Math.round(alpha * 255.0F);

        if (alphaInt <= 0) {
            return;
        }

        var renderType = RenderType.entityTranslucent(textureFor(alien.getVariant()));
        var renderColor = (alphaInt << 24) | 0xFFFFFF;

        var previousRenderType = context.renderType();
        var previousRenderColor = context.renderColor();
        var previousVertexConsumer = context.vertexConsumer();
        var previousCubeInflate = context.cubeInflate();

        context.setRenderType(renderType);
        context.setRenderColor(renderColor);
        context.setVertexConsumer(context.multiBufferSource().getBuffer(renderType));
        context.setCubeInflate(COCOON_INFLATE);

        try {
            context.rendererPipeline().reRender(context);
        } finally {
            context.setCubeInflate(previousCubeInflate);
            context.setRenderType(previousRenderType);
            context.setRenderColor(previousRenderColor);
            context.setVertexConsumer(previousVertexConsumer);
        }
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, T> context, AzBone bone) {}
}
