package com.alien.common.data.loot;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.model.alien.variant.AlienVariantType;
import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.world.item.Item;

/**
 * Which jelly a strain bleeds. An irradiated hive has no royal or scourge jelly, only the merged pool, so anything that
 * would drop either drops irradiated jelly instead (the harbinger included). Other strains drop what they always did. A
 * helper rather than an {@link AlienVariantType} field because it is one exception against three identical cases.
 */
public final class JellyLoot {

    private JellyLoot() {
        throw new UnsupportedOperationException();
    }

    public static Item royalJelly(AlienVariantType alienVariantType) {
        return alienVariantType.variant() == AlienVariant.IRRADIATED
            ? AlienItems.RAW_IRRADIATED_JELLY.get()
            : AlienItems.RAW_ROYAL_JELLY.get();
    }

    public static Item scourgeJelly(AlienVariantType alienVariantType) {
        return alienVariantType.variant() == AlienVariant.IRRADIATED
            ? AlienItems.RAW_IRRADIATED_JELLY.get()
            : AlienItems.RAW_SCOURGE_JELLY.get();
    }
}
