package com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.ai;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.gameplay.entity.dismemberment.RavagerHeadDismemberment;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.Ravager;
import com.alien.common.registry.key.AlienDamageTypeKeys;
import com.blib.api.common.dismemberment.v1.LimbCategories;
import com.blib.api.common.dismemberment.v1.LimbDismemberer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.List;

public class RavagerClawAttackActions {

    /** Base chance for the double-claw strike to rip off an arm; bonuses below add on top. */
    private static final float ARM_BASE_CHANCE = 0.40F;

    /** Bonus scaled by {@code 1 - currentHp / maxHp}: a near-dead target gets all of it, a full-health one none. */
    private static final float ARM_LOW_HEALTH_BONUS = 0.40F;

    /** Bonus scaled by the share of the target's max health this strike dealt, capped at 1x. */
    private static final float ARM_DAMAGE_BONUS = 0.20F;

    /** Single-claw AOE strike. Beheads any smaller-than-ravager target it kills; larger targets just take damage. */
    public static void singleClaw(Ravager ravager) {
        var damageSource = ravager.damageSources().source(AlienDamageTypeKeys.RAVAGER_CLAW, ravager);
        var damage = (float) ravager.getAttributeValue(Attributes.ATTACK_DAMAGE);

        for (var target : targetsInFront(ravager)) {
            if (target.isInvulnerableTo(damageSource)) {
                continue;
            }

            target.hurt(damageSource, damage);

            if (target.isDeadOrDying() && RavagerAreaAttackUtil.isSmallerThanRavager(ravager, target)) {
                RavagerHeadDismemberment.tryDismemberHead(
                    target,
                    RavagerHeadDismemberment.knockbackAwayFrom(ravager)
                );
            }
        }
    }

    /**
     * Double-claw AOE strike. Each target smaller than the ravager also rolls to lose an arm, more likely as it nears
     * death and the heavier the hit (it need not die). With one arm missing the strike deals half damage; with none,
     * {@code requiresAnyArm()} on the AttackType refuses the swing.
     */
    public static void doubleClaw(Ravager ravager) {
        var damageSource = ravager.damageSources().source(AlienDamageTypeKeys.RAVAGER_CLAW, ravager);
        var bothArms = !MirroredAttackSide.isArmDetached(ravager, true)
            && !MirroredAttackSide.isArmDetached(ravager, false);
        var damage = (float) ravager.getAttributeValue(Attributes.ATTACK_DAMAGE) * (bothArms ? 1.0F : 0.5F);

        for (var target : targetsInFront(ravager)) {
            if (target.isInvulnerableTo(damageSource)) {
                continue;
            }

            var healthBefore = target.getHealth();
            var landed = target.hurt(damageSource, damage);
            var damageDealt = Math.max(0F, healthBefore - target.getHealth());

            // A blocked or refused swing (shield, hurt cooldown, dodge) takes no arm.
            if (!landed || !RavagerAreaAttackUtil.isSmallerThanRavager(ravager, target)) {
                continue;
            }

            var chance = armDismemberChance(target, damageDealt);

            if (ravager.getRandom().nextFloat() < chance) {
                LimbDismemberer.detachFirstOfCategory(target, LimbCategories.ARM, null);
            }
        }
    }

    private static float armDismemberChance(LivingEntity target, float damageDealt) {
        var maxHealth = target.getMaxHealth();

        if (maxHealth <= 0F) {
            return ARM_BASE_CHANCE;
        }

        var healthRatio = Mth.clamp(target.getHealth() / maxHealth, 0F, 1F);
        var damageRatio = Mth.clamp(damageDealt / maxHealth, 0F, 1F);

        var chance = ARM_BASE_CHANCE
            + ARM_LOW_HEALTH_BONUS * (1F - healthRatio)
            + ARM_DAMAGE_BONUS * damageRatio;

        return Mth.clamp(chance, 0F, 1F);
    }

    private static List<LivingEntity> targetsInFront(Ravager ravager) {
        return RavagerAreaAttackUtil.getEntitiesInFront(
            ravager,
            Ravager.FRONT_AOE_RANGE_IN_BLOCKS,
            Ravager.FRONT_AOE_CONE_ANGLE_DEGREES
        );
    }

    private RavagerClawAttackActions() {
        throw new UnsupportedOperationException();
    }
}
