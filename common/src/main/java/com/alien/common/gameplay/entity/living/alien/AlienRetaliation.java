package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.util.AlienPredicates;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/**
 * Makes a hive answer an attack it is not expecting, e.g. another mod's mobs that sit in no threat tier.
 * <p>
 * An alien already fights back against whatever hurt it, but only that one alien, and only for 200 ticks. Both halves
 * here work by calling {@code setLastHurtByMob} on aliens, the same field that override tests, so every ally, captive
 * and validity rule still applies. Nothing the hive refuses to attack becomes attackable.
 */
public final class AlienRetaliation {

    /** How far a cry for help carries. Deliberately short: the hall you are standing in, not the whole hive. */
    private static final double SHARE_RADIUS = 16.0D;

    /** At most this many neighbours take up the grudge per hit. Caps the writes, not the query. */
    private static final int MAX_SHARED = 8;

    /**
     * A victim shares a grudge against the same attacker at most this often. A xenomorph under sustained fire is hurt
     * many times a second, and each share is a 32-block entity query.
     */
    private static final int SHARE_INTERVAL_TICKS = 10;

    /** Per victim: who it last shared a grudge against, and when. Weak keys, so dead or unloaded aliens drop out. */
    private static final java.util.Map<Alien, LastShare> LAST_SHARE = new java.util.WeakHashMap<>();

    private record LastShare(
        int attackerId,
        int tick
    ) {}

    /** Within this, an attacker still in reach keeps the grudge alive rather than letting it time out. */
    private static final double PERSIST_RADIUS = 24.0D;

    private AlienRetaliation() {}

    /**
     * A hive member was hurt: nearby allies take the same attacker personally.
     * <p>
     * A neighbour only adopts the attacker if {@code canContinueTargeting} accepts it, so friendly fire, captives and
     * anything the hive protects stay excluded. This widens who responds, never what is attackable.
     */
    public static void shareGrudge(Alien victim, LivingEntity attacker) {
        if (victim.level().isClientSide || !attacker.isAlive() || AlienPredicates.isIgnoredByHive(attacker)) {
            return;
        }

        // An alien hurt by its own side must never turn the hall on itself.
        if (attacker instanceof Alien attackingAlien && !AlienPredicates.areAliensEnemies(victim, attackingAlien)) {
            return;
        }

        // Rate limit: the same attacker hitting the same victim again within the interval changes nothing nearby.
        var last = LAST_SHARE.get(victim);
        if (
            last != null && last.attackerId() == attacker.getId() && victim.tickCount - last.tick() >= 0
                && victim.tickCount - last.tick() < SHARE_INTERVAL_TICKS
        ) {
            return;
        }
        LAST_SHARE.put(victim, new LastShare(attacker.getId(), victim.tickCount));

        var shared = 0;

        for (
            var neighbour : victim.level()
                .getEntitiesOfClass(
                    Alien.class,
                    AABB.ofSize(victim.position(), SHARE_RADIUS * 2, SHARE_RADIUS * 2, SHARE_RADIUS * 2)
                )
        ) {
            if (shared >= MAX_SHARED) {
                break;
            }

            if (neighbour == victim || neighbour == attacker || !neighbour.isAlive()) {
                continue;
            }

            // Only aliens of the same side answer; a rival hive's drone does not come running.
            if (AlienPredicates.areAliensEnemies(victim, neighbour)) {
                continue;
            }

            // Already angry at it, or would refuse it anyway: nothing to do.
            if (
                neighbour.getLastHurtByMob() == attacker
                    || !AlienPredicates.canContinueTargeting(neighbour, attacker)
            ) {
                continue;
            }

            neighbour.setLastHurtByMob(attacker);
            shared++;
        }
    }

    /**
     * Keeps a grudge alive while the attacker is still present.
     * <p>
     * The 200-tick window suits "it hit me and ran". Re-stamping it while the attacker is alive and within
     * {@value #PERSIST_RADIUS} blocks turns it into a leash; once the attacker dies or leaves, the normal timeout
     * applies. The re-stamp does not count as a new hit: checks that mean "was just hit" read
     * {@link Alien#getLastHitByMobTimestamp()} (see {@link #lastHitTimestamp}), and kill credit still times out.
     */
    public static void refreshGrudge(Alien alien) {
        if (alien.level().isClientSide) {
            return;
        }

        var attacker = alien.getLastHurtByMob();

        if (attacker == null || !attacker.isAlive()) {
            return;
        }

        if (alien.distanceToSqr(attacker) > PERSIST_RADIUS * PERSIST_RADIUS) {
            return;
        }

        // Re-stamp through setLastHurtByMob rather than writing the timestamp, so any vanilla or mixin bookkeeping
        // still runs. Done as a refresh, so the alien's real last-hit time stays put.
        alien.refreshGrudgeStamp(attacker);
    }

    /**
     * {@return the tick {@code entity} was last really hit} For an alien that is its own last-hit time, which the
     * grudge leash never moves; for anything else, vanilla's timestamp.
     */
    public static int lastHitTimestamp(LivingEntity entity) {
        return entity instanceof Alien alien ? alien.getLastHitByMobTimestamp() : entity.getLastHurtByMobTimestamp();
    }
}
