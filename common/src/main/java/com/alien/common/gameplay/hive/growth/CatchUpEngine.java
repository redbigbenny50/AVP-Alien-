package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.server.level.ServerLevel;

/**
 * Deferred simulation: catches a {@link HiveLocation} up to {@code currentTick} by adding biomass for the elapsed time
 * ({@link BiomassIncome#unloadedPerSecond}), claiming chunks while it can afford them (explorer-driven when loaded,
 * slower passive claims when unloaded), and setting {@code lastGrowthTick}. Calling twice in one tick does nothing.
 * While {@link LoadedBiomassTicker} is paying a watched hive, the loaded path claims only, so that time is never also
 * paid at the unloaded rate. Used by {@link com.alien.common.gameplay.hive.tick.HiveLocationSlowTickTask} and
 * {@link com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask}.
 */
public final class CatchUpEngine {

    /** Unpaid fraction of unloaded income per location. Weak keys: a removed location drops out by itself. */
    private static final java.util.Map<HiveLocation, Double> REMAINDER = new java.util.WeakHashMap<>();

    private CatchUpEngine() {}

    public static void catchUpTo(ServerLevel level, HiveLocation location, LineageFactionData lineage, long currentTick) {
        run(level, location, lineage, currentTick, false, true);
    }

    /**
     * Loaded catch-up. Pass {@code loadedIncomeActive} true while {@link LoadedBiomassTicker} is paying this hive (a
     * player is near): then only claims run and the clock is left to the ticker.
     */
    public static void catchUpTo(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long currentTick,
        boolean loadedIncomeActive
    ) {
        run(level, location, lineage, currentTick, false, !loadedIncomeActive);
    }

    public static void catchUpUnloadedTo(ServerLevel level, HiveLocation location, LineageFactionData lineage, long currentTick) {
        run(level, location, lineage, currentTick, true, true);
    }

    /**
     * Pays the unloaded rate for exactly the time from {@code lastGrowthTick} to {@code upToTick} and moves the clock
     * there. Whole biomass is paid and the fraction carried to the next visit, so a hive visited every tick still earns
     * its full rate. Does nothing when no time has passed.
     */
    public static void payUnloadedIncome(
        HiveLocation location,
        LineageFactionData lineage,
        long upToTick,
        boolean pastFoundingTarget
    ) {
        var elapsed = upToTick - location.lastGrowthTick();
        if (elapsed <= 0) {
            return;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        var perSec = BiomassIncome.unloadedPerSecond(location, lineage, config);
        var earned = Math.max(0.0, perSec) * elapsed / 20.0 + REMAINDER.getOrDefault(location, 0.0);
        var whole = Math.floor(earned);
        var income = whole >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) whole;
        REMAINDER.put(location, earned - whole);

        if (income > 0) {
            // Unloaded income banks past the founding target (see BiomassIncome.unloadedBiomassCap).
            var cap = pastFoundingTarget
                ? BiomassIncome.unloadedBiomassCap(location, config)
                : BiomassIncome.biomassCap(location, config);
            BiomassIncome.addUpToCap(location, income, cap);
        }

        location.setLastGrowthTick(upToTick);
    }

    private static void run(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long currentTick,
        boolean passiveClaims,
        boolean payIncome
    ) {
        var config = HiveLocationRegistry.INSTANCE.config();
        HiveLocationClaims.releaseDisconnectedClaims(level, location);

        if (payIncome) {
            payUnloadedIncome(location, lineage, currentTick, passiveClaims);
        }

        if (!passiveClaims) {
            location.setLastPassiveClaimTick(currentTick);
        }

        // Angry locations don't claim. A new location may have no boss bar yet: treat that as not angry.
        var bossBar = location.bossBar();
        if (bossBar != null && bossBar.isAngry()) {
            return;
        }

        var claimLimit = passiveClaims ? passiveClaimLimit(location, currentTick, config) : loadedClaimLimit(config);
        if (claimLimit <= 0) {
            return;
        }

        runClaimLoop(level, location, lineage, currentTick, config, passiveClaims, claimLimit);
    }

