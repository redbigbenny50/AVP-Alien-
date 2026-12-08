package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Which lineages belong to an empress's corridor network: hives chained through connected territory from her seat, so a
 * player can cut her off by taking a hive in the middle. Membership is {@code lineage.empressId()}, which also makes
 * them allies in {@code AlienTerritoryWarSystem.shareEmpressAuthority}. A reconcile like {@link EmpressInfluenceSync}:
 * reachability is recomputed every sweep, so a cut corridor drops the far lineages on the next pass.
 */
public final class EmpressNetworkSync {

    private EmpressNetworkSync() {}

    /**
     * Two locations are corridor-linked when their claimed territory comes within this many chunks. Compared on claim
     * bounding boxes (four integer comparisons) rather than exact set adjacency.
     */
    private static final int CORRIDOR_GAP_CHUNKS = 8;

    /** Reconcile every empress network in the world. */
    public static void syncAll(MinecraftServer server) {
        var lineages = collectLineages();
        if (lineages.isEmpty()) {
            return;
        }

        // Her seat is the location she is founder of (the ritual repoints founderId at her), so the walk starts from
        // her origin rather than wherever the network reaches today.
        var seats = new HashMap<UUID, HiveLocation>();
        for (var lineage : lineages) {
            var empressId = lineage.empressId();
            if (empressId == null) {
                continue;
            }
            for (var location : lineage.locationsById().values()) {
                if (empressId.equals(location.founderId()) && location.isAlive() && !location.isExiled()) {
                    seats.putIfAbsent(empressId, location);
                }
            }
        }

        for (var seat : seats.entrySet()) {
            reconcileNetwork(server, lineages, seat.getKey(), seat.getValue());
        }

        pruneRescueBudgets(lineages);
    }

