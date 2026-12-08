package com.alien.common.gameplay.hive.config;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * The one place to ask whether build-free mode is on: a hive that claims, spreads resin, lays eggs and fights, but
 * never carves or stamps a structure (for adventure maps). Every gate the mode changes routes through here so it can't
 * be half-applied. A global switch, not per-hive.
 */
public final class BuildFreeMode {

    private BuildFreeMode() {}

    /** The master switch. Everything else in this class assumes it has already been consulted. */
    public static boolean isEnabled() {
        return HiveLocationRegistry.INSTANCE.config().buildFreeModeEnabled();
    }

    /**
     * Half the slab band: in build-free mode the hive extends this far above and below the queen, not upward only, so
     * floors below her in a prebuilt base are still part of the hive. End-style hives centre their slab the same way.
     */
    public static int slabHalfHeight() {
        return Math.max(1, HiveLocationRegistry.INSTANCE.config().buildFreeSlabHalfHeight());
    }

    /** Territory half-width in chunks, from this location's own empress state (neighbouring lineages may differ). */
    public static int territoryRadiusChunks(HiveLocation location) {
        var config = HiveLocationRegistry.INSTANCE.config();
        return Math.max(
            1,
            isEmpressInfluenced(location)
                ? config.buildFreeEmpressTerritoryRadiusChunks()
                : config.buildFreeTerritoryRadiusChunks()
        );
    }

    /**
     * The daughter-hive cap in build-free mode, clamped 0..4 since the config is hand-edited. Zero when the queen
     * founds where placed: a daughter can't found inside her mother's claim and has nowhere else to go.
     */
    public static int daughterSlots(int normalModeCap) {
        if (!isEnabled()) {
            return normalModeCap;
        }
        if (queenFoundsWherePlaced()) {
            return 0;
        }
        return Math.max(0, Math.min(4, HiveLocationRegistry.INSTANCE.config().buildFreeDaughterSlots()));
    }

    /**
     * Beachhead chunks an invader may hold, clamped 0..6; zero turns invasion off. Not read yet: the invasion convoy
     * that would claim them doesn't exist.
     */
    public static int invasionBeachheadChunks() {
        if (!isEnabled()) {
            return 0;
        }
        return Math.max(0, Math.min(6, HiveLocationRegistry.INSTANCE.config().buildFreeInvasionBeachheadChunks()));
    }

    /** How far beyond its own territory box a hive may reach to invade. */
    public static int invasionReachChunks() {
        return isEnabled() ? HiveLocationRegistry.INSTANCE.config().buildFreeInvasionReachChunks() : 0;
    }

    /** Biomass the invader (not the defender) pays per beachhead chunk. */
    public static int invasionClaimBiomassCost() {
        return isEnabled() ? HiveLocationRegistry.INSTANCE.config().buildFreeInvasionClaimBiomassCost() : 0;
    }

    /** Whether the queen founds where she is placed instead of locating an anchor and digging to it. */
    public static boolean queenFoundsWherePlaced() {
        return isEnabled() && HiveLocationRegistry.INSTANCE.config().buildFreeQueenFoundsWherePlaced();
    }

    private static boolean isEmpressInfluenced(HiveLocation location) {
        var faction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
        return faction != null
            && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
            && lineage.empressId() != null;
    }
}
