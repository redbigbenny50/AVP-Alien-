package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * The inventory/hand model for the resin container. Its item model is {@code builtin/entity}, so without this renderer
 * the item is invisible. Uses AzItemRenderer (like the anchor, inhibitor and tracker) so the Blockbench display
 * settings work as exported.
 */
public class ResinContainerItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/block/resin_container.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/block/resin_container.png");

    public ResinContainerItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
