package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.world.entity.EntityType;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The empress's answer to being found: she levies her whole network to fill her own hive to its ceiling. She can only
 * move strength, not create it, so every donor is left thinner. Taken from all donors, round-robin, each keeping
 * {@code DONOR_FLOOR} members.
 */
public final class EmpressLastStand {

    private EmpressLastStand() {}

    /** Members every donor keeps, so a levy thins the network rather than collapsing it. */
    private static final int DONOR_FLOOR = 40;

    /**
     * Fills her seat's caste banks to their empress-scaled per-caste caps (the same figures {@code HiveBalanceTask}
     * enforces) by drawing the same castes from every other hive she holds.
     *
     * @return how many members were moved, for logging by the caller.
     */
    public static int fortify(net.minecraft.server.level.ServerLevel seatLevel, HiveLocation seat, UUID empressId) {
        if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.forbidsApexEconomy(seatLevel)) {
            // End-style: End banks are the player's hand-fed property, so no levy.
            return 0;
        }
        var donors = donorsFor(empressId, seat);
        if (donors.isEmpty()) {
            return 0;
        }

        var moved = 0;

        for (var purchase : com.alien.common.registry.HiveUnitPurchaseRegistry.all()) {
            var type = purchase.outputEntity();
            var cap = casteCap(purchase, seat);
            if (cap <= 0) {
                continue;
            }

            var shortfall = cap - CastePopulation.countEntity(seat, type);
            if (shortfall <= 0) {
                continue;
            }

            moved += levy(donors, seat, type, shortfall);
        }

        Alien.LOGGER.info(
            "Hive: empress {} LEVIES her network - {} members drawn from {} hives to fill the caste banks at {}",
            empressId,
            moved,
            donors.size(),
            seat.id()
        );

        return moved;
    }

    /**
     * Moves up to {@code shortfall} of one caste into the seat, round-robin across donors so no one hive is stripped.
     * Each donor keeps {@code DONOR_FLOOR} members.
     */
    private static int levy(List<HiveLocation> donors, HiveLocation seat, EntityType<?> type, int shortfall) {
        var moved = 0;
        var progress = true;

        while (moved < shortfall && progress) {
            progress = false;

            for (var donor : donors) {
                if (moved >= shortfall) {
                    break;
                }
                if (
                    donor.localReserves().getCount(type) <= 0
                        || CastePopulation.totalTrackedPopulation(donor) <= DONOR_FLOOR
                ) {
                    continue;
                }

                if (donor.localReserves().consume(type, 1) == 0) {
                    continue;
                }

                seat.localReserves().underlying().add(type, 1);
                moved++;
                progress = true;
            }
        }

        return moved;
    }

    /** That caste's per-location ceiling at her seat, empress-scaled. 0 when the caste has no such cap. */
    private static int casteCap(com.alien.common.gameplay.hive.economy.HiveUnitPurchase purchase, HiveLocation seat) {
        for (var condition : purchase.conditions()) {
            if (condition instanceof com.alien.common.gameplay.hive.economy.HiveUnitPurchaseCondition.MaxEntityCountInLocation max) {
                return EmpressCaps.scale(seat, max.value());
            }
        }
        return 0;
    }

    /** The caste this donor has most of, so a levy takes its surplus rather than its last specialist. */
    private static EntityType<?> richestReserveType(HiveLocation donor) {
        EntityType<?> best = null;
        var bestCount = 0;

        for (var type : donor.localReserves().getAvailableEntityTypes()) {
            var count = donor.localReserves().getCount(type);
            if (count > bestCount) {
                best = type;
                bestCount = count;
            }
        }

        return best;
    }

    /** Every hive she holds except the seat itself, and never a written-off remnant. */
    private static List<HiveLocation> donorsFor(UUID empressId, HiveLocation seat) {
        var donors = new ArrayList<HiveLocation>();

        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            if (!empressId.equals(lineage.empressId())) {
                continue;
            }

            for (var candidate : lineage.locationsById().values()) {
                if (candidate != seat && candidate.isAlive() && !candidate.isExiled()) {
                    donors.add(candidate);
                }
            }
        }

        return donors;
    }
}
