package com.alien.client.render.entity;

import com.alien.client.animation.entity.ChestbursterAnimator;
import com.alien.client.render.AlienRenderResourceCache;
import com.alien.client.render.layer.MoltLayer;
import com.alien.common.gameplay.entity.living.alien.chestburster.Chestburster;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

public class ChestbursterRenderer extends AzEntityRenderer<Chestburster> {

    private static final String NAME = "chestburster";

    private static final AlienRenderResourceCache RESOURCE_CACHE = new AlienRenderResourceCache(NAME, RenderType::entityCutoutNoCull);

    public ChestbursterRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.builder(ChestbursterRenderer::modelLocation, ChestbursterRenderer::textureLocation)
                .setRenderType(ChestbursterRenderer::renderType)
                .setAnimatorProvider(ChestbursterAnimator::new)
                .addRenderLayer(new MoltLayer<>())
                // [stated] Oct 21 - covered in its host's blood at birth, fading over two minutes.
                .addRenderLayer(new com.alien.client.render.layer.ChestbursterBloodLayer<>())
                .addRenderLayer(new com.alien.client.render.layer.ChestbursterCocoonLayer<>())
                .build(),
            context
        );
    }

    private static ResourceLocation modelLocation(Chestburster chestburster) {
        return RESOURCE_CACHE.getOrCreateModelLocationForVariant(AlienVariant.NORMAL, chestburster.isRoyal());
    }

    private static RenderType renderType(Chestburster chestburster) {
        if (showsBoiler(chestburster)) {
            return BOILER_RENDER_TYPES.computeIfAbsent(
                chestburster.getVariant(),
                variant -> RenderType.entityCutoutNoCull(boilerTexture(variant))
            );
        }

        return RESOURCE_CACHE.getOrCreateRenderTypeForVariant(chestburster.getVariant(), chestburster.isRoyal());
    }

    private static ResourceLocation textureLocation(Chestburster chestburster) {
        if (showsBoiler(chestburster)) {
            return boilerTexture(chestburster.getVariant());
        }

        return RESOURCE_CACHE.getOrCreateTextureLocationForVariant(chestburster.getVariant(), chestburster.isRoyal());
    }

    /**
     * [stated] Oct 19 - "when a chest burster is set to turn into a boiler use this texture instead of the normal one".
     * A chestburster born of an irradiated host is destined to become a boiler (Alien.isBoilerDestined, now synced to
     * clients for exactly this), and wears the boiler texture of its strain from birth: boiler_chestburster,
     * boiler_aberrant_chestburster, boiler_nether_chestburster. Royals have no boiler texture and keep their own. (The
     * other routes to a boiler - gene decay, acid volatility - are only rolled at the moment it grows, so nothing can
     * show them early.)
     */
    private static boolean showsBoiler(Chestburster chestburster) {
        return !chestburster.isRoyal() && chestburster.isBoilerDestined();
    }

    private static final java.util.Map<AlienVariant, ResourceLocation> BOILER_TEXTURES = new java.util.EnumMap<>(AlienVariant.class);

    private static final java.util.Map<AlienVariant, RenderType> BOILER_RENDER_TYPES = new java.util.EnumMap<>(AlienVariant.class);

    private static ResourceLocation boilerTexture(AlienVariant variant) {
        return BOILER_TEXTURES.computeIfAbsent(
            variant,
            strain -> com.alien.AlienResources.entityTextureLocation(
                switch (strain) {
                    case ABERRANT -> "boiler_aberrant_chestburster";
                    case NETHER -> "boiler_nether_chestburster";
                    case NORMAL, IRRADIATED -> "boiler_chestburster";
                }
            )
        );
    }
}
