package com.alien.common.gameplay.effect;

import com.alien.AlienResources;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Negates all knockback (melee, explosions, crusher charges, spit) by adding 1.0 to
 * {@link Attributes#KNOCKBACK_RESISTANCE}; the attribute system removes it when the effect ends. Untiered, since
 * knockback immunity is all or nothing.
 */
public class ImmovableStatusEffect extends MobEffect {

    private static final int ANCHOR_GREY_COLOR = 0x6E7B8B;

    public ImmovableStatusEffect() {
        super(MobEffectCategory.BENEFICIAL, ANCHOR_GREY_COLOR);
        addAttributeModifier(
            Attributes.KNOCKBACK_RESISTANCE,
            AlienResources.location("immovable_knockback_resistance"),
            1.0,
            AttributeModifier.Operation.ADD_VALUE
        );
    }
}
