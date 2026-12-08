package com.alien.compatibility.tacz;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.compatibility.guns.GunDamageParity;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;

/**
 * TACZ identification and its parity multiplier; the budget and floor live in {@link GunDamageParity}. The factor is
 * avp_human's median dps over TACZ's default-pack median ({@code damage x rpm / 60}, shotgun damage split across
 * pellets as TACZ does). Flat, since a {@link DamageSource} doesn't say which gun fired, and a multiplier because half
 * of TACZ's ammo bypasses armour. TACZ hurts twice per bullet; both hits are scaled. The tag is referenced by id, so
 * there is no dependency on TACZ.
 */
public final class TaczBulletResistance {

    /** TACZ's own tag covering all four of its bullet damage types. Referenced by id - no dependency. */
    private static final TagKey<DamageType> TACZ_BULLETS =
        TagKey.create(Registries.DAMAGE_TYPE, ResourceLocation.fromNamespaceAndPath("tacz", "bullets"));

    /** avp_human median dps (20.0) over TACZ median dps (82.7). 1.0 would be unmodified TACZ. */
    public static final float DPS_PARITY_MULTIPLIER = 0.242F;

    /**
     * How much of a TACZ round's damage a xenomorph takes. Kept for old callers; {@code Alien.hurt} uses
     * {@link GunDamageParity} directly.
     */
    public static float damageMultiplier(Alien target, DamageSource damageSource, float incomingDamage) {
        if (!isTaczBullet(damageSource)) {
            return 1.0F;
        }

        return GunDamageParity.damageMultiplier(target, damageSource, incomingDamage);
    }

    /** Whether this damage came from a TACZ gun at all. */
    public static boolean isTaczBullet(DamageSource damageSource) {
        return damageSource.is(TACZ_BULLETS);
    }

    /** Whether this TACZ round ignores armour. Informational only: the multiplier applies either way. */
    public static boolean bypassesArmour(DamageSource damageSource) {
        return isTaczBullet(damageSource) && damageSource.is(DamageTypeTags.BYPASSES_ARMOR);
    }

    private TaczBulletResistance() {}
}
