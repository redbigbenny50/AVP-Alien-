package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.VariantFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * The empress refilling a dying hive's firewall fund from a healthy sibling's, so it can crown again. Reallocation, not
 * immunity: the donor's fund is spent and must re-accrue. Bounded by {@code empressRescuesPerHive} per hive and a
 * network-wide {@code empressRescueBudget}. The second rescue into a hive reveals her position.
 */
public final class EmpressRescueService {

    private EmpressRescueService() {}

    /**
     * Try to refill {@code location}'s spent firewall fund from a sibling in her network.
     *
     * @return true if a transfer happened, in which case the caller should let the crowning proceed.
     */
    public static boolean tryRescue(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        HiveConfig config
    ) {
        if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.forbidsApexEconomy(level)) {
            return false; // End-style: no rescue transfers - End banks are the player's hand-fed property
        }
        var empressId = lineage.empressId();
        if (empressId == null || location.isExiled()) {
            return false;
        }
        // A hive lost in a war between two empires is a loss; refilling its fund would undo what the war achieved.
        if (com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.isExcludedFromQueenReplacement(location)) {
            Alien.LOGGER.info(
                "Empress rescue refused for {} — {}; the hive is written off as a loss.",
                location.id(),
                location.hasLostAWar() ? "it was beaten in a war" : "it is at war"
            );
            return false;
        }
        if (location.empressRescuesReceived() >= config.empressRescuesPerHive()) {
            // Out of rescues for this hive. She writes it off; it dies like any other hive.
            return false;
        }

        var variantData = variantDataFor(lineage);
        if (
            variantData == null
                || variantData.empressRescuesSpent(empressId) >= config.empressRescueBudget()
        ) {
            return false;
        }

        var donor = findDonor(empressId, location);
        if (donor == null) {
            return false;
        }

        // The transfer: the donor surrenders its refilled fund and starts accruing again.
        donor.setFirewallFundAvailable(false);
        donor.setFirewallStableAccruedTicks(0L);
        location.setFirewallFundAvailable(true);
        location.setFirewallStableAccruedTicks(0L);

        location.setEmpressRescuesReceived(location.empressRescuesReceived() + 1);
        variantData.recordEmpressRescue(empressId);
        lineage.markDirty();

        Alien.LOGGER.info(
            "Hive: empress {} rescued {} from {} - rescue {}/{} for that hive, {}/{} network-wide",
            empressId,
            location.id(),
            donor.id(),
            location.empressRescuesReceived(),
            config.empressRescuesPerHive(),
            variantData.empressRescuesSpent(empressId),
            config.empressRescueBudget()
        );

        if (location.empressRescuesReceived() >= 2) {
            reveal(level, location, lineage, empressId);
        }

        return true;
    }

    /** A sibling hive in her network with a refilled fund to give. Never the receiver, a remnant, or her own seat. */
    private static @Nullable HiveLocation findDonor(UUID empressId, HiveLocation receiver) {
        HiveLocation best = null;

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
                if (
                    candidate == receiver
                        || !candidate.isAlive()
                        || candidate.isExiled()
                        || !candidate.firewallFundAvailable()
                        || empressId.equals(candidate.founderId())
                ) {
                    continue;
                }
                // Prefer the healthiest donor, so the network sheds its safety net where it hurts least.
                if (best == null || candidate.biomass() > best.biomass()) {
                    best = candidate;
                }
            }
        }

        return best;
    }

    /**
     * The self-reveal: every online player the hive holds a grudge against (kill attribution on the lineage, or a
     * hive's grudge target) is told where the help is coming from. She does not relocate; the flag drives her dig-in
     * response.
     */
    private static void reveal(ServerLevel level, HiveLocation location, LineageFactionData lineage, UUID empressId) {
        if (lineage.empressRevealed()) {
            return;
        }
        lineage.setEmpressRevealed(true);

        var seat = seatOf(empressId);
        if (seat == null) {
            return;
        }
        var pos = seat.centerPos();

        var message = Component.literal(
            "You notice scouts feeding the hive from " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()
        );

        var grudgeHolders = new java.util.HashSet<UUID>(lineage.killAttributionByPlayer().keySet());
        if (location.grudgePlayerId() != null) {
            grudgeHolders.add(location.grudgePlayerId());
        }
        for (var sister : lineage.locationsById().values()) {
            if (sister.grudgePlayerId() != null) {
                grudgeHolders.add(sister.grudgePlayerId());
            }
        }
        var players = level.getServer().getPlayerList();
        for (var playerId : grudgeHolders) {
            var player = players.getPlayer(playerId);
            if (player != null) {
                player.sendSystemMessage(message);
            }
        }

        Alien.LOGGER.info("Hive: empress {} REVEALED at {} by a second rescue of {}", empressId, pos, location.id());

        // She calls everything in: like the rescue, the levy only moves strength, leaving the network thinner.
        EmpressLastStand.fortify(level, seat, empressId);
    }

    private static @Nullable HiveLocation seatOf(UUID empressId) {
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            for (var candidate : lineage.locationsById().values()) {
                if (empressId.equals(candidate.founderId())) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static @Nullable VariantFactionData variantDataFor(LineageFactionData lineage) {
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            var faction = Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof VariantFactionData variantData
                    && variantData.variant() == lineage.variant()
            ) {
                return variantData;
            }
        }
        return null;
    }
}
