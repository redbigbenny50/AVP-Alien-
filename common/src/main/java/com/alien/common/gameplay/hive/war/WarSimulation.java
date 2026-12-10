package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.util.RandomSource;

/**
 * Resolves wars between unloaded hives, which the loaded end condition can't judge. The two sides trade abstract
 * casualties on a slow clock until one has nothing left. Deliberately coarse: strength is population plus bank plus a
 * queen, tilted by the last stand, and each round takes a rolled bite proportional to the enemy's strength.
 */
public final class WarSimulation {

    /** One exchange per this many ticks of war. Slow on purpose - an unwatched war should take real time. */
    private static final long ROUND_INTERVAL_TICKS = 600L;

    /** A queen in the hive is worth this much strength on top of the headcount. */
    private static final int QUEEN_STRENGTH = 6;

    /** The last stand's 25%, applied to the whole side's strength. */
    private static final double LAST_STAND_MULTIPLIER = 1.25D;

    /** Casualties per round, as a fraction of the enemy's strength, before the roll. */
    private static final double BITE_FRACTION = 0.12D;

    private WarSimulation() {}

    /** Resets the round clock when the server stops, so the next world's wars start on time. */
    public static void clear() {
        lastRoundTick = Long.MIN_VALUE;
    }

    /** Game time of the last round fought anywhere. Rounds are global: one sweep resolves every open war at once. */
    private static long lastRoundTick = Long.MIN_VALUE;

    /**
     * Claims this sweep's round, at most one per interval, and reports whether it is due. Uses elapsed time, not a
     * modulo of game time: the sweep runs on the contest cadence, so a modulo would only fire when the two intervals
     * happen to divide.
     */
    public static boolean claimRound(long gameTime) {
        // No round fought yet is always due (gameTime - Long.MIN_VALUE overflows to a negative number, which would read
        // as "not due" forever). A game time behind the last round means another world was opened; the round is due.
        if (lastRoundTick != Long.MIN_VALUE && gameTime >= lastRoundTick && gameTime - lastRoundTick < ROUND_INTERVAL_TICKS) {
            return false;
        }
        lastRoundTick = gameTime;
        return true;
    }

    /** How a simulated round left the war. */
    public enum Outcome {
        /** Both sides still standing; the war goes on. */
        ONGOING,
        /** One side (or both) has nothing left; the caller ends the war as it would on loaded chunks. */
        DECIDED,
        /**
         * Neither bank could pay a single loss, though both sides still count members out in the world. On paper
         * nothing more can fall, so the war would never end: it ends as a draw, with no loser.
         */
        STALEMATE
    }

    /** Trades one round of casualties between two hives. */
    public static Outcome fightRound(RandomSource random, HiveLocation first, HiveLocation second) {
        int firstStrength = strengthOf(first);
        int secondStrength = strengthOf(second);
        if (firstStrength <= 0 || secondStrength <= 0) {
            return Outcome.DECIDED; // somebody was already finished before the round began
        }

        int firstLosses = casualties(random, secondStrength);
        int secondLosses = casualties(random, firstStrength);

        // Both sides take damage at once, so a war can end in a mutual bleed-out. Losses come out of the bank, since an
        // unloaded hive's members are its bank.
        int firstTaken = applyCasualties(first, firstLosses);
        int secondTaken = applyCasualties(second, secondLosses);

        if (firstTaken > 0 || secondTaken > 0) {
            Alien.LOGGER.debug(
                "War round (simulated): {} lost {}, {} lost {} — strength {} vs {}.",
                first.id(),
                firstTaken,
                second.id(),
                secondTaken,
                firstStrength,
                secondStrength
            );
        }

        if (strengthOf(first) <= 0 || strengthOf(second) <= 0) {
            return Outcome.DECIDED;
        }

        return firstTaken == 0 && secondTaken == 0 ? Outcome.STALEMATE : Outcome.ONGOING;
    }

    /** Everything a hive can bring: bodies it is tracking, bodies in the bank, and its queen. */
    private static int strengthOf(HiveLocation location) {
        if (!location.isAlive()) {
            return 0;
        }
        int strength = CastePopulation.totalTrackedPopulation(location) + location.localReserves().getReliableCount();
        if (CastePopulation.countCaste(location, com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS) > 0) {
            strength += QUEEN_STRENGTH;
        }
        return location.isInLastStand() ? (int) Math.round(strength * LAST_STAND_MULTIPLIER) : strength;
    }

    /** A bite of the enemy's strength, with a roll so identical hives do not grind to a perfect draw every time. */
    private static int casualties(RandomSource random, int enemyStrength) {
        int base = (int) Math.floor(enemyStrength * BITE_FRACTION);
        return Math.max(1, base + random.nextInt(3) - 1);
    }

    /** Spends losses out of the reserve bank, heaviest-available first. Returns how many actually fell. */
    private static int applyCasualties(HiveLocation location, int losses) {
        int taken = 0;
        while (taken < losses) {
            var available = location.localReserves().getReliableAvailableEntityTypes();
            if (available.isEmpty() || !location.localReserves().trySpawn(available.get(0))) {
                break; // nothing left to lose - the strength check below will call it
            }
            taken++;
        }
        if (taken > 0) {
            markLineageDirty(location);
        }
        return taken;
    }

    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction != null
                && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
        ) {
            lineage.markDirty();
        }
    }
}
