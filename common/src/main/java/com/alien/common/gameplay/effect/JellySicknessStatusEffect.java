package com.alien.common.gameplay.effect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * The Growth Suppression potion's toll, in four tiers (amplifiers 0-3). Tiers I-III are poison-like magic damage that
 * cannot kill; tier IV is wither damage and can. Durations are short on purpose (see
 * {@code GrowthSuppressionStatusEffect}): the real threat is the host's hidden toxicity ratchet.
 */
public class JellySicknessStatusEffect extends MobEffect {

    private static final int SICKLY_JELLY_COLOR = 0x4E6B2A;

    /** Damage intervals per amplifier 0-3: I 25t, II 20t, III 15t (poison-like), IV 20t (wither-like, lethal). */
    private static final int[] DAMAGE_INTERVAL_TICKS = { 25, 20, 15, 20 };

    public JellySicknessStatusEffect() {
        super(MobEffectCategory.HARMFUL, SICKLY_JELLY_COLOR);
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int tickCount, int amplifier) {
        var interval = DAMAGE_INTERVAL_TICKS[Math.min(Math.max(amplifier, 0), DAMAGE_INTERVAL_TICKS.length - 1)];
        return tickCount % interval == 0;
    }

    @Override
    public boolean applyEffectTick(@NotNull LivingEntity livingEntity, int amplifier) {
        if (amplifier >= 3) {
            // Tier IV: wither damage, can kill.
            livingEntity.hurt(livingEntity.damageSources().wither(), 1.0F);
        } else if (livingEntity.getHealth() > 1.0F) {
            // Tiers I-III: poison-like, never takes the victim below half a heart.
            livingEntity.hurt(livingEntity.damageSources().magic(), 1.0F);
        }

        return true;
    }
}
