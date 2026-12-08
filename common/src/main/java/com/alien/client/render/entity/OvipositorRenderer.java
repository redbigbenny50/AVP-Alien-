package com.alien.client.render.entity;

import com.alien.AlienResources;
import com.alien.client.render.layer.EggsackRestraintsLayer;
import com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;

/**
 * The queen's eggsack: a loose and a chained model, textured by the strain of the queen it rides. The chained form is a
 * model swap only; the restraints are drawn by {@link EggsackRestraintsLayer}. Irradiated has no sheet and falls
 * through to the base one, since that strain cannot reproduce.
 */
public class OvipositorRenderer extends AzEntityRenderer<Ovipositor> {

    private static final String NAME = "ovipositor";

    /** Chained-eggsack presentation, shown when this ovipositor rides a contained, inhibited (captive) queen. */
    private static final String CHAINED_NAME = "chained_eggsack";

    private static final ResourceLocation MODEL = AlienResources.entityGeoModelLocation(NAME);

    private static final ResourceLocation CHAINED_MODEL = AlienResources.entityGeoModelLocation(CHAINED_NAME);

    private static final ResourceLocation TEXTURE = AlienResources.entityTextureLocation(NAME);

    private static final ResourceLocation NETHER_TEXTURE = AlienResources.entityTextureLocation("nether_" + NAME);

    private static final ResourceLocation ABERRANT_TEXTURE = AlienResources.entityTextureLocation("aberrant_" + NAME);

    public OvipositorRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.<Ovipositor>builder(OvipositorRenderer::modelFor, OvipositorRenderer::textureFor)
                .addRenderLayer(new EggsackRestraintsLayer())
                .build(),
            context
        );
        this.shadowRadius = 0.4F;
    }

    /** The captive chained-eggsack geo when she is a contained, inhibited queen; the normal ovipositor otherwise. */
    private static ResourceLocation modelFor(Ovipositor ovipositor) {
        return isChained(ovipositor) ? CHAINED_MODEL : MODEL;
    }

    /**
     * The strain of the queen underneath. Falls back to the strain the ovipositor last recorded, not the plain sheet,
     * because an abandoned sack lingers for 45 seconds with no vehicle.
     */
    private static ResourceLocation textureFor(Ovipositor ovipositor) {
        var variant = ovipositor.getVehicle() instanceof Queen queen
            ? queen.getVariant()
            : ovipositor.getRoyalVariant();

        return switch (variant) {
            case NETHER -> NETHER_TEXTURE;
            case ABERRANT -> ABERRANT_TEXTURE;
            default -> TEXTURE;
        };
    }

    private static boolean isChained(Ovipositor ovipositor) {
        return ovipositor.getVehicle() instanceof Queen queen && queen.isInhibited() && queen.isContained();
    }
}
