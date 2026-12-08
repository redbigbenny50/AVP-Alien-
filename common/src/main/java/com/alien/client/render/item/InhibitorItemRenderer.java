package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;

import net.minecraft.resources.ResourceLocation;

/**
 * Item renderer for the Inhibitor. Uses {@link AzItemRenderer} rather than {@code BLibGeoBoneItemRenderer} so vanilla's
 * display transforms apply and the {@code display} block in {@code models/item/inhibitor.json} behaves exactly as
 * previewed in Blockbench.
 */
public class InhibitorItemRenderer extends AzItemRenderer {

    private static final ResourceLocation MODEL = AlienResources.location("geo/item/inhibitor.geo.json");

    private static final ResourceLocation TEXTURE = AlienResources.location("textures/item/inhibitor.png");

    public InhibitorItemRenderer() {
        super(
            AzItemRendererConfig.builder(MODEL, TEXTURE)
                .setScale(1.0F)
                .build()
        );
    }
}