    /**
     * Drops rescue-budget entries for empresses nobody answers to any more. Done on the reconcile so any route that
     * clears an empressId is covered.
     */
    private static void pruneRescueBudgets(List<LineageFactionData> lineages) {
        var inUse = new HashSet<UUID>();
        for (var lineage : lineages) {
            var empressId = lineage.empressId();
            if (empressId != null) {
                inUse.add(empressId);
            }
        }

        for (var factionId : Alien.MOD.factions().getAllIds()) {
            var faction = Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.VariantFactionData variantData
            ) {
                variantData.pruneEmpressRescues(inUse);
            }
        }
    }

    private static void reconcileNetwork(
        MinecraftServer server,
        List<LineageFactionData> lineages,
        UUID empressId,
        HiveLocation seat
    ) {
        var dimension = seat.dimension();
        var reachable = walkCorridor(lineages, seat, dimension);

        for (var lineage : lineages) {
            if (!dimension.equals(lineage.dimension())) {
                continue;
            }

            var joined = false;
            for (var location : lineage.locationsById().values()) {
                if (reachable.contains(location)) {
                    joined = true;
                    break;
                }
            }

            var current = lineage.empressId();

            if (joined) {
                // A lineage answering a different empress is left alone: whoever reached it first keeps it.
                if (current == null) {
                    lineage.setEmpressId(empressId);
                    announceAdoption(server, lineage);
                    Alien.LOGGER.info("Hive: lineage {} joined the empress network of {}", lineage.factionId(), empressId);
                }
            } else if (empressId.equals(current)) {
                // The corridor was cut, or the claims that carried it are gone.
                lineage.setEmpressId(null);
                lineage.setPendingEmpressSeatId(null);
                announceSeverance(server, lineage);
                Alien.LOGGER.info("Hive: lineage {} severed from the empress network of {}", lineage.factionId(), empressId);
            }
        }
    }

    /**
     * Announces that a lineage (every hive it holds) was taken into the network. Announced at the adopted hives, never
     * at her seat: her position is meant to be found only through the second-rescue reveal. Fires only on a lineage
     * that had no empress.
     */
    private static void announceAdoption(MinecraftServer server, LineageFactionData lineage) {
        var level = server.getLevel(lineage.dimension());
        if (level == null) {
            return;
        }
        for (var location : lineage.locationsById().values()) {
            if (!location.isAlive() || location.isExiled()) {
                continue;
            }
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                .announceAdoptedHive(level, location.centerPos());
        }
    }

    /** The corridor to this lineage has been cut. Announced at the lineage's own hives, never at her seat. */
    private static void announceSeverance(MinecraftServer server, LineageFactionData lineage) {
        var level = server.getLevel(lineage.dimension());
        if (level == null) {
            return;
        }
        for (var location : lineage.locationsById().values()) {
            if (!location.isAlive() || location.isExiled()) {
                continue;
            }
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                .announceCorridorSevered(level, location.centerPos());
        }
    }

    /** Breadth-first over corridor links, starting at her seat. */
    private static Set<HiveLocation> walkCorridor(
        List<LineageFactionData> lineages,
        HiveLocation seat,
        ResourceKey<Level> dimension
    ) {
        // Hoisted: resolving her variant inside the loop made this quadratic in lineages.
        var variant = seatVariant(lineages, seat);

        var candidates = new ArrayList<HiveLocation>();
        for (var lineage : lineages) {
            if (!dimension.equals(lineage.dimension()) || lineage.variant() != variant) {
                continue;
            }
            for (var location : lineage.locationsById().values()) {
                // A remnant is written off and cannot carry a corridor through itself.
                if (location.isAlive() && !location.isExiled() && !location.claimedChunks().isEmpty()) {
                    candidates.add(location);
                }
            }
        }

        var boxes = new HashMap<HiveLocation, int[]>();
        for (var candidate : candidates) {
            boxes.put(candidate, claimBox(candidate));
        }

        var reached = new HashSet<HiveLocation>();
        var queue = new ArrayDeque<HiveLocation>();
        reached.add(seat);
        queue.add(seat);

        while (!queue.isEmpty()) {
            var from = queue.poll();
            var fromBox = boxes.get(from);
            if (fromBox == null) {
                continue;
            }

            for (var candidate : candidates) {
                if (reached.contains(candidate)) {
                    continue;
                }
                if (linked(fromBox, boxes.get(candidate))) {
                    reached.add(candidate);
                    queue.add(candidate);
                }
            }
        }

        return reached;
    }

    private static com.alien.common.model.alien.variant.AlienVariant seatVariant(
        List<LineageFactionData> lineages,
        HiveLocation seat
    ) {
        for (var lineage : lineages) {
            if (lineage.locationsById().containsValue(seat)) {
                return lineage.variant();
            }
        }
        return null;
    }

    /** {minX, minZ, maxX, maxZ} over claimed chunks. */
    private static int[] claimBox(HiveLocation location) {
        var minX = Integer.MAX_VALUE;
        var minZ = Integer.MAX_VALUE;
        var maxX = Integer.MIN_VALUE;
        var maxZ = Integer.MIN_VALUE;

        for (var chunk : location.claimedChunks()) {
            minX = Math.min(minX, chunk.x);
            minZ = Math.min(minZ, chunk.z);
            maxX = Math.max(maxX, chunk.x);
            maxZ = Math.max(maxZ, chunk.z);
        }

        return new int[] { minX, minZ, maxX, maxZ };
    }

    /** Boxes within CORRIDOR_GAP_CHUNKS on both axes. */
    private static boolean linked(int[] a, int[] b) {
        if (a == null || b == null) {
            return false;
        }
        var gapX = Math.max(0, Math.max(a[0] - b[2], b[0] - a[2]));
        var gapZ = Math.max(0, Math.max(a[1] - b[3], b[1] - a[3]));

        return gapX <= CORRIDOR_GAP_CHUNKS && gapZ <= CORRIDOR_GAP_CHUNKS;
    }

    private static List<LineageFactionData> collectLineages() {
        var out = new ArrayList<LineageFactionData>();
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction != null && faction.data() instanceof LineageFactionData lineage && lineage.isAlive()) {
                out.add(lineage);
            }
        }
        return out;
    }
}
