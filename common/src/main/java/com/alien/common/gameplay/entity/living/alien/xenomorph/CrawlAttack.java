package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.world.InteractionHand;

/**
 * A caste's attacks while knocked into a crawl: the arm or bite swings with the same art and sound, for less damage.
 * {@code crawlAttack()} lets the attack through the posture gate and turns on the crawl preference in
 * {@code XenomorphAttackConfig}, so a caste whose only crawl attack is unusable (both arms gone) has no attack at all.
 */
public final class CrawlAttack {

    /** Which limb the crawl attack needs - the mirrored arm swing, or the bite. */
    public enum Limb {
        ARM,
        HEAD
    }

    private CrawlAttack() {}

    /**
     * @param id              attack id, e.g. {@code praetorian_crawl_claw}
     * @param damageFraction  multiplier on the caste's OWN {@code ATTACK_DAMAGE} - the posture penalty
     * @param limb            what the swing needs; ARM attacks mirror, HEAD ones do not
     * @param durationInTicks swing length, matched to the authored clip
     */
    public static AttackType create(String id, float damageFraction, Limb limb, int durationInTicks) {
        var builder = AttackType.builder(id)
            .crawlAttack()
            .defaultDurationInTicks(durationInTicks)
            .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
            .damageApplicator((xenomorph, target) -> apply(xenomorph, target, damageFraction));

        return (limb == Limb.HEAD ? builder.requiresHead() : builder.requiresAnyArm()).build();
    }

    private static void apply(Xenomorph xenomorph, net.minecraft.world.entity.LivingEntity target, float damageFraction) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);
        ScaledDamage.hurtScaled(xenomorph, target, damageFraction);
    }
}
