package com.alien.common.gameplay.entity.living.alien.xenomorph;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

@FunctionalInterface
public interface DamageApplicator {

    DamageApplicator DEFAULT = (xenomorph, target) -> {
        // Nov 9 - the shared reach rule, which also covers striking down from a ceiling.
        if (!xenomorph.canMeleeReach(target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);
        xenomorph.doHurtTarget(target);
    };

    DamageApplicator NOOP = (xenomorph, target) -> {};

    void apply(Xenomorph xenomorph, LivingEntity target);
}
