package com.alien.common.gameplay.hive.economy;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Maps a caste tag and variant to a concrete {@link EntityType}: the caste tag entry that is also in the variant's
 * all-aliens tag (e.g. normal drones are in both {@link AlienEntityTypeTags#DRONES} and
 * {@link AlienEntityTypeTags#NORMAL_ALIENS}).
 */
public final class CasteResolver {

    private CasteResolver() {}

    /**
     * Returns the concrete entity type for {@code casteTag} matching {@code variant}, or null if none exists. The
     * QUEENS tag also holds the empresses (listed first), so empresses are skipped unless EMPRESSES is asked for.
     */
    public static @Nullable EntityType<?> entityTypeForCaste(AlienVariant variant, TagKey<EntityType<?>> casteTag) {
        var variantTag = variantTag(variant);
        var skipEmpresses = casteTag != AlienEntityTypeTags.EMPRESSES;
        for (var holder : BuiltInRegistries.ENTITY_TYPE.getTagOrEmpty(casteTag)) {
            var type = holder.value();
            if (skipEmpresses && holder.is(AlienEntityTypeTags.EMPRESSES)) {
                continue;
            }
            if (type.builtInRegistryHolder().is(variantTag)) {
                return type;
            }
        }
        return null;
    }

    public static TagKey<EntityType<?>> variantTag(AlienVariant variant) {
        return switch (variant) {
            case NORMAL -> AlienEntityTypeTags.NORMAL_ALIENS;
            case ABERRANT -> AlienEntityTypeTags.ABERRANT_ALIENS;
            case IRRADIATED -> AlienEntityTypeTags.IRRADIATED_ALIENS;
            case NETHER -> AlienEntityTypeTags.NETHER_ALIENS;
        };
    }
}
