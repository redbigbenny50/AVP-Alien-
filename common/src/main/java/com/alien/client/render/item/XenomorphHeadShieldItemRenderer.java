package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;

/**
 * Item renderer for a xenomorph head shield with its own Blockbench model ({@code geo/item/<caste>_head_shield}), so
 * its display settings behave as previewed. {@code <caste>_head_shield.json} is the held position and
 * {@code <caste>_head_shield_blocking.json} the raised one, switched by the {@code blocking} item property registered
 * in {@link com.alien.client.AlienClient}. One model per caste; strains differ only by texture.
 * {@code useNewOffset(true)} uses the display values as authored, with no half-block lift.
 */
public class XenomorphHeadShieldItemRenderer extends AzItemRenderer {

    /**
     * @param modelName   the caste's shield model, e.g. {@code drone} for {@code geo/item/drone_head_shield.geo.json}
     * @param textureName the strain's entity texture, e.g. {@code aberrant_drone}
     */
    public XenomorphHeadShieldItemRenderer(String modelName, String textureName) {
        super(
            AzItemRendererConfig.builder(
                AlienResources.location("geo/item/" + modelName + "_head_shield.geo.json"),
                AlienResources.location("textures/entity/" + textureName + ".png")
            )
                .setScale(1.0F)
                .useNewOffset(true)
                .build()
        );
    }
}
