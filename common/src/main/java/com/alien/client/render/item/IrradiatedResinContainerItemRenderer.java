package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * Item renderer for irradiated_resin_container. Its model is {@code builtin/entity}, so without this the item is
 * invisible in the GUI. Uses AzItemRenderer rather than the template renderer so the Blockbench display transforms
 * still apply.
 */
public class IrradiatedResinContainerItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/block/resin_container.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/block/irradiated_resin_container.png");

    public IrradiatedResinContainerItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
