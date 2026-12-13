package com.alien.client.render.entity;

import com.alien.AlienResources;
import com.alien.client.animation.entity.QueenAnimator;
import com.alien.client.render.AlienLod;
import com.alien.client.render.AlienRenderResourceCache;
import com.alien.client.render.layer.MoltLayer;
import com.alien.client.render.layer.PraetorianRenderedLimbPickerLayer;
import com.alien.client.render.layer.RadiationGlowLayer;
import com.alien.client.render.layer.ShackleAnchorLayer;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

public class QueenRenderer extends AzEntityRenderer<Queen> {

    private static final String NAME = "queen";

    private static final AlienRenderResourceCache RESOURCE_CACHE = new AlienRenderResourceCache(NAME, RenderType::entityCutoutNoCull);

    public QueenRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.builder(QueenRenderer::modelLocation, QueenRenderer::textureLocation)
                .setRenderType(QueenRenderer::renderType)
                .setBoneTextureOverrideProvider(QueenRenderer::boneTexture)
                .setBoneRenderTypeOverrideProvider(QueenRenderer::boneRenderType)
                .setBoneVisibilityFilter(QueenRenderer::shouldHideBone)
                .setAnimatorProvider(QueenAnimator::new)
                .addRenderLayer(new RadiationGlowLayer<>())
                .addRenderLayer(new MoltLayer<>())
                .addRenderLayer(new ShackleAnchorLayer<>())
                .addRenderLayer(new PraetorianRenderedLimbPickerLayer<>())
                .setShadowRadius(1F)
                .withLodConfig(AlienLod.CONFIG)
                .build(),
            context
        );
    }

    /** Shackles (neck + both arms) draw from their own sheet, not the queen body sheet. */
    private static final ResourceLocation ATTACHMENTS_TEXTURE =
        AlienResources.entityTextureLocation("queen_attachments");

    private static final ResourceLocation INHIBITOR_TEXTURE =
        AlienResources.entityTextureLocation("queen_inhibitor");

    private static final ResourceLocation TRACKER_TEXTURE =
        AlienResources.entityTextureLocation("queen_tracker");

    // Body bones return null so overlay passes (frost, net, radiation glow, molt) draw their own texture on her;
    // overriding every bone made them all draw the body sheet. Null is safe: BLib resets each bone's texture override,
    // null included.

    /**
     * Per-bone texture: the attachments bolted onto her (shackles, inhibitor, tracker) draw from their own sheets.
     * Every other bone returns null and uses whatever the pass is drawing (her variant sheet, or frost, net or glow).
     * Visibility is decided in {@link #shouldHideBone}.
     */
    private static ResourceLocation boneTexture(AzBone bone) {
        return switch (bone.getName()) {
            case "gNeckShackle", "gLeftArmShackle", "gRightArmShackle" -> ATTACHMENTS_TEXTURE;
            case "gInhibitor" -> INHIBITOR_TEXTURE;
            case "gTracker" -> TRACKER_TEXTURE;
            default -> null; // the pass's own texture - BLib resets the override for every bone
        };
    }

    /**
     * Per-bone render type, the twin of {@link #boneTexture}: without it the attachment bones draw into the body's
     * render type and their own sheet is never sampled, so they render blank. Everything else falls through (null) to
     * the body render type.
     */
    private static RenderType boneRenderType(AzBone bone) {
        return switch (bone.getName()) {
            case "gNeckShackle", "gLeftArmShackle", "gRightArmShackle" -> RenderType.entityCutoutNoCull(ATTACHMENTS_TEXTURE);
            case "gInhibitor" -> RenderType.entityCutoutNoCull(INHIBITOR_TEXTURE);
            case "gTracker" -> RenderType.entityCutoutNoCull(TRACKER_TEXTURE);
            default -> null; // the pass's own render type
        };
    }

    /**
     * Per-bone visibility from capture state; returns true to hide. This must be the renderer's visibility filter, not
     * setHidden() in the animator: BLib resets hidden flags every frame before drawing. Shackles reveal by chain count
     * (1 left arm, 2 right arm, 3+ neck); inhibitor and tracker show with their flags.
     */
    private static boolean shouldHideBone(AzBone bone, Queen queen) {
        var chains = queen.bindChainCount.get();
        return switch (bone.getName()) {
            case "gLeftArmShackle" -> chains < 1;
            case "gRightArmShackle" -> chains < 2;
            case "gNeckShackle" -> chains < 3;
            case "gInhibitor" -> !queen.isInhibited();
            case "gTracker" -> !queen.isTracked();
            default -> false;
        };
    }

    private static ResourceLocation modelLocation(Queen queen) {
        return RESOURCE_CACHE.getOrCreateModelLocationForVariant(AlienVariant.NORMAL);
    }

    private static RenderType renderType(Queen queen) {
        return RESOURCE_CACHE.getOrCreateRenderTypeForVariant(queen.getVariant());
    }

    private static ResourceLocation textureLocation(Queen queen) {
        return RESOURCE_CACHE.getOrCreateTextureLocationForVariant(queen.getVariant());
    }
}
