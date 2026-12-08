package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;

/**
 * Central biomass math: pure functions over {@link HiveLocation}, {@link LineageFactionData} and {@link HiveConfig}.
 * {@link #unloadedPerSecond} is the abstract income used by {@link CatchUpEngine}, {@link #loadedPerSecond} the
 * per-tick loaded income, {@link #claimCost} the cost of the next chunk, and {@link #biomassCap} the accumulation
 * ceiling.
 */
public final class BiomassIncome {

    private BiomassIncome() {}

    public static double unloadedPerSecond(HiveLocation location, LineageFactionData lineage, HiveConfig config) {
        // A flat floor plus the per-chunk rate: the floor makes a new hive viable, while the per-chunk part still
        // rewards holding ground without making huge hives earn more unwatched than watched.
        var base = config.unloadedBiomassFlatPerSec()
            + config.baseUnloadedBiomassPerChunkPerSec() * location.claimedChunks().size();
        var bonus = lineage.empressId() != null ? config.unloadedEmpressBonusPerSec() : 0.0;
        return base + bonus;
    }

    /**
     * Snapshot of the per-tick loaded income: loaded xenomorphs and ovomorphs in the claimed chunks (from
     * {@link HiveLocation#loadedMembersByType()}) plus the empress bonus when she is loaded here. Per-kill and
     * per-resin income are added by separate hooks.
     */
    public static double loadedPerSecond(HiveLocation location, LineageFactionData lineage, HiveConfig config) {
        var loadedXenoCount = 0;
        var ovomorphCount = 0;
        var empressPresent = false;
        var empressId = lineage.empressId();

        for (var entry : location.loadedMembersByType().entrySet()) {
            var size = entry.getValue().size();
            if (entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                loadedXenoCount += size;
            }
            if (entry.getKey().is(AlienEntityTypeTags.OVOMORPHS)) {
                ovomorphCount += size;
            }
            if (empressId != null && !empressPresent && entry.getValue().contains(empressId)) {
                empressPresent = true;
            }
        }

        var income = config.loadedBiomassPerLoadedXenomorphPerSec() * loadedXenoCount
            + config.loadedBiomassPerOvomorphPerSec() * ovomorphCount
            + config.loadedBiomassIdleBonusPerSec();

        if (empressPresent) {
            income += config.loadedBiomassEmpressPresentBonusPerSec();
        }

        return income;
    }

    /**
     * Cost in biomass to claim the next chunk, growing linearly with current size and rounded up:
     * {@code cost = baseChunkCost * (1 + claimedChunks * growthFactor)}.
     */
    public static int claimCost(HiveLocation location, HiveConfig config) {
        var baseCost = config.baseChunkCost();
        var growth = config.growthFactor();
        return (int) Math.ceil(baseCost * (1.0 + location.claimedChunks().size() * growth));
    }

    /**
     * The cap while the hive is unloaded: a founding hive banks up to the normal cap instead of stopping at its
     * founding target, and when it loads the queen commits her ovipositor from that pool and the rest goes into
     * building. The founding target still applies while loaded.
     *
     * @param location the hive
     * @param config   the hive config
     * @return the biomass ceiling for unloaded income
     */
    public static int unloadedBiomassCap(HiveLocation location, HiveConfig config) {
        return Math.max(claimCost(location, config) * config.biomassAccumulationCapMultiplier(), foundingBiomassTarget(config));
    }

    /**
     * Adds income up to a ceiling without ever lowering what the hive already holds, so a founding hive that banked
     * past its loaded target while unloaded keeps it.
     *
     * @param location the hive
     * @param amount   the income
     * @param cap      the ceiling for this income
     */
    public static void addUpToCap(HiveLocation location, int amount, int cap) {
        if (amount <= 0 || location.biomass() >= cap) {
            return;
        }

        location.setBiomass(Math.min(cap, location.biomass() + amount));
    }

    public static int biomassCap(HiveLocation location, HiveConfig config) {
        // Founding mode: until her egg sack is established, a queen-founded hive's cap is pinned to the founding target
        // so she has a clear "tank full" point and commits it all at once. Queenless hives use the normal formula.
        if (location.founderId() != null && !location.reproductiveEstablished()) {
            return foundingBiomassTarget(config);
        }
        return claimCost(location, config) * config.biomassAccumulationCapMultiplier();
    }

    /**
     * Total biomass a founding queen must accumulate before she commits: the resin-floor stamp cost plus the ovipositor
     * cost, both {@code ovipositorCreationBiomassCost} (so 2x, 200 by default). Spent all at once.
     */
    public static int foundingBiomassTarget(HiveConfig config) {
        return config.ovipositorCreationBiomassCost() * 2;
    }
}
