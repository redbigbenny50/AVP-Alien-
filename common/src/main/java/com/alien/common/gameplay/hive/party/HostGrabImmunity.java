package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.FreeMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * After a carried host gets free (struggle won, or the carrier attacked), for {@link #ESCAPE_DURATION_TICKS} the host
 * is grab-immune (xenos still attack it, they just stop trying to take it alive) and the carrier is stunned until the
 * timer ends or it is hit. Both are in memory only.
 */
public final class HostGrabImmunity {

    private HostGrabImmunity() {}

    /** Grab-immunity and carrier stun both last one minute. */
    public static final int ESCAPE_DURATION_TICKS = 60 * 20;

    /**
     * Longer grab-immunity for a player webbed into a host chamber, so crawling out before an egg arrives is a real
     * escape rather than being picked straight back up.
     */
    public static final int EMBED_ESCAPE_DURATION_TICKS = 120 * 20;

    /** Game time at which each host's grab-immunity expires. */
    private static final Map<Entity, Long> IMMUNE_UNTIL = new WeakHashMap<>();

    /** Each stunned carrier: when it recovers, and the tick the stun began. */
    private static final Map<Alien, Stun> STUNNED = new WeakHashMap<>();

    /** Grants a freed host grab-immunity for {@link #ESCAPE_DURATION_TICKS}. */
    public static void grantImmunity(Entity host) {
        grantImmunity(host, ESCAPE_DURATION_TICKS);
    }

    /** Grants grab-immunity for a specific duration (see {@link #EMBED_ESCAPE_DURATION_TICKS}). */
    public static void grantImmunity(Entity host, int durationTicks) {
        IMMUNE_UNTIL.put(host, host.level().getGameTime() + durationTicks);
    }

    public static boolean isImmune(Entity host) {
        var until = IMMUNE_UNTIL.get(host);
        if (until == null) {
            return false;
        }
        if (host.level().getGameTime() >= until) {
            IMMUNE_UNTIL.remove(host);
            return false;
        }
        return true;
    }

    /** Stuns the drone that just lost its catch: idle until the timer runs out or something hits it. */
    public static void stun(Alien carrier) {
        STUNNED.put(
            carrier,
            new Stun(carrier.level().getGameTime() + ESCAPE_DURATION_TICKS, carrier.tickCount)
        );
        if (carrier instanceof FreeMob freeMob) {
            freeMob.removeFreedom();
        }
    }

    public static boolean isStunned(Alien carrier) {
        return STUNNED.containsKey(carrier);
    }

    /**
     * Called from the carrier's tick: ends the stun when it expires, or on a hit landed strictly after the stun began.
     * The blow that freed the host lands on the stun's own tick, so it must not count.
     */
    public static void tickStun(Alien carrier) {
        var stun = STUNNED.get(carrier);
        if (stun == null) {
            return;
        }
        boolean recovered = carrier.level().getGameTime() >= stun.recoversAt();
        boolean wokenByPain = carrier.getLastHurtByMob() != null
            && carrier.getLastHurtByMobTimestamp() > stun.startedAtTick()
            && carrier.tickCount - carrier.getLastHurtByMobTimestamp() < 5;
        if (recovered || wokenByPain) {
            wake(carrier);
        }
    }

    /** Ends a stun immediately (recovered, or hit). */
    public static void wake(Alien carrier) {
        if (STUNNED.remove(carrier) != null && carrier instanceof FreeMob freeMob) {
            freeMob.restoreFreedom();
        }
    }

    private record Stun(
        long recoversAt,
        int startedAtTick
    ) {}

    /**
     * Releases a carried host: it dismounts, regains its freedom and grab-immunity, and the carrier is stunned. Used
     * for a won struggle and for a rescue by hurting the carrier.
     */
    public static void breakCapture(Alien carrier, LivingEntity host) {
        host.stopRiding();
        if (host instanceof Mob mob && mob instanceof FreeMob freeMob) {
            freeMob.restoreFreedom();
        }
        grantImmunity(host);
        stun(carrier);
    }
}
