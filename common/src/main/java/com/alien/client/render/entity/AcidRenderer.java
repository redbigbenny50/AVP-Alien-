package com.alien.client.render.entity;

import com.alien.common.gameplay.entity.acid.Acid;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class AcidRenderer extends EntityRenderer<Acid> {

    public AcidRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public void render(
        Acid entity,
        float entityYaw,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        int packedLight
    ) {
        // Nov 26 - advanced blood: with the server's advancedBlood rule on, the acid lies in a spreading puddle of its
        // strain's colour (avp_alien's blood types in data/avp_alien/blib_blood). The puddle is only drawn here; the
        // acid's own block damage and fizzing particles carry on exactly as before. Once per acid, faded when it goes.
        if (com.blib.api.client.blood.v1.BLibBloodClient.isEnabled()) {
            com.blib.api.client.blood.v1.BLibBloodClient.poolUnder(entity, bloodType(entity), entity.getBbWidth() * 0.6F + 0.2F);
        }
    }

    private static ResourceLocation bloodType(Acid acid) {
        if (acid.isIrradiated()) {
            return ResourceLocation.fromNamespaceAndPath("avp_alien", "irradiated_acid");
        }

        if (acid.isNetherAfflicted()) {
            return ResourceLocation.fromNamespaceAndPath("avp_alien", "nether_acid");
        }

        return ResourceLocation.fromNamespaceAndPath("avp_alien", "xeno_acid");
    }

    @Override
    public @NotNull ResourceLocation getTextureLocation(@NotNull Acid acid) {
        return null;
    }
}
