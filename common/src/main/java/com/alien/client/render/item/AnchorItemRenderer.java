package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;

import net.minecraft.resources.ResourceLocation;

/**
 * Item renderer for the Anchor. Uses {@link AzItemRenderer} rather than {@code BLibGeoBoneItemRenderer} so vanilla's
 * display transforms apply and the {@code display} block in {@code models/item/anchor.json} works as exported from
 * Blockbench. Animation still works through this renderer.
 */
public class AnchorItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/block/anchor.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/block/anchor.png");

    public AnchorItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
