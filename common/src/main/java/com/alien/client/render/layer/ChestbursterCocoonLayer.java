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
 * [stated] Oct 19 - "the layer 'chestburster_cocoon' would begin to fade in during the cocoon.grow animation". The
 * chestburster's own posed model drawn again in its strain's cocoon texture, fading from nothing to solid over
 * {@code cocoon.grow} and solid from then on ({@link ChestbursterCocoon#fade}), so by the time it pulses it is wholly
 * wrapped.
 * <p>
 * Textures: {@code chestburster_cocoon}, {@code aberrant_chestburster_cocoon}, {@code nether_chestburster_cocoon} -
 * royal and predalien chestbursters use their strain's. [stated] the aberrant and nether ones are still to come, so a
 * strain whose texture is missing uses the base one rather than drawing the missing-texture checkerboard. No irradiated
 * one: [stated] that strain has no young.
 * </p>
 * <p>
 * Drawn a hair larger than the body underneath (as the molt shell is), so it always wins the depth test - no z-fighting
 * with the skin it covers.
 * </p>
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
