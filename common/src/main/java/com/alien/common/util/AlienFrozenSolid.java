package com.alien.common.util;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Whether a creature is frozen solid by avp_human's Frozen Solid effect - read by registry id, so avp_alien needs no
 * dependency on avp_human. Without avp_human the effect simply does not exist and nothing is ever frozen.
 * <p>
 * [stated] Oct 19 - "frozen eggs cant open until thawed".
 * </p>
 */
public final class AlienFrozenSolid {

    private static final ResourceLocation FROZEN_SOLID = ResourceLocation.fromNamespaceAndPath("avp_human", "frozen_solid");

    /** Nov 8 - avp_predator's stand-in Frozen Solid, used when avp_human is not installed. */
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
