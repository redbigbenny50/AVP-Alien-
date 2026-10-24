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

    private static @Nullable Holder<MobEffect> cached;

    private static boolean looked;

    private AlienFrozenSolid() {}

    public static boolean isFrozen(LivingEntity entity) {
        var holder = holder();
        return holder != null && entity.hasEffect(holder);
    }

    private static @Nullable Holder<MobEffect> holder() {
        if (!looked) {
            looked = true;
            cached = BuiltInRegistries.MOB_EFFECT.getHolder(FROZEN_SOLID).<Holder<MobEffect>>map(reference -> reference).orElse(null);
        }

        return cached;
    }
}
