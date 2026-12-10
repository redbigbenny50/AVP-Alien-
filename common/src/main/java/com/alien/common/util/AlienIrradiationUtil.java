package com.alien.common.util;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.key.AlienDamageTypeKeys;

/**
 * The one place that decides what heavy radiation (potion, fallout biome or warhead) does to a xenomorph: normal and
 * nether transmute into irradiated, aberrant dies (the weak line), and irradiated is left alone.
 */
public final class AlienIrradiationUtil {

    private AlienIrradiationUtil() {
        throw new UnsupportedOperationException();
    }

    /**
     * Applies the rule. Server-side only; client callers are a no-op via the transition util, and the kill branch
     * checks for itself.
     *
     * @return true when the alien was killed or transmuted, i.e. the caller must not keep using this entity — a
     *         transmute discards it and spawns a replacement.
     */
    public static boolean irradiate(Alien alien) {
        if (alien.level().isClientSide) {
            return false;
        }

        switch (alien.getVariant()) {
            case ABERRANT -> {
                // Finite: Float.MAX_VALUE becomes NaN in the damage pipeline and leaves the target alive. See
                // LethalDamage.
                alien.hurt(
                    alien.damageSources().source(AlienDamageTypeKeys.RADIATION_SICKNESS),
                    LethalDamage.AMOUNT
                );

                return true;
            }
            case NORMAL, NETHER -> {
                // True only when it really became irradiated (and the old one was discarded); a caste with no
                // irradiated form, or a failed swap, leaves this one in place.
                var result = AlienTransitionUtil.transitionIntoVariant(alien, AlienVariant.IRRADIATED);

                return result instanceof AlienTransitionUtil.AlienTransitionResult.Result(var transition)
                    && transition instanceof com.blib.api.common.entity.v1.EntityTransitionUtil.EntityTransitionResult.Success<?>;
            }
            case IRRADIATED -> {
                return false;
            }
        }

        return false;
    }
}
