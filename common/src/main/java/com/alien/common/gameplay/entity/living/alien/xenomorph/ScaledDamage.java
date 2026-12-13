package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.AlienResources;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Lands a hit at a fraction of the attacker's normal damage. Scales the attribute with a transient modifier around the
 * ordinary {@code doHurtTarget} call rather than calling {@code hurt()}, so acid blood, the limb damage bridge and
 * aggro hooks still run. The modifier is removed in a {@code finally}; a leaked one would weaken every later attack.
 */
public final class ScaledDamage {

    private static final ResourceLocation SCALE_ID = AlienResources.location("scaled_attack_damage");

    private ScaledDamage() {}

    /**
     * Runs {@code doHurtTarget} with attack damage multiplied by {@code fraction}.
     *
     * @return whether the hit actually landed - false for blocked, immune, or still in i-frames
     */
    public static boolean hurtScaled(Xenomorph xenomorph, LivingEntity target, float fraction) {
        var attribute = xenomorph.getAttribute(Attributes.ATTACK_DAMAGE);

        if (attribute == null) {
            return xenomorph.doHurtTarget(target);
        }

        // ADD_MULTIPLIED_TOTAL with (fraction - 1) scales the finished value, every other bonus included: 0.8 -> -0.2
        // ->
        // 80% of normal. A base multiplier would instead add to any other base multiplier and miss the total ones.
        var modifier = new AttributeModifier(SCALE_ID, fraction - 1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        attribute.addTransientModifier(modifier);

        try {
            return xenomorph.doHurtTarget(target);
        } finally {
            attribute.removeModifier(SCALE_ID);
        }
    }

    /** The ordinary reach + line-of-sight check every melee applicator shares. */
    public static boolean canReach(Xenomorph xenomorph, LivingEntity target) {
        // The shared reach rule, which also covers striking down from a ceiling.
        return xenomorph.canMeleeReach(target);
    }
}
