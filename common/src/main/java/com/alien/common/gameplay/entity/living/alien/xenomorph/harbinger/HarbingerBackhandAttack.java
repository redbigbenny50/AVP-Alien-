package com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger;

import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.key.AlienDamageTypeKeys;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * The backhand: a regular swing in the weighted rotation that throws whatever it hits (about 7 blocks, weaker than the
 * slam). Only offered when the target is within arm's reach; "occasionally" comes from its cooldown, not a low weight.
 * Contact is the sweep at 0.5 s of the 1 s {@code attack.backhand} clip, so damage lands at tick 10.
 */
public final class HarbingerBackhandAttack {

    /** How close counts as "up in its face"; roughly her own reach. Further out gets a normal swing. */
    private static final double IN_YOUR_FACE_RANGE_IN_BLOCKS = 4.0;

    /** At most one backhand every 6 seconds. */
    private static final int COOLDOWN_IN_TICKS = 6 * 20;

    /** Weaker than the slam: a shove rather than a crushing blow. */
    private static final float DAMAGE_MULTIPLIER = 0.75F;

    public static final AttackType ATTACK = AttackType.builder("harbinger_backhand")
        .requiresAnyArm()
        .defaultDurationInTicks(HarbingerAnimationRefs.BACKHAND_DURATION_TICKS)
        .damageThresholdPercent(0.5F)
        .cooldownInTicks(COOLDOWN_IN_TICKS)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .activationCondition(HarbingerBackhandAttack::isTargetInItsFace)
        .damageApplicator(HarbingerBackhandAttack::swat)
        .build();

    private HarbingerBackhandAttack() {
        throw new UnsupportedOperationException();
    }

    private static boolean isTargetInItsFace(Xenomorph xenomorph) {
        var target = xenomorph.getTarget();

        return target != null
            && target.isAlive()
            && xenomorph.distanceToSqr(target) <= IN_YOUR_FACE_RANGE_IN_BLOCKS * IN_YOUR_FACE_RANGE_IN_BLOCKS;
    }

    private static void swat(Xenomorph xenomorph, LivingEntity target) {
        // Re-checked at contact: the target may have stepped out of reach during the wind-up.
        if (xenomorph.distanceToSqr(target) > IN_YOUR_FACE_RANGE_IN_BLOCKS * IN_YOUR_FACE_RANGE_IN_BLOCKS) {
            return;
        }

        var damageSource = xenomorph.damageSources().source(AlienDamageTypeKeys.HARBINGER_BACKHAND, xenomorph);

        if (target.isInvulnerableTo(damageSource)) {
            return;
        }

        target.hurt(damageSource, (float) xenomorph.getAttributeValue(Attributes.ATTACK_DAMAGE) * DAMAGE_MULTIPLIER);

        // Thrown away from her, not along her facing, so it clears whatever crowded in from any side.
        HarbingerKnockbackUtil.throwOutward(
            xenomorph,
            target,
            HarbingerKnockbackUtil.SWAT_HORIZONTAL,
            HarbingerKnockbackUtil.SWAT_VERTICAL
        );
    }
}
