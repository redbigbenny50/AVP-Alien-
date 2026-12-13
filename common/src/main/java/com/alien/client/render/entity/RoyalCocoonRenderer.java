package com.alien.client.render.entity;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon;
import com.alien.common.registry.init.AlienEntityTypes;
import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * Renders the royal cocoon: one geo with four strain textures (regular, aberrant, nether, irradiated) picked by entity
 * type.
 */
public class RoyalCocoonRenderer extends AzEntityRenderer<RoyalCocoon> {

    private static final ResourceLocation MODEL = AlienResources.entityGeoModelLocation("royal_cocoon");

    /**
     * How far {@code royal_cocoon.geo.json} hangs below the entity origin, in blocks. Measured from the model (lowest
     * cube at Y -13.83 model units); update it if the geo is re-exported with a different anchor.
     */
    private static final float MODEL_UNDERHANG_BLOCKS = 13.83409F / 16.0F;

    private static final ResourceLocation REGULAR_TEXTURE = AlienResources.entityTextureLocation("royal_cocoon");

    private static final ResourceLocation ABERRANT_TEXTURE =
        AlienResources.entityTextureLocation("aberrant_royal_cocoon");

    private static final ResourceLocation NETHER_TEXTURE = AlienResources.entityTextureLocation("nether_royal_cocoon");

    private static final ResourceLocation IRRADIATED_TEXTURE =
        AlienResources.entityTextureLocation("irradiated_royal_cocoon");

    public RoyalCocoonRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.<RoyalCocoon>builder(RoyalCocoonRenderer::modelLocation, RoyalCocoonRenderer::textureLocation)
                // BLib reads the shadow from the config, never the vanilla shadowRadius field.
                .setShadowRadius(cocoon -> cocoon.isAdolescentSized() ? 0.6F * RoyalCocoon.ADOLESCENT_SCALE : 0.6F)
                .build(),
            context
        );
    }

    /**
     * Draws an adolescent's cocoon (pred or royal adolescent turning royal) at {@link RoyalCocoon#ADOLESCENT_SCALE},
     * (the config scales its shadow to match). Adults turning into queens stay full size.
     */
    @Override
    public void render(
        RoyalCocoon entity,
        float entityYaw,
        float partialTick,
        com.mojang.blaze3d.vertex.PoseStack poseStack,
        net.minecraft.client.renderer.MultiBufferSource bufferSource,
        int packedLight
    ) {
        if (!entity.isAdolescentSized()) {
            super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
            return;
        }

        poseStack.pushPose();

        // The model hangs below the entity origin, so scaling about the origin lifts the base by
        // (1 - scale) x underhang. Translate down by that amount, before scaling, so it stays on the ground.
        poseStack.translate(0.0F, -MODEL_UNDERHANG_BLOCKS * (1.0F - RoyalCocoon.ADOLESCENT_SCALE), 0.0F);
        poseStack.scale(
            RoyalCocoon.ADOLESCENT_SCALE,
            RoyalCocoon.ADOLESCENT_SCALE,
            RoyalCocoon.ADOLESCENT_SCALE
        );
        super.render(entity, entityYaw, partialTick, poseStack, bufferSource, packedLight);
        poseStack.popPose();
    }

    private static ResourceLocation modelLocation(RoyalCocoon cocoon) {
        return MODEL;
    }

    private static ResourceLocation textureLocation(RoyalCocoon cocoon) {
        var type = cocoon.getType();
        if (type == AlienEntityTypes.ABERRANT_ROYAL_COCOON.get()) {
            return ABERRANT_TEXTURE;
        }
        if (type == AlienEntityTypes.NETHER_ROYAL_COCOON.get()) {
            return NETHER_TEXTURE;
        }
        if (type == AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()) {
            return IRRADIATED_TEXTURE;
        }
        return REGULAR_TEXTURE;
    }
}
