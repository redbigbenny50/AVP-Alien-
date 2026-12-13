package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

/**
 * The crusher's headbutt: medium damage and a throw back and up. Separate from {@link BackhandAttack}, which shoves
 * mostly horizontally; here the vertical lift is the attack, since ground friction eats horizontal knockback fast.
 */
public final class HeadbuttAttack {

    private HeadbuttAttack() {}

    /**
     * Creates the headbutt attack type.
     *
     * @param id                attack id, e.g. {@code crusher_headbutt}
     * @param damageFraction    multiplier on the caste's own {@code ATTACK_DAMAGE}
     * @param knockbackStrength horizontal impulse in blocks/tick
     * @param verticalBoost     upward impulse (the throw)
     * @param durationInTicks   swing length, matched to the authored clip
     */
    public static AttackType create(
        String id,
        float damageFraction,
        double knockbackStrength,
        double verticalBoost,
        int durationInTicks
    ) {
        return AttackType.builder(id)
            .requiresHead()
            .defaultDurationInTicks(durationInTicks)
            .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
            .damageApplicator(
                (xenomorph, target) -> apply(xenomorph, target, damageFraction, knockbackStrength, verticalBoost)
            )
            .build();
    }

    private static void apply(
        Xenomorph xenomorph,
        LivingEntity target,
        float damageFraction,
        double knockback,
        double verticalBoost
    ) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);

        if (!ScaledDamage.hurtScaled(xenomorph, target, damageFraction)) {
            return; // blocked, immune, or still in i-frames - no throw either
        }

        var dx = target.getX() - xenomorph.getX();
        var dz = target.getZ() - xenomorph.getZ();
        var length = Math.sqrt(dx * dx + dz * dz);

        if (length < 1.0E-4) {
            // Exactly overlapping - throw along the crusher's facing instead of dividing by zero.
            var yawRadians = xenomorph.getYRot() * Mth.DEG_TO_RAD;
            dx = -Mth.sin(yawRadians);
            dz = Mth.cos(yawRadians);
            length = 1.0;
        }

        // Negated: LivingEntity.knockback subtracts the direction it is given. Same as RazorClawSweepAttack.
        target.knockback(knockback, -(dx / length), -(dz / length));

        // Replace Y rather than add to it (dropping any downward motion), or a falling target barely leaves the ground.
        // The lift is scaled by knockback resistance like the shove; a fully resistant target is not lifted at all.
        var lift = verticalBoost * BackhandAttack.knockbackScale(target);
        if (lift > 0.0) {
            var motion = target.getDeltaMovement();
            target.setDeltaMovement(motion.x, Math.max(motion.y, 0.0) + lift, motion.z);
        }
        target.hurtMarked = true; // server-side shove; without this the client never sees the player move
    }
}
