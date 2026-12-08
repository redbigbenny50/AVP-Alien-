package com.alien.common.gameplay.hive.faction;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Variant lookup and variant-match policy for hive faction joins. Every hive faction tier (variant, lineage, location)
 * is bound to one {@link AlienVariant}, so cross-variant joins are rejected.
 */
public final class FactionVariantPolicy {

    private FactionVariantPolicy() {}

    /** Returns the variant of an entity, or null if the entity type isn't a known alien variant type. */
    public static @Nullable AlienVariant variantOf(Entity entity) {
        return variantOf(entity.getType());
    }

    /** Returns the variant of an entity type, or null if the type isn't a known alien variant type. */
    public static @Nullable AlienVariant variantOf(EntityType<?> type) {
        var opt = AlienVariantTypes.getFor(type);
        return opt.isSome() ? opt.unwrap().variant() : null;
    }

    /** True if the entity is an alien of the required variant. */
    public static boolean variantMatches(Entity entity, AlienVariant required) {
        return variantMatches(entity.getType(), required);
    }

    public static boolean variantMatches(EntityType<?> type, AlienVariant required) {
        var v = variantOf(type);
        return v != null && v == required;
    }
}
