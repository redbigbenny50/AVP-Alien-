package com.alien.client.render.entity;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.ovipositor.EmpressOvipositor;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;

import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * The empress's eggsack: bigger geo and a texture per strain, with no chained form (the empress can't be chained).
 * Irradiated has no sheet since that strain can't reproduce; it falls back to the base texture.
 */
public class EmpressOvipositorRenderer extends AzEntityRenderer<EmpressOvipositor> {

    private static final String NAME = "empress_ovipositor";

    private static final ResourceLocation MODEL = AlienResources.entityGeoModelLocation(NAME);

    private static final ResourceLocation TEXTURE = AlienResources.entityTextureLocation(NAME);

    private static final ResourceLocation NETHER_TEXTURE = AlienResources.entityTextureLocation("nether_" + NAME);

    private static final ResourceLocation ABERRANT_TEXTURE = AlienResources.entityTextureLocation("aberrant_" + NAME);

    public EmpressOvipositorRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.<EmpressOvipositor>builder(
                ovipositor -> MODEL,
                EmpressOvipositorRenderer::textureFor
            ).build(),
            context
        );
        this.shadowRadius = 0.5F;
    }

    /** The strain of the empress underneath. Falls back to the remembered strain, inherited from {@code Ovipositor}. */
    private static ResourceLocation textureFor(EmpressOvipositor ovipositor) {
        var variant = ovipositor.getVehicle() instanceof Empress empress
            ? empress.getVariant()
            : ovipositor.getRoyalVariant();

        return switch (variant) {
            case NETHER -> NETHER_TEXTURE;
            case ABERRANT -> ABERRANT_TEXTURE;
            default -> TEXTURE;
        };
    }
}
