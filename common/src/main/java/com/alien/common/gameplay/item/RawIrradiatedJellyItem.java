package com.alien.common.gameplay.item;

import com.alien.common.data.AlienAdvancements;
import com.alien.common.gameplay.effect.RadiationSicknessStatusEffect;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.RadiationCompat;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * The third jelly: Strength IV and Speed IV, night vision and regeneration, at the price of radiation sickness on top
 * of the usual jelly sickness. With avp_human the dose goes on its exposure counter (via {@link RadiationCompat});
 * without it, this mod's own Radiation Sickness is applied instead, so the backlash lands either way.
 */
public class RawIrradiatedJellyItem extends Item {

    public static final FoodProperties FOOD = new FoodProperties.Builder()
        .nutrition(0)
        .saturationModifier(0.0F)
        .alwaysEdible()
        .build();

    /** Strength and Speed IV (amplifier 3). */
    private static final int BUFF_AMPLIFIER = 3;

    /** Night vision has no tiers. */
    private static final int NIGHT_VISION_AMPLIFIER = 0;

    /**
     * Regeneration I (not royal jelly's II): roughly offsets the sickness while the buffs last, then stops just as the
     * radiation peaks.
     */
    private static final int REGENERATION_AMPLIFIER = 0;

    /** Rank I, and it doesn't climb with repeat doses: a second jelly restarts the sickness instead. */
    private static final int RADIATION_SICKNESS_RANK = 0;

    public RawIrradiatedJellyItem() {
        super(new Properties().food(FOOD));
    }

    @Override
    public @NotNull ItemStack finishUsingItem(@NotNull ItemStack stack, @NotNull Level level, @NotNull LivingEntity eater) {
        var result = super.finishUsingItem(stack, level, eater);

        if (level.isClientSide) {
            return result;
        }

        eater.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, JellyConsumption.BUFF_DURATION_TICKS, BUFF_AMPLIFIER));
        eater.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, JellyConsumption.BUFF_DURATION_TICKS, BUFF_AMPLIFIER));
        eater.addEffect(
            new MobEffectInstance(MobEffects.NIGHT_VISION, JellyConsumption.BUFF_DURATION_TICKS, NIGHT_VISION_AMPLIFIER)
        );
        eater.addEffect(
            new MobEffectInstance(MobEffects.REGENERATION, JellyConsumption.BUFF_DURATION_TICKS, REGENERATION_AMPLIFIER)
        );

        // avp_human's exposure counter when present, our own copy of it otherwise (see RadiationSicknessStatusEffect).
        if (AVPHuman.MOD.isLoaded()) {
            RadiationCompat.addExposure(eater, RadiationCompat.EXPOSURE_PER_SICKNESS_LEVEL);
        } else {
            eater.addEffect(
                new MobEffectInstance(
                    AlienMobEffects.getRadiationSicknessHolder(),
                    RadiationSicknessStatusEffect.JELLY_DOSE_DURATION_TICKS,
                    RADIATION_SICKNESS_RANK
                )
            );
        }

        JellyConsumption.consume(eater);

        var serverPlayer = JellyConsumption.serverPlayerOrNull(eater);
        if (serverPlayer != null) {
            JellyConsumption.grantJellyAdvancement(serverPlayer, AlienAdvancements.EAT_RAW_IRRADIATED_JELLY);
        }

        return result;
    }
}