    private static void runClaimLoop(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long currentTick,
        com.alien.common.gameplay.hive.config.HiveConfig config,
        boolean passiveClaims,
        int claimLimit
    ) {
        var claimsThisRun = 0;
        var lineageTotal = HiveLocationClaims.totalChunksFor(lineage);

        while (
            claimsThisRun < claimLimit
                && location.claimedChunks().size() < com.alien.common.gameplay.hive.config.BuildFreeMode.claimChunkCap(location, config)
                && lineageTotal < config.maxChunksPerLineage()
        ) {
            // A queen-founded hive doesn't spend on expansion until its queen is reproductive, so it can pay for her
            // ovipositor first. Queenless hives claim normally.
            if (location.founderId() != null && !location.reproductiveEstablished()) {
                return;
            }

            // While the carve site is starved (a resin payment bounced), claims stand aside so biomass finishes the
            // build.
            if (location.isConstructionStarved()) {
                return;
            }

            // Build-free: territory is filled by presence, not bought. Hive members fill claims free, with no cost and
            // no population-ratio gate; the configured radius is the only bound.
            var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
            var cost = buildFree ? 0 : BiomassIncome.claimCost(location, config);

            if (!buildFree) {
                if (!hasEnoughPopulationToClaim(location, config)) {
                    return;
                }
                if (location.biomass() < cost) {
                    return;
                }
            }

            var nextChunk = passiveClaims
                ? ChunkPicker.pickPassiveChunk(level, location, config)
                : ChunkPicker.pickNextChunk(level, location, config);
            if (nextChunk == null) {
                return;
            }

            location.setBiomass(location.biomass() - cost);
            HiveLocationClaims.claim(level, location, nextChunk, currentTick);
            claimsThisRun++;
            lineageTotal++;
        }
    }

    private static int passiveClaimLimit(
        HiveLocation location,
        long currentTick,
        com.alien.common.gameplay.hive.config.HiveConfig config
    ) {
        var perWindow = Math.max(0, config.maxPassiveClaimsPerUnloadedScan());
        if (perWindow <= 0) {
            location.setLastPassiveClaimTick(currentTick);
            return 0;
        }

        var interval = Math.max(1L, config.lineageScanIntervalTicks());
        var lastPassiveTick = location.lastPassiveClaimTick();
        if (lastPassiveTick <= 0L || currentTick <= lastPassiveTick) {
            location.setLastPassiveClaimTick(currentTick);
            return 0;
        }

        var elapsed = currentTick - lastPassiveTick;
        var elapsedWindows = elapsed / interval;
        if (elapsedWindows <= 0L) {
            return 0;
        }

        var maxWindows = Math.max(1, config.passiveClaimCatchUpWindowCap());
        var windowsToApply = Math.min(elapsedWindows, maxWindows);
        if (elapsedWindows > maxWindows) {
            location.setLastPassiveClaimTick(currentTick);
        } else {
            location.setLastPassiveClaimTick(lastPassiveTick + windowsToApply * interval);
        }

        var limit = windowsToApply * (long) perWindow;
        return limit > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) limit;
    }

    private static int loadedClaimLimit(com.alien.common.gameplay.hive.config.HiveConfig config) {
        return Math.max(0, config.maxClaimsPerScan());
    }

    private static boolean hasEnoughPopulationToClaim(
        HiveLocation location,
        com.alien.common.gameplay.hive.config.HiveConfig config
    ) {
        var cap = location.claimedChunks().size() * config.populationPerChunk();
        if (cap <= 0) {
            return false;
        }

        var requiredPopulation = (int) Math.ceil(cap * config.minimumPopulationRatioForClaiming());
        return CastePopulation.totalTrackedPopulation(location) >= requiredPopulation;
    }
}
