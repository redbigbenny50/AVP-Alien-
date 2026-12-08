package com.alien.common.gameplay.effect;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.registry.init.AlienMobEffects;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * Turns an alien toward the scourge tier. A second dose during the molt-enter phase steers the molt to the caste's
 * alternate scourge form (drone: carrier by default, razor claw on a redose); after that phase it does nothing (see
 * {@code CocoonManager.canRedirectTarget}). On anything that is not a xenomorph it grants a
 * {@link ChitinousAuraStatusEffect} for one minute instead.
 */
public class ScourgeStatusEffect extends MobEffect {

    private static final int RED_PARTICLE_COLOR = 0xB53536;

    /** One minute, matching the potion that granted it. */
    private static final int CHITINOUS_AURA_DURATION_TICKS = 20 * 60;

    public ScourgeStatusEffect() {
        super(MobEffectCategory.NEUTRAL, RED_PARTICLE_COLOR);
    }

    @Override
    public void onEffectStarted(@NotNull LivingEntity livingEntity, int amplifier) {
        if (livingEntity.level().isClientSide) {
            return;
        }

        if (livingEntity instanceof Xenomorph xenomorph) {
            xenomorph.getCocoonManager().redirectTarget();
            return;
        }

        livingEntity.addEffect(
            new MobEffectInstance(AlienMobEffects.getChitinousAuraHolder(), CHITINOUS_AURA_DURATION_TICKS, 0)
        );
    }
}
