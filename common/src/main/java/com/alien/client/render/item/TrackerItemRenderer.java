package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;

import net.minecraft.resources.ResourceLocation;

/**
 * Item renderer for the Tracker. Uses {@link AzItemRenderer} rather than {@code BLibGeoBoneItemRenderer} so vanilla's
 * display transforms apply and the {@code display} block in {@code models/item/tracker.json} behaves exactly as the
 * Blockbench preview. Animation still works through this renderer.
 */
public class TrackerItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/item/tracker.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/item/tracker.png");

    public TrackerItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
