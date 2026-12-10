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
 * Used by {@link com.alien.common.gameplay.hive.tick.HiveLocationSlowTickTask} and
 * {@link com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask}.
 */
public final class CatchUpEngine {

    private CatchUpEngine() {}

    public static void catchUpTo(ServerLevel level, HiveLocation location, LineageFactionData lineage, long currentTick) {
        catchUpTo(level, location, lineage, currentTick, false);
    }

    public static void catchUpUnloadedTo(ServerLevel level, HiveLocation location, LineageFactionData lineage, long currentTick) {
        catchUpTo(level, location, lineage, currentTick, true);
    }

    private static void catchUpTo(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long currentTick,
        boolean passiveClaims
    ) {
        var config = HiveLocationRegistry.INSTANCE.config();
        HiveLocationClaims.releaseDisconnectedClaims(level, location);

        var elapsed = currentTick - location.lastGrowthTick();

        if (elapsed > 0) {
            var perSec = BiomassIncome.unloadedPerSecond(location, lineage, config);
            var income = (int) Math.round(perSec * elapsed / 20.0);

            if (income > 0) {
                // Unloaded income banks past the founding target (see BiomassIncome.unloadedBiomassCap).
                var cap = passiveClaims
                    ? BiomassIncome.unloadedBiomassCap(location, config)
                    : BiomassIncome.biomassCap(location, config);
                BiomassIncome.addUpToCap(location, income, cap);
            }

            location.setLastGrowthTick(currentTick);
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
