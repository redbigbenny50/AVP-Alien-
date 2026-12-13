package com.alien.compatibility.guns;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.registry.init.AlienGameRules;
import com.alien.compatibility.pointblank.PointBlankBulletResistance;
import com.alien.compatibility.tacz.TaczBulletResistance;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Brings third-party gun mods (TACZ via {@link TaczBulletResistance}, Point Blank via
 * {@link PointBlankBulletResistance}) in line with avp_human's guns against xenomorphs. Each mod supplies a parity
 * multiplier; on top, one shared per-xenomorph budget caps intake at {@link #DPS_CEILING} a second, and past it every
 * hit still deals {@link #FLOOR} of its damage so the hurt reaction still shows. Behind the {@code gunBalancing} game
 * rule (on by default). Explosions, juveniles (chestbursters, adolescents), facehuggers and eggs are never scaled: they
 * take full gun damage.
 */
public final class GunDamageParity {

    /** No change: not third-party gunfire, not a xenomorph, or an explosion. */
    private static final float UNAFFECTED = 1.0F;

    /**
     * Share of a hit's scaled damage that always lands, however far past the budget. Any non-zero value runs vanilla's
     * hurt reaction; raise it to soften the ceiling, lower it toward 0.05 to harden it.
     */
    public static final float FLOOR = 0.125F;

    /** Most third-party gun damage per second one xenomorph takes: avp_human's best gun, Old Painless, sustains 160. */
    public static final float DPS_CEILING = 160F;

    /** Length of the rolling budget window. */
    private static final int WINDOW_TICKS = 20;

    /**
     * Per-target rolling windows, weakly keyed by entity. Server thread only (see the client guard in
     * {@link #damageMultiplier}).
     */
    private static final Map<Alien, DamageWindow> WINDOWS = new WeakHashMap<>();

    /**
     * How much of an incoming hit a xenomorph actually takes.
     *
     * @return a multiplier to apply to {@code incomingDamage}; 1 when the source is not third-party gunfire
     */
    public static float damageMultiplier(Alien target, DamageSource damageSource, float incomingDamage) {
        if (
            !(target instanceof Xenomorph)
                || target instanceof com.alien.common.gameplay.entity.living.alien.chestburster.Chestburster
                || target instanceof com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent
                || target instanceof com.alien.common.gameplay.entity.living.alien.predalien_chestburster.PredalienChestburster
                || target instanceof com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent
        ) {
            return UNAFFECTED;
        }

        if (damageSource.is(DamageTypeTags.IS_EXPLOSION)) {
            return UNAFFECTED;
        }

        // A deliberate kill (LethalDamage.AMOUNT, e.g. a royal finisher) is never scaled or budgeted.
        if (incomingDamage >= com.alien.common.util.LethalDamage.AMOUNT) {
            return UNAFFECTED;
        }

        // The budget map isn't thread-safe and the client's game rules aren't synced, so client-side calls pass
        // through.
        if (target.level().isClientSide) {
            return UNAFFECTED;
        }

        // The opt-out, checked per hit so /gamerule gunBalancing applies from the next shot.
        if (!target.level().getGameRules().getBoolean(AlienGameRules.GUN_BALANCING)) {
            return UNAFFECTED;
        }

        var parity = parityFor(target, damageSource);

        if (parity == UNAFFECTED) {
            return UNAFFECTED;
        }

        return parity * sustainedFireThrottle(target, incomingDamage * parity);
    }

    /**
     * Which gun mod fired this, and its parity multiplier. TACZ is identified by damage type; Point Blank uses vanilla
     * {@code player_attack}, so it is identified by the hit {@code MixinHurtingItem_PointBlankHit} marks.
     */
    private static float parityFor(Alien target, DamageSource damageSource) {
        if (TaczBulletResistance.isTaczBullet(damageSource)) {
            return TaczBulletResistance.DPS_PARITY_MULTIPLIER;
        }

        if (PointBlankBulletResistance.isPointBlankHit(target)) {
            return PointBlankBulletResistance.DPS_PARITY_MULTIPLIER;
        }

        return UNAFFECTED;
    }

    /**
     * Keeps a xenomorph's third-party gun intake at or under {@link #DPS_CEILING}, with {@link #FLOOR} as the least any
     * hit deals.
     *
     * @return the share of {@code scaledDamage} that lands, in {@code FLOOR..1}
     */
    private static float sustainedFireThrottle(Alien target, float scaledDamage) {
        if (scaledDamage <= 0F) {
            // TACZ's second hurt() per bullet carries 0 when the round has no armour-ignore share: nothing to budget.
            return 1F;
        }

        var now = target.tickCount;
        var window = WINDOWS.computeIfAbsent(target, $ -> new DamageWindow());

        // A started flag rather than an Integer.MIN_VALUE start tick, which overflowed and never reset the window.
        if (!window.started || now - window.startTick >= WINDOW_TICKS || now < window.startTick) {
            window.started = true;
            window.startTick = now;
            window.damage = 0F;
        }

        var remaining = DPS_CEILING * (WINDOW_TICKS / 20F) - window.damage;

        if (remaining <= 0F) {
            return FLOOR; // Budget spent: the hit still registers, weakly.
        }

        window.damage += Math.min(scaledDamage, remaining);

        if (scaledDamage <= remaining) {
            return 1F;
        }

        // The hit that crosses the ceiling keeps the larger of what was left of the budget and the floor.
        return Math.max(remaining / scaledDamage, FLOOR);
    }

    /** Rolling third-party gun damage taken by one xenomorph. */
    private static final class DamageWindow {

        private boolean started;

        private int startTick;

        private float damage;
    }

    private GunDamageParity() {}
}
