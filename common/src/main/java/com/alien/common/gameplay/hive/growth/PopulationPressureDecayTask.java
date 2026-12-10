package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationBootstrapProtection;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;

public final class PopulationPressureDecayTask {

    private PopulationPressureDecayTask() {}

    /** Sustained combat required before territory attrition starts: 15 minutes. */
    private static final long SIEGE_THRESHOLD_TICKS = 15L * 60L * 20L;

    /**
     * Siege clock ceiling: 30 minutes. The clock drains at the accrual rate after fighting stops, so this also limits
     * post-combat pruning to about 15 minutes past the threshold.
     */
    private static final long SIEGE_CLOCK_CAP_TICKS = 30L * 60L * 20L;

    public static void scanAll(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                continue; // end-style: a fixed footprint never decays while the hive lives
            }
            if (!location.isAlive() || location.isInhibited()) {
                continue;
            }
            // No chunk decay for a build-free hive: its territory is a fixed configured box, nothing to push back.
            if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
                continue;
            }
            // Empress-influenced hives don't decay: her raised member cap isn't matched by populationPerChunk, so
            // they'd read as under-populated and be shaved.
            if (location.isEmpressInfluenced()) {
                continue;
            }
            if (HiveLocationBootstrapProtection.isProtected(location, config)) {
                continue;
            }

            var level = server.getLevel(location.dimension());
            if (level == null) {
                continue;
            }

            // No attrition while unloaded: an unloaded hive only counts its bank, so it would be shaved for nobody.
            if (!com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask.anyClaimedChunkLoaded(level, location)) {
                continue;
            }

            // Heal first: any built chunk that lost its claim gets it back. The structure is the claim.
            HiveLocationClaims.reclaimStructureChunks(level, location, level.getGameTime());

            HiveLocationClaims.releaseDisconnectedClaims(level, location);

            // Siege gate: the population shave only runs after prolonged combat. The siege clock gains a scan interval
            // when a qualifying hit landed since the last scan (see the hurt hook in Alien) and drains at the same rate
            // otherwise, so a lull doesn't reset it and it stays over the threshold for a while after the fight.
            var now = level.getGameTime();
            var scanInterval = Math.max(1L, config.lineageScanIntervalTicks());
            var hitSinceLastScan = location.lastCombatDamageTick() > 0L
                && now - location.lastCombatDamageTick() <= scanInterval;
            var siegeClockBefore = location.siegeCombatTicks();
            var siegeClock = hitSinceLastScan
                ? Math.min(SIEGE_CLOCK_CAP_TICKS, siegeClockBefore + scanInterval)
                : Math.max(0L, siegeClockBefore - scanInterval);
            location.setSiegeCombatTicks(siegeClock);

            if (siegeClock < SIEGE_THRESHOLD_TICKS) {
                continue;
            }
            if (siegeClockBefore < SIEGE_THRESHOLD_TICKS) {
                com.alien.Alien.LOGGER.info(
                    "Hive: location {} has endured {} min of sustained combat - territory attrition is now active",
                    location.id().value(),
                    siegeClock / (20L * 60L)
                );
            }

            // The floor is the founding core, not one chunk: attrition only takes back expansion.
            var floor = foundingCoreChunkCount(config);
            while (location.claimedChunks().size() > floor && isBelowPopulationRatio(location, config)) {
                var chunk = pickOutermostReleasableChunk(location);
                if (chunk == null) {
                    break;
                }
                HiveLocationClaims.release(level, location, chunk);
            }
        }
    }

    private static boolean isBelowPopulationRatio(
        HiveLocation location,
        com.alien.common.gameplay.hive.config.HiveConfig config
    ) {
        var cap = location.claimedChunks().size() * config.populationPerChunk();
        if (cap <= 0) {
            return false;
        }

        // Measures fullness, not decline; tolerable because the founding-core floor means it can't cost a hive its
        // homeland.
        var requiredPopulation = (int) Math.ceil(cap * config.minimumPopulationRatioForClaiming());
        return CastePopulation.totalTrackedPopulation(location) < requiredPopulation;
    }

    /**
     * Chunk count of the founding core (radius {@code initialHiveLocationClaimRadiusChunks}, 3x3 by default), the floor
     * attrition never shaves past. A one-chunk floor let decay push small hives onto the migration trigger, which
     * removed the location.
     */
    private static int foundingCoreChunkCount(com.alien.common.gameplay.hive.config.HiveConfig config) {
        var radius = Math.max(0, config.initialHiveLocationClaimRadiusChunks());
        var side = 2 * radius + 1;
        return side * side;
    }

    private static @Nullable ChunkPos pickOutermostReleasableChunk(HiveLocation location) {
        var centerChunk = new ChunkPos(location.centerPos());
        var foundingClaimTick = foundingClaimTick(location);

        return location.claimedChunks()
            .stream()
            .filter(chunk -> !chunk.equals(centerChunk))
            // Expansion only: the founding core shares one claim tick and is never released. This also holds when the
            // core came out smaller because neighbours owned some chunks.
            .filter(chunk -> location.chunkClaimTicks().getOrDefault(chunk, 0L) > foundingClaimTick)
            // Never release a chunk with built structure; the chamber systems key on claimed structure chunks.
            .filter(chunk -> !location.structurePieceByChunk().containsKey(chunk))
            // Outermost first, then the connectivity search only until one passes: the same chunk as searching every
            // candidate and taking the outermost (the order is total), without a full search for each candidate.
            .sorted(
                Comparator.<ChunkPos>comparingInt(chunk -> chebyshev(chunk, centerChunk))
                    .thenComparingInt(chunk -> manhattan(chunk, centerChunk))
                    .thenComparingLong(chunk -> location.chunkClaimTicks().getOrDefault(chunk, 0L))
                    .thenComparingInt(chunk -> chunk.x)
                    .thenComparingInt(chunk -> chunk.z)
                    .reversed()
            )
            .filter(chunk -> HiveLocationClaims.wouldRemainConnectedAfterRelease(location, chunk))
            .findFirst()
            .orElse(null);
    }

    /**
     * The claim tick shared by the founding core; anything later was expansion. Fails closed: old saves with no claim
     * ticks report 0 everywhere, so nothing is shaved.
     */
    private static long foundingClaimTick(HiveLocation location) {
        var earliest = Long.MAX_VALUE;
        for (var chunk : location.claimedChunks()) {
            earliest = Math.min(earliest, location.chunkClaimTicks().getOrDefault(chunk, 0L));
        }
        return earliest == Long.MAX_VALUE ? 0L : earliest;
    }

    private static int chebyshev(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }

    private static int manhattan(ChunkPos a, ChunkPos b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z);
    }
}
