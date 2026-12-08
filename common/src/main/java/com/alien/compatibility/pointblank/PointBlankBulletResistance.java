package com.alien.compatibility.pointblank;

import com.alien.compatibility.guns.GunDamageParity;
import net.minecraft.world.entity.Entity;

/**
 * Pic's Point Blank: hit identification and its parity multiplier (budget and floor live in {@link GunDamageParity}).
 * Point Blank has no damage type of its own (bullets are {@code playerAttack}), but every non-explosive hit goes
 * through {@code HurtingItem.hurtEntity}; {@code MixinHurtingItem_PointBlankHit} marks the target during that call, so
 * {@link #isPointBlankHit} is exact and melee never matches. Explosions stay unscaled. The mixin is {@code @Pseudo}, so
 * without Point Blank the mark is never set.
 */
public final class PointBlankBulletResistance {

    /**
     * avp_human median dps (20.0) over Point Blank's median (66.7, from 57 of its 2.2.0 gun definitions, launchers
     * excluded, as {@code damage x pellets x rpm / 60}). Pellets each carry full listed damage, unlike TACZ. Derived at
     * default {@code hitscanDamageModifier}; applies on top of whatever a server sets.
     */
    public static final float DPS_PARITY_MULTIPLIER = 0.300F;

    /**
     * The entity a Point Blank round is landing on right now, on this thread; null outside {@code hurtEntity}. Keyed to
     * the target rather than a boolean, so a mark left by an aborted hit can only ever match that one entity.
     */
    private static final ThreadLocal<Entity> CURRENT_TARGET = new ThreadLocal<>();

    /** Called at the head of Point Blank's {@code HurtingItem.hurtEntity}. */
    public static void beginHit(Entity target) {
        CURRENT_TARGET.set(target);
    }

    /** Called at the return of Point Blank's {@code HurtingItem.hurtEntity}. */
    public static void endHit() {
        CURRENT_TARGET.remove();
    }

    /** Whether the damage {@code target} is taking right now is a Point Blank round. */
    public static boolean isPointBlankHit(Entity target) {
        return target != null && CURRENT_TARGET.get() == target;
    }

    private PointBlankBulletResistance() {}
}
