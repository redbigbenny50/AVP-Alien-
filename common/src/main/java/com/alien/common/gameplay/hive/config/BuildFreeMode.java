package com.alien.common.gameplay.hive.config;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * The one place to ask whether build-free mode is on: a hive that claims, spreads resin, lays eggs and fights, but
 * never carves or stamps a structure (for adventure maps). Every gate the mode changes routes through here so it can't
 * be half-applied. The setting decides the type of NEW hives; each hive saves the type it was founded as
 * ({@link HiveLocation#isBuildFree()}), so anything about an existing hive asks {@link #isEnabled(HiveLocation)}.
 */
public final class BuildFreeMode {

    private BuildFreeMode() {}

    /** The setting: whether hives founded from now on are build-free. For an existing hive use the overload below. */
    public static boolean isEnabled() {
        return HiveLocationRegistry.INSTANCE.config().buildFreeModeEnabled();
    }

    /** Whether this hive is build-free (fixed at founding). No hive yet: the setting, since it will be founded now. */
    public static boolean isEnabled(@org.jetbrains.annotations.Nullable HiveLocation location) {
        return location == null ? isEnabled() : location.isBuildFree();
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
     * How far (Chebyshev, in chunks) this hive may claim from its centre chunk: the build-free radius for a build-free
     * hive (19x19, or 23x23 under an empress, by default), else {@code maxTerritoryRadiusChunks}.
     */
    public static int claimRadiusChunks(HiveLocation location, HiveConfig config) {
        return isEnabled(location) && !location.isEndStyleHive()
            ? territoryRadiusChunks(location)
            : config.maxTerritoryRadiusChunks();
    }

    /**
     * Most chunks this hive may claim. A build-free hive may fill its whole box, so the cap is the box's area (or
     * {@code maxChunksPerLocation}, if that is larger); otherwise it is {@code maxChunksPerLocation}.
     */
    public static int claimChunkCap(HiveLocation location, HiveConfig config) {
        if (!isEnabled(location) || location.isEndStyleHive()) {
            return config.maxChunksPerLocation();
        }
        var side = 2 * territoryRadiusChunks(location) + 1;
        return Math.max(config.maxChunksPerLocation(), side * side);
    }

    /**
     * The daughter-hive cap in build-free mode, clamped 0..4 since the config is hand-edited. Zero when the queen
     * founds where placed: a daughter can't found inside her mother's claim and has nowhere else to go.
     */
    public static int daughterSlots(HiveLocation location, int normalModeCap) {
        if (!isEnabled(location)) {
            return normalModeCap;
        }
        if (queenFoundsWherePlaced()) {
            return 0;
        }
        return Math.max(0, Math.min(4, HiveLocationRegistry.INSTANCE.config().buildFreeDaughterSlots()));
    }

    /** Beachhead chunks an invader may hold in one rival's ground, clamped 0..6; zero turns invasion off. */
    public static int invasionBeachheadChunks() {
        return Math.max(0, Math.min(6, HiveLocationRegistry.INSTANCE.config().buildFreeInvasionBeachheadChunks()));
    }

    /** How far beyond its own territory box a hive may reach to invade. */
    public static int invasionReachChunks() {
        return Math.max(0, HiveLocationRegistry.INSTANCE.config().buildFreeInvasionReachChunks());
    }

    /** Biomass the invader (not the defender) pays per beachhead chunk. */
    public static int invasionClaimBiomassCost() {
        return Math.max(0, HiveLocationRegistry.INSTANCE.config().buildFreeInvasionClaimBiomassCost());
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
