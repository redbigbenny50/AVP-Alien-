package com.alien.common.gameplay.effect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * Every hit doses the target with radiation, as an irradiated xenomorph's hits do ({@code Alien.doHurtTarget}). Marker
 * only: the work is in {@code MixinLivingEntity_GlowingTalons}, since a {@link MobEffect} has no on-hit hook. Doses
 * AVP: Human's exposure when present, else {@link RadiationSicknessStatusEffect}. Aliens other than aberrants are
 * immune.
 */
public class GlowingTalonsStatusEffect extends MobEffect {

    /**
     * The irradiated jelly's ice blue (from raw_irradiated_jelly.png), shared by both irradiation potion effects so the
     * bottle matches the jelly. Radiation sickness stays green on purpose.
     */
    private static final int JELLY_ICE_BLUE = 0x2ADBFE;

    public GlowingTalonsStatusEffect() {
        super(MobEffectCategory.BENEFICIAL, JELLY_ICE_BLUE);
    }
}
