package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;

/**
 * Refills a location's spent royal-replacement firewall fund. Runs on the slow scan from
 * {@link com.alien.common.gameplay.hive.faction.LineageInvariantTask}. Accrues stable time only while the hive has an
 * active ovipositor, royal jelly at {@code firewallJellyFloor}, a positive biomass income and room to grow; otherwise
 * accrual pauses without resetting. Reaching {@code firewallCooldownTicks} refills the fund. Income is the hive's
 * earning rate, not its balance: a hive at its biomass cap, or one spending its income on brood, is still earning.
 */
public final class FirewallStabilityTask {

    private FirewallStabilityTask() {}

    public static void scanAll(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();

        for (var factionId : new ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }

            var serverLevel = server.getLevel(lineage.dimension());
            if (serverLevel == null) {
                continue;
            }

            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: no firewall economy - queen succession is the regent rule instead
                }
                if (!location.isAlive() || location.firewallFundAvailable()) {
                    continue;
                }
                evaluate(serverLevel, location, lineage, config);
            }
        }
    }

    private static void evaluate(
        ServerLevel serverLevel,
        HiveLocation location,
        LineageFactionData lineage,
        com.alien.common.gameplay.hive.config.HiveConfig config
    ) {
        var currentTick = serverLevel.getGameTime();

        if (location.firewallBiomassSampleTick() == Long.MIN_VALUE) {
            // First observation since the fund was spent (or the location loaded): set the baseline only.
            location.setFirewallBiomassSampleTick(currentTick);
            location.setFirewallBiomassSampleValue(location.biomass());
            return;
        }

        var elapsed = currentTick - location.firewallBiomassSampleTick();
        // The earning rate, not the balance delta: the balance stays flat at the cap and falls while income is spent.
        var biomassIncomeOk = com.alien.common.gameplay.hive.growth.BiomassIncome.loadedPerSecond(location, lineage, config) > 0.0D;

        // Resample for the next interval regardless of outcome.
        location.setFirewallBiomassSampleTick(currentTick);
        location.setFirewallBiomassSampleValue(location.biomass());

        var hasEggs = hasActiveOvipositor(serverLevel, location);
        var jellyOk = location.royalJelly() >= config.firewallJellyFloor();
        var populationRoomOk = CastePopulation.totalTrackedPopulation(location) < config.populationPerChunk() * location.claimedChunks()
            .size();

        if (!(hasEggs && jellyOk && biomassIncomeOk && populationRoomOk)) {
            // Unstable: pause. Accrued progress is kept.
            return;
        }

        var accrued = location.firewallStableAccruedTicks() + elapsed;

        if (accrued >= config.firewallCooldownTicks()) {
            location.setFirewallFundAvailable(true);
            location.setFirewallStableAccruedTicks(0L);
            location.setFirewallBiomassSampleTick(Long.MIN_VALUE);
            location.setFirewallBiomassSampleValue(0);
            Alien.LOGGER.info(
                "Hive: firewall fund refilled for location {} after {} stable ticks",
                location.id(),
                accrued
            );
            return;
        }

        location.setFirewallStableAccruedTicks(accrued);
    }

    /** True if a live, loaded queen belonging to this location currently has an active ovipositor. */
    private static boolean hasActiveOvipositor(ServerLevel serverLevel, HiveLocation location) {
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                var entity = serverLevel.getEntity(uuid);
                if (entity instanceof Queen queen && queen.isAlive() && queen.hasOvipositor()) {
                    return true;
                }
            }
        }
        return false;
    }
}
