package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Per-tick (piggybacking {@code HiveLocationLoadedTickTask}'s 20-tick cadence) resolution for
 * {@link HiveParty.HostHunt} parties. No day/night cycle like {@link SurfacePartyLifecycleTask} — this party runs for a
 * fixed {@code config.hostHuntPartyDurationTicks()} active duration (tracked from {@link HiveParty#dispatchedTick()}) -
 * or, Nov 13, until the hive has no host spot left to fill - then resolves: surviving members are instantly teleported
 * to the nearest known hive vent (the "vents act as fast travel points back to hive" design point) before refunding to
 * reserves and being discarded. Party-specific targeting eligibility (the biomass-hunting THREAT_2 bypass in
 * {@code AlienPredicates#isActiveBiomassHuntingPartyMember}) is cleared alongside membership.
 */
public final class HostHuntPartyLifecycleTask {

    private HostHuntPartyLifecycleTask() {}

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
            if (!(party instanceof HiveParty.HostHunt biomassHunting)) {
                continue;
            }

            var age = currentTick - biomassHunting.dispatchedTick();
            var timeUp = age >= config.hostHuntPartyDurationTicks();

            // Nov 13 - THE HUNT IS OVER WHEN THE LARDER IS FULL. [tester log latest-54] eight spots filled in forty
            // seconds; the party then had four minutes left with nothing it was allowed to take, standing at the
            // surface vent beside a village. Once no spot is free and nobody is still carrying a host in, they go home.
            if (!timeUp && !(age >= FULL_LARDER_GRACE_TICKS && isLarderFullAndNobodyCarrying(serverLevel, location, biomassHunting))) {
                continue;
            }

            resolve(serverLevel, location, biomassHunting, config, timeUp ? "duration elapsed" : "no free host spot left");
            iterator.remove();
        }
    }

    /** A hunt is not ended for a full larder in its first five seconds (it is only sent when a spot is free). */
    private static final long FULL_LARDER_GRACE_TICKS = 100L;

    /**
     * {@return whether this hunt has nothing left to do} No free host spot in the hive, and no member with a host on
     * its back: a carrier still on its way in keeps the party out until it has delivered (or the time runs out).
     */
    private static boolean isLarderFullAndNobodyCarrying(ServerLevel serverLevel, HiveLocation location, HiveParty.HostHunt party) {
        if (HostLarder.freeSpots(serverLevel, location) > 0) {
            return false;
        }

        for (var memberId : party.materializedMembers().keySet()) {
            if (
                serverLevel.getEntity(memberId) instanceof com.alien.common.gameplay.entity.living.alien.Alien member
                    && member.isAlive()
                    && HostCaptureTask.isCarryingHost(member)
            ) {
                return false;
            }
        }

        return true;
    }

    private static void resolve(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveParty.HostHunt party,
        HiveConfig config,
        String why
    ) {
        // Oct 5 audit: one shared return - see PartyReturn for the three bugs the four copies carried.
        PartyReturn.returnHome(serverLevel, location, party, nearestVent(serverLevel, location, config));

        Alien.LOGGER.info("Hive: host hunt party resolved ({}) for location {}", why, location.id());
    }

    /**
     * Host hunts come home through the front door. SURFACE vents only, and no fallback to "any vent" - falling back to
     * an interior duct would send survivors home to a vent buried in the rock that they cannot reach.
     */
    private static BlockPos nearestVent(ServerLevel serverLevel, HiveLocation location, HiveConfig config) {
        var surfaceVents = PartyVentUtil.findSurfaceVents(serverLevel, location);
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
