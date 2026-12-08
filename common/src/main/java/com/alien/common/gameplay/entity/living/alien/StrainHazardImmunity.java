package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienDamageTypesTags;
import net.minecraft.world.damagesource.DamageSource;

/**
 * Which environmental hazards each strain shrugs off, checked at the damage. Read by the xenomorphs through
 * {@code Alien.isInvulnerableTo} and by the non-alien props: ovipositors (one shared type, so they read their royal's
 * variant) and royal cocoons. All strains: suffocation and acid rain. Cold ({@code freeze}): all but nether. Radiation:
 * only aberrant takes it. Cryo fuel: only irradiated is immune. Rocket flames: only nether. Being run over: none. Heat
 * is vanilla fire, handled by {@code fireImmune()}. Space-mod entity tags stop hazards ticking where they can (see
 * {@code AlienEntityTypeTagProvider.addSpaceHazardImmunities}); this is the damage-side backstop.
 */
public final class StrainHazardImmunity {

    public static boolean isImmune(AlienVariant variant, DamageSource damageSource) {
        if (damageSource.is(AlienDamageTypesTags.SUFFOCATION) || damageSource.is(AlienDamageTypesTags.ACID_RAIN)) {
            return true;
        }

        if (damageSource.is(AlienDamageTypesTags.RADIATION)) {
            return variant != AlienVariant.ABERRANT;
        }

        if (damageSource.is(AlienDamageTypesTags.EXTREME_COLD)) {
            return variant != AlienVariant.NETHER;
        }

        if (damageSource.is(AlienDamageTypesTags.CRYO_FUEL)) {
            return variant == AlienVariant.IRRADIATED;
        }

        if (damageSource.is(AlienDamageTypesTags.ROCKET_FLAMES)) {
            return variant == AlienVariant.NETHER;
        }

        return false;
    }

    private StrainHazardImmunity() {
        throw new UnsupportedOperationException();
    }
}
