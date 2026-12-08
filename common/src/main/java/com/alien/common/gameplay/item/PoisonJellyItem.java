package com.alien.common.gameplay.item;

import com.alien.common.data.AlienAdvancements;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/**
 * Poison jelly: brewed (Awkward + Poison Jelly) into the Growth Suppression potion, which is now the only way to
 * suppress a xenomorph. Edible, but purely a mistake: Harming I (6 damage) on the way down, then Slowness II and Nausea
 * for the same 30 s the other jellies buff for, and it still costs hunger and feeds the shared jelly-sickness window.
 */
public class PoisonJellyItem extends Item {

    public static final FoodProperties FOOD = new FoodProperties.Builder()
        .nutrition(0)
        .saturationModifier(0.0F)
        .alwaysEdible()
        .build();

    /** Rank I; instantaneous, so it lands once as the bite goes down. */
    private static final int HARMING_RANK = 0;

    /** Slowness II, matching the tier the other jellies buff at. */
    private static final int SLOWNESS_RANK = 1;

    /** Nausea I. */
    private static final int NAUSEA_RANK = 0;

    public PoisonJellyItem() {
        super(new Properties().food(FOOD));
    }

    @Override
    public @NotNull ItemStack finishUsingItem(@NotNull ItemStack stack, @NotNull Level level, @NotNull LivingEntity eater) {
        var result = super.finishUsingItem(stack, level, eater);

        if (level.isClientSide) {
            return result;
        }

        eater.addEffect(new MobEffectInstance(MobEffects.HARM, 1, HARMING_RANK));
        eater.addEffect(
            new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, JellyConsumption.BUFF_DURATION_TICKS, SLOWNESS_RANK)
        );
        eater.addEffect(
            new MobEffectInstance(MobEffects.CONFUSION, JellyConsumption.BUFF_DURATION_TICKS, NAUSEA_RANK)
        );

        JellyConsumption.consume(eater);

        var serverPlayer = JellyConsumption.serverPlayerOrNull(eater);
        if (serverPlayer != null) {
            JellyConsumption.grantJellyAdvancement(serverPlayer, AlienAdvancements.EAT_POISON_JELLY);
        }

        return result;
    }
}
