package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

/**
 * The backhand: a shove that trades damage for distance. The praetorian's is light-medium damage with a 4-5 block
 * knockback, the predalien's medium damage with 6-7 blocks; both castes share this and pass their own two numbers.
 */
public final class BackhandAttack {

    /**
     * Vertical lift added to the horizontal shove. Ground friction kills horizontal knockback within about a block; the
     * lift buys the airtime the 4-7 block figures assume.
     */
    private static final double KNOCKBACK_VERTICAL_BOOST = 0.32;

    private BackhandAttack() {}

    /**
     * Builds a caste's backhand.
     *
     * @param id                attack id, e.g. {@code praetorian_backhand}
     * @param damageFraction    multiplier on the caste's own {@code ATTACK_DAMAGE} (praetorian 0.6, predalien 0.8)
     * @param knockbackStrength horizontal impulse in blocks/tick; roughly {@code strength x 11} blocks of travel with
     *                          the lift above
     * @param durationInTicks   swing length, matched to the authored clip
     */
    public static AttackType create(String id, float damageFraction, double knockbackStrength, int durationInTicks) {
        return AttackType.builder(id)
            .requiresAnyArm()
            .defaultDurationInTicks(durationInTicks)
            .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
            .damageApplicator((xenomorph, target) -> apply(xenomorph, target, damageFraction, knockbackStrength))
            .build();
    }

    private static void apply(Xenomorph xenomorph, LivingEntity target, float damageFraction, double knockback) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);

        if (!ScaledDamage.hurtScaled(xenomorph, target, damageFraction)) {
            return; // blocked, immune, or still in i-frames - no shove either
        }

        applyKnockback(xenomorph, target, knockback);
    }

    /**
     * What is left of a shove after knockback resistance: 1 with none, 0 when fully resistant. Extra lift added after
     * vanilla's knockback() must be scaled by this, or Immovable and resistant targets still get thrown up.
     */
    public static double knockbackScale(LivingEntity target) {
        return Math.max(0.0, 1.0 - target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE));
    }

    /**
     * Shoves the target directly away from the attacker. The vector is negated on purpose: {@code
     * LivingEntity.knockback} subtracts the direction it is given (same as {@code
     * RazorClawSweepAttack.applyRadialKnockback}).
     */
    private static void applyKnockback(Xenomorph xenomorph, LivingEntity target, double knockbackStrength) {
        var dx = target.getX() - xenomorph.getX();
        var dz = target.getZ() - xenomorph.getZ();
        var length = Math.sqrt(dx * dx + dz * dz);

        if (length < 1.0E-4) {
            // Exactly overlapping - shove along the attacker's facing instead of dividing by zero.
            var yawRadians = xenomorph.getYRot() * Mth.DEG_TO_RAD;
            dx = -Mth.sin(yawRadians);
            dz = Mth.cos(yawRadians);
            length = 1.0;
        }

        target.knockback(knockbackStrength, -(dx / length), -(dz / length));
        // Scale the lift by knockback resistance as vanilla scales the shove: Immovable or a resistance-1 queen stays
        // put.
        var lift = KNOCKBACK_VERTICAL_BOOST * knockbackScale(target);
        if (lift > 0.0) {
            target.setDeltaMovement(target.getDeltaMovement().add(0.0, lift, 0.0));
        }
        target.hurtMarked = true; // the shove is server-side; without this the client never sees the player move
    }
}
