package com.alien.common.gameplay.hive.faction;

import com.alien.Alien;
import com.alien.common.gameplay.hive.growth.ContestResolutionTask;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.lifecycle.FirewallStabilityTask;
import com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Periodic sanity pass over lineage factions, every {@code lineageScanIntervalTicks} (default 5 minutes). Evicts
 * members whose variant doesn't match their lineage's, then runs rescue campaigns, queenless maturation, firewall fund
 * tracking and contest resolution.
 */
public final class LineageInvariantTask {

    private LineageInvariantTask() {}

    public static void scanAll() {
        scanVariantInvariants();
    }

    /**
     * Slow-cadence scan, called from {@link com.alien.common.gameplay.hive.location.HiveLocationRegistry#tick} every
     * {@code lineageScanIntervalTicks}. Per-tick death checks run separately from {@code HiveLocationRegistry.tick}.
     */
    public static void scanAllWithLifecycle(MinecraftServer server) {
        // 1. Evict variant-mismatched members.
        scanVariantInvariants();

        // 1b. Rescue campaigns before maturation, so a resolved campaign no longer blocks the firewall crowning this
        // scan.
        com.alien.common.gameplay.hive.party.RescueCampaignTask.scanAll(server);

        // 2. Queenless lineages advance their leader through the queen-track growth stages.
        QueenlessMaturationTask.scanAll(server);

        // 2b. Firewall fund tracking: spent replacement funds accrue stability toward refill. After maturation so a
        // queen
        // crowned this scan starts fresh next cycle.
        FirewallStabilityTask.scanAll(server);

        // 3. Contested chunk resolution.
        ContestResolutionTask.scanAll(server);
    }

    private static void scanVariantInvariants() {
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            scanLineage(faction.membership(), lineage);
        }
    }

    private static void scanLineage(
        com.blib.api.common.faction.v1.FactionMembership membership,
        LineageFactionData lineage
    ) {
        var lineageVariant = lineage.variant();
        var mismatchedUuids = new HashSet<UUID>();
        var removedReserveEntries = 0;

        for (var location : new ArrayList<>(lineage.locationsById().values())) {
            for (var entry : location.loadedMembersByType().entrySet()) {
                if (FactionVariantPolicy.variantMatches(entry.getKey(), lineageVariant)) {
                    continue;
                }
                mismatchedUuids.addAll(entry.getValue());
            }
            removedReserveEntries += location.localReserves().removeVariantMismatches(lineageVariant);
        }

        if (removedReserveEntries > 0) {
            lineage.markDirty();
            Alien.LOGGER.info(
                "Hive: LineageInvariantTask removed {} variant-mismatched reserve entries from lineage variant={}",
                removedReserveEntries,
                lineageVariant
            );
        }

        if (mismatchedUuids.isEmpty()) {
            return;
        }

        evictAll(membership, mismatchedUuids, lineage);
    }

    private static void evictAll(
        com.blib.api.common.faction.v1.FactionMembership membership,
        Set<UUID> uuids,
        LineageFactionData lineage
    ) {
        // Snapshot: removeMember fires onMemberRemoved, which mutates loadedMembersByType.
        var snapshot = new ArrayList<>(uuids);
        for (var uuid : snapshot) {
            membership.removeMember(FactionMember.entity(uuid));
        }

        Alien.LOGGER.info(
            "Hive: LineageInvariantTask evicted {} variant-mismatched member(s) from lineage variant={}",
            snapshot.size(),
            lineage.variant()
        );
    }
}
