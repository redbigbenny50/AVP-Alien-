package com.alien.common.gameplay.effect;

import com.alien.AlienResources;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

public class BloodLossStatusEffect extends MobEffect {

    private static final int RED_PARTICLE_COLOR = 0x660000;

    private static final ResourceLocation MODIFIER_ID = AlienResources.location("blood_loss_max_health_reduction");

    public BloodLossStatusEffect() {
        super(MobEffectCategory.HARMFUL, RED_PARTICLE_COLOR);
    }

    public static void applyMaxHealthReduction(LivingEntity entity, float damageAmount) {
        var attributeInstance = entity.getAttribute(Attributes.MAX_HEALTH);

        if (attributeInstance == null) {
            return;
        }

        setMaxHealthReduction(entity, getCurrentReduction(attributeInstance) + damageAmount);
    }

    /**
     * Sets the reduction outright. The modifier is transient (not saved with the attribute), so removing the mod never
     * leaves a stray max-health penalty behind; the amount is saved and restored by MixinLivingEntity_BloodLoss.
     */
    public static void setMaxHealthReduction(LivingEntity entity, float reduction) {
        var attributeInstance = entity.getAttribute(Attributes.MAX_HEALTH);

        if (attributeInstance == null || reduction <= 0) {
            return;
        }

        attributeInstance.removeModifier(MODIFIER_ID);
        attributeInstance.addTransientModifier(
            new AttributeModifier(MODIFIER_ID, -reduction, AttributeModifier.Operation.ADD_VALUE)
        );

        if (entity.getHealth() > entity.getMaxHealth()) {
            entity.setHealth(entity.getMaxHealth());
        }
    }

    /** The current max-health reduction, or 0 when none is applied. */
    public static float getMaxHealthReduction(LivingEntity entity) {
        var attributeInstance = entity.getAttribute(Attributes.MAX_HEALTH);
        return attributeInstance == null ? 0 : getCurrentReduction(attributeInstance);
    }

    public static void removeMaxHealthReduction(LivingEntity entity) {
        var attributeInstance = entity.getAttribute(Attributes.MAX_HEALTH);

        if (attributeInstance == null) {
            return;
        }

        attributeInstance.removeModifier(MODIFIER_ID);
    }

    private static float getCurrentReduction(AttributeInstance attributeInstance) {
        var modifier = attributeInstance.getModifier(MODIFIER_ID);

        if (modifier == null) {
            return 0;
        }

        return (float) -modifier.amount();
    }
}
