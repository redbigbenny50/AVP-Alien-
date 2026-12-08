package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * Inventory/hand model for the aberrant_resin_container. Its model is {@code builtin/entity}, so without this renderer
 * the item is invisible in the GUI.
 * <p>
 * Uses AzItemRenderer rather than the geo-bone template path so vanilla display transforms from Blockbench still apply.
 * Same choice as the anchor, inhibitor and tracker.
 */
public class AberrantResinContainerItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/block/resin_container.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/block/aberrant_resin_container.png");

    public AberrantResinContainerItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
