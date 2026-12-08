package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;

/**
 * A hard-hitting headbutt that stuns.
 * <p>
 * The cooldown is not enforced here: it goes on {@code AttackType.cooldownInTicks}, which {@code AttackCooldownTracker}
 * already honours through {@code XenomorphAttackConfig.selectRegular}. The stun is the crusher charge's effect
 * ({@code AlienMobEffects.getStunnedHolder}): zero movement speed, and AI blocked via
 * {@code MixinLivingEntity_Stunned}.
 */
public final class StunningChargeAttack {

    private StunningChargeAttack() {}

    /**
     * @param id              attack id, e.g. {@code chrysalis_charge}
     * @param damageFraction  multiplier on the caste's OWN {@code ATTACK_DAMAGE} - above 1.0 for a heavy hit
     * @param stunTicks       how long the victim is held
     * @param cooldownInTicks how long before this attack may be chosen again
     * @param durationInTicks swing length, matched to the authored clip
     */
    public static AttackType create(
        String id,
        float damageFraction,
        int stunTicks,
        int cooldownInTicks,
        int durationInTicks
    ) {
        return AttackType.builder(id)
            .requiresHead()
            .defaultDurationInTicks(durationInTicks)
            .cooldownInTicks(cooldownInTicks)
            .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
            .damageApplicator((xenomorph, target) -> apply(xenomorph, target, damageFraction, stunTicks))
            .build();
    }

    private static void apply(Xenomorph xenomorph, LivingEntity target, float damageFraction, int stunTicks) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);

        // No hit, no stun: a blocked, immune or i-framed hit must not stun, or raising a shield would be pointless.
        if (!ScaledDamage.hurtScaled(xenomorph, target, damageFraction)) {
            return;
        }

        target.addEffect(
            new MobEffectInstance(
                AlienMobEffects.getStunnedHolder(),
                stunTicks,
                0,
                false,
                false,
                true
            )
        );
    }
}
