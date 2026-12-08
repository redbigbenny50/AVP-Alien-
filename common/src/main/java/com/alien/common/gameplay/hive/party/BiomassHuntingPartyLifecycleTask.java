package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Resolves {@link HiveParty.BiomassHunting} parties on {@code HiveLocationLoadedTickTask}'s 20-tick cadence. After a
 * fixed {@code config.biomassHuntingPartyDurationTicks()} from {@link HiveParty#dispatchedTick()}, survivors are
 * teleported to the nearest party vent, refunded to reserves and discarded, and their party targeting eligibility
 * ({@code AlienPredicates#isActiveBiomassHuntingPartyMember}) is cleared.
 */
public final class BiomassHuntingPartyLifecycleTask {

    private BiomassHuntingPartyLifecycleTask() {}

    public static void run(MinecraftServer server, HiveLocation location, HiveConfig config) {
        if (location.parties().isEmpty()) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        var currentTick = serverLevel.getGameTime();

        var iterator = location.parties().iterator();
        while (iterator.hasNext()) {
            var party = iterator.next();
            if (!(party instanceof HiveParty.BiomassHunting biomassHunting)) {
                continue;
            }

            if (currentTick - biomassHunting.dispatchedTick() < config.biomassHuntingPartyDurationTicks()) {
                continue;
            }

            resolve(serverLevel, location, biomassHunting, config);
            iterator.remove();
        }
    }

    private static void resolve(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveParty.BiomassHunting party,
        HiveConfig config
    ) {
        // One shared return path; see PartyReturn.
        PartyReturn.returnHome(serverLevel, location, party, nearestVent(serverLevel, location, config));

        Alien.LOGGER.info("Hive: biomass hunting party resolved (duration elapsed) for location {}", location.id());
    }

    private static BlockPos nearestVent(ServerLevel serverLevel, HiveLocation location, HiveConfig config) {
        // Home is any door onto the world (surface or frontier vent). No fallback to interior ducts: survivors can't
        // walk home to a vent buried in rock.
        var surfaceVents = PartyVentUtil.findPartyVents(serverLevel, location);
        if (!surfaceVents.isEmpty()) {
            return closestTo(surfaceVents, location.centerPos());
        }
        return null;
    }

    private static BlockPos closestTo(java.util.List<BlockPos> candidates, BlockPos reference) {
        BlockPos closest = null;
        var closestDistSqr = Double.MAX_VALUE;
        for (var candidate : candidates) {
            var distSqr = candidate.distSqr(reference);
            if (distSqr < closestDistSqr) {
                closestDistSqr = distSqr;
                closest = candidate;
            }
        }
        return closest;
    }
}
