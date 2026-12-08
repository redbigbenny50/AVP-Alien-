package com.alien.common.util;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Whether a creature is frozen solid (e.g. frozen eggs can't open until thawed). Looks up avp_human's Frozen Solid, or
 * avp_predator's stand-in, by registry id, so there is no compile dependency; with neither installed nothing freezes.
 */
public final class AlienFrozenSolid {

    private static final ResourceLocation FROZEN_SOLID = ResourceLocation.fromNamespaceAndPath("avp_human", "frozen_solid");

    /** avp_predator's stand-in Frozen Solid, used when avp_human isn't installed. */
    private static final ResourceLocation STAND_IN_FROZEN_SOLID = ResourceLocation.fromNamespaceAndPath("avp_predator", "frozen_solid");

    private static @Nullable Holder<MobEffect> cached;

    private static @Nullable Holder<MobEffect> standIn;

    private static boolean looked;

    private AlienFrozenSolid() {}

    public static boolean isFrozen(LivingEntity entity) {
        var holder = holder();
        return holder != null && entity.hasEffect(holder) || standIn != null && entity.hasEffect(standIn);
    }

    private static @Nullable Holder<MobEffect> holder() {
        if (!looked) {
            looked = true;
            cached = BuiltInRegistries.MOB_EFFECT.getHolder(FROZEN_SOLID).<Holder<MobEffect>>map(reference -> reference).orElse(null);
            standIn = BuiltInRegistries.MOB_EFFECT.getHolder(STAND_IN_FROZEN_SOLID)
                .<Holder<MobEffect>>map(reference -> reference)
                .orElse(null);
        }

        return cached;
    }
}
