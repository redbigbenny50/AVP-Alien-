package com.alien.client.render.item;

import com.alien.AlienResources;
import com.blib.api.client.render.v1.item.AzItemRenderer;
import com.blib.api.client.render.v1.item.AzItemRendererConfig;

/**
 * Item renderer for a xenomorph head shield that has its own Blockbench model (Nov 1).
 * <p>
 * The older head shields cut the {@code gHead} bone out of the live xenomorph model through BLib's geo-bone templates,
 * which do not apply Blockbench's {@code display} settings the way Blockbench previews them, so they could not be
 * positioned in Blockbench at all. A shield on this renderer has its own model ({@code geo/item/<caste>_head_shield})
 * and plain item models, and behaves exactly as previewed:
 * </p>
 * <ul>
 * <li>{@code models/item/<caste>_head_shield.json} - the HELD position, from {@code <caste>_head_shield.bbmodel}.</li>
 * <li>{@code models/item/<caste>_head_shield_blocking.json} - the BLOCKING position, from
 * {@code <caste>_head_shield_blocking.bbmodel}. The game switches to it while the shield is raised, like vanilla's
 * shield and shield_blocking models; the switch is the {@code blocking} item property registered in
 * {@link com.alien.client.AlienClient}.</li>
 * </ul>
 * <p>
 * One model per caste; each strain (normal, aberrant, irradiated, nether) is the same model with its own texture.
 * {@code useNewOffset(true)}: the Blockbench display values are used as authored, with no half-block lift.
 * </p>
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
