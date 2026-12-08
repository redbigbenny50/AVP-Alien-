package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;
import net.minecraft.resources.ResourceLocation;

/**
 * Inventory/hand renderer for the nether_resin_container. Its model is {@code builtin/entity}, so without this
 * registered the item is invisible in the GUI. Uses AzItemRenderer rather than the geo-bone template path so the
 * vanilla display transforms from Blockbench still apply (same as the anchor, inhibitor and tracker).
 */
public class NetherResinContainerItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/block/resin_container.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/block/nether_resin_container.png");

    public NetherResinContainerItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
