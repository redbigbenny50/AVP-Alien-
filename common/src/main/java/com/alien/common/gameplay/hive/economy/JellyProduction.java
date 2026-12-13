package com.alien.common.gameplay.hive.economy;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;

/**
 * Per-tick jelly production. Each location adds its queen count to the royal and queen-scourge accumulators and its
 * harbinger count to the harbinger-scourge one; crossing the matching HiveConfig threshold grants one jelly. Grants are
 * capped by {@link #royalJellyCap} and {@link #scourgeJellyCap}; overflow is discarded but still subtracted. Producers
 * are loaded members plus local reserves; persisted unloaded UUIDs are ignored as they can be stale.
 */
public final class JellyProduction {

    /**
     * Each lineage is evaluated once per this many ticks, bucketed by id hash so work spreads across ticks. Safe
     * because production is an accumulator: one evaluation adds this many ticks' worth, so output is the same, just in
     * coarser steps.
     */
    private static final int LINEAGE_BUCKET_TICKS = 20;

    private JellyProduction() {}

    /** Reused snapshot buffer for the per-tick faction scan (server thread only), so the scan allocates nothing. */
    private static final java.util.List<net.minecraft.resources.ResourceLocation> SCAN_SCRATCH =
        new java.util.ArrayList<>();

    public static void scanAndProduce(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var currentTick = server.overworld().getGameTime();

        SCAN_SCRATCH.clear();
        SCAN_SCRATCH.addAll(Alien.MOD.factions().getAllIds());
        for (var factionId : SCAN_SCRATCH) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            if (Math.floorMod(currentTick - factionId.hashCode(), LINEAGE_BUCKET_TICKS) != 0) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: no jelly production
                }
                if (!location.isAlive()) {
                    continue;
                }
                tick(location, config);
            }
        }
    }

    private static void tick(
        HiveLocation location,
        com.alien.common.gameplay.hive.config.HiveConfig config
    ) {
        // A converted hive is a white dwarf: it burns what it has and takes in nothing. Its jelly is whatever the
        // royal and scourge pools merged into at conversion, and that number only ever goes down.
        if (IrradiatedHiveRules.isIrradiated(location)) {
            return;
        }

        var queenCount = countTaggedProducers(location, AlienEntityTypeTags.QUEENS);
        var harbingerCount = countTaggedProducers(location, AlienEntityTypeTags.HARBINGERS);

        if (queenCount > 0) {
            var nextRoyal = location.royalJellyAccumulator() + (long) queenCount * LINEAGE_BUCKET_TICKS;
            var royalThreshold = Math.max(1L, config.royalJellyTicksPerProduction()); // divisor: never 0
            if (nextRoyal >= royalThreshold) {
                grantRoyal(location, (int) (nextRoyal / royalThreshold), royalJellyCap(location));
                nextRoyal %= royalThreshold;
            }
            location.setRoyalJellyAccumulator(nextRoyal);

            var nextQueenScourge = location.queenScourgeAccumulator() + (long) queenCount * LINEAGE_BUCKET_TICKS;
            var queenScourgeThreshold = Math.max(1L, config.scourgeJellyTicksPerQueenProduction());
            if (nextQueenScourge >= queenScourgeThreshold) {
                grantScourge(location, (int) (nextQueenScourge / queenScourgeThreshold), scourgeJellyCap(location));
                nextQueenScourge %= queenScourgeThreshold;
            }
            location.setQueenScourgeAccumulator(nextQueenScourge);
        }

        if (harbingerCount > 0) {
            var nextHarbScourge = location.harbingerScourgeAccumulator() + (long) harbingerCount * LINEAGE_BUCKET_TICKS;
            var harbScourgeThreshold = Math.max(1L, config.scourgeJellyTicksPerHarbingerProduction());
            if (nextHarbScourge >= harbScourgeThreshold) {
                grantScourge(location, (int) (nextHarbScourge / harbScourgeThreshold), scourgeJellyCap(location));
                nextHarbScourge %= harbScourgeThreshold;
            }
            location.setHarbingerScourgeAccumulator(nextHarbScourge);
        }
    }

    private static int countTaggedProducers(
        HiveLocation location,
        net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> tag
    ) {
        var count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(tag)) {
                count += entry.getValue().size();
            }
        }
        count += location.localReserves().getReliableCountMatching(type -> type.is(tag));
        return count;
    }

    /**
     * Territory buys royal jelly capacity, but never below {@code minRoyalJellyCap}: with the raw chunk count alone, a
     * small hive could never bank the 100 jelly to crown a successor.
     */
    public static int royalJellyCap(HiveLocation location) {
        var floor = HiveLocationRegistry.INSTANCE.config().minRoyalJellyCap();
        return Math.max(floor, location.claimedChunks().size());
    }

    /**
     * Scourge gets no floor: nothing in its economy costs more than a couple of units (a harbinger is 1), and it is
     * meant to stay scarce.
     */
    public static int scourgeJellyCap(HiveLocation location) {
        return location.claimedChunks().size();
    }

    private static void grantRoyal(HiveLocation location, int amount, int cap) {
        var newAmount = Math.min(cap, location.royalJelly() + amount);
        location.setRoyalJelly(newAmount);
    }

    private static void grantScourge(HiveLocation location, int amount, int cap) {
        var newAmount = Math.min(cap, location.scourgeJelly() + amount);
        location.setScourgeJelly(newAmount);
    }
}
