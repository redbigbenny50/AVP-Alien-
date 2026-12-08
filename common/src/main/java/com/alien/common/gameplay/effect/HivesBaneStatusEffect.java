package com.alien.common.gameplay.effect;

import com.alien.AlienResources;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.jetbrains.annotations.NotNull;

/**
 * What poison jelly does to anything that was never going to become a xenomorph. One self-contained effect instead of
 * three vanilla ones: an opening Harming I burst (vanilla HARM, so it heals the undead), then Poison III that won't
 * land the killing blow and Slowness III (45%) applied as an attribute modifier for the duration.
 */
public class HivesBaneStatusEffect extends MobEffect {

    private static final int VENOM_GREEN_COLOR = 0x3F6B1E;

    /** Rank III for poison and slowness: vanilla amplifier 2. */
    public static final int RANK = 2;

    /**
     * The opening burst is rank I (6 damage, a vanilla Potion of Harming), not rank III: 24 damage would kill a full
     * health player outright.
     */
    private static final int OPENING_BURST_RANK = 0;

    /** Vanilla poison's cadence, {@code 25 >> amplifier}, evaluated at rank III. */
    private static final int POISON_INTERVAL_TICKS = 25 >> RANK;

    /** Vanilla slowness is {@code -0.15} per rank; rank III is a 45% cut. */
    private static final double SLOWNESS_III = -0.15 * (RANK + 1);

    public HivesBaneStatusEffect() {
        super(MobEffectCategory.HARMFUL, VENOM_GREEN_COLOR);
        addAttributeModifier(
            Attributes.MOVEMENT_SPEED,
            AlienResources.location("hives_bane_slowness"),
            SLOWNESS_III,
            AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
        );
    }

    @Override
    public void onEffectStarted(@NotNull LivingEntity livingEntity, int amplifier) {
        if (livingEntity.level().isClientSide) {
            return;
        }

        // Vanilla HARM, so it is a Potion of Harming in every respect, including healing the undead. Instant, so no HUD
        // icon.
        livingEntity.addEffect(new MobEffectInstance(MobEffects.HARM, 1, OPENING_BURST_RANK));
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int tickCount, int amplifier) {
        return tickCount % POISON_INTERVAL_TICKS == 0;
    }

    @Override
    public boolean applyEffectTick(@NotNull LivingEntity livingEntity, int amplifier) {
        // Poison's own rule: it brings you to the edge and leaves you there.
        if (livingEntity.getHealth() > 1.0F) {
            livingEntity.hurt(livingEntity.damageSources().magic(), 1.0F);
        }

        return true;
    }
}
