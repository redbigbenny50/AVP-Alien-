package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.data.AlienAdvancements;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationRemovalReason;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.util.UUID;

/**
 * Full {@link HiveLocation} death: fires {@link AlienAdvancements#KILL_A_HIVE} to nearby players when player-caused,
 * releases every claimed chunk, removes the location from its lineage and the {@link HiveLocationRegistry}, and drops
 * the per-location faction (members keep their lineage). Lineage death is left to
 * {@link LineageDeathHandler#scanAndKill} on the next tick.
 */
public final class LocationDeathHandler {

    private LocationDeathHandler() {}

    /** Player-caused death. Fires the advancement to nearby players. */
    public static void killByPlayer(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        UUID killerId
    ) {
        if (lineage.locationsById().size() == 1 && lineage.locationsById().containsKey(location.id())) {
            lineage.recordLineageKillCredit(killerId);
        }
        kill(level, location, lineage, new HiveLocationRemovalReason.KilledByPlayer(killerId), true);
    }

    /**
     * Natural decay (dormancy or zero chunks). No advancement. A living empress's seat exiles her instead of removing
     * her with it; nukes don't come through here.
     */
    public static void killNaturalDecay(ServerLevel level, HiveLocation location, LineageFactionData lineage) {
        if (com.alien.common.gameplay.hive.empress.EmpressExileService.exile(level, location, lineage, false)) {
            return;
        }
        kill(level, location, lineage, new HiveLocationRemovalReason.NaturalDecay(), false);
    }

    /** Contest loss (lost a same-variant cross-lineage chunk fight to the point of zero territory). */
    public static void killContestLost(ServerLevel level, HiveLocation location, LineageFactionData lineage) {
        kill(level, location, lineage, new HiveLocationRemovalReason.ContestLost(), false);
    }

    /** Admin-triggered. */
    public static void killAdmin(ServerLevel level, HiveLocation location, LineageFactionData lineage, String reason) {
        kill(level, location, lineage, new HiveLocationRemovalReason.AdminRemoved(reason), false);
    }

    private static void kill(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        HiveLocationRemovalReason reason,
        boolean fireAdvancement
    ) {
        // 1. Fire the advancement before releasing chunks, so the territory check still works.
        if (fireAdvancement) {
            fireKillAHiveAdvancement(level, location);
        }

        // 2. Release every claimed chunk and reset local indexes (LocationRemovalHelper handles the BLib release).
        LocationRemovalHelper.remove(level, location, lineage, reason);
        com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask.forgetLocation(location);

        // 3. Drop the per-location faction; its members stay in the parent lineage.
        Alien.MOD.factions().remove(location.id().value());

        Alien.LOGGER.info(
            "Hive: location {} death complete (reason={}); lineage {} now has {} location(s)",
            location.id(),
            reason.typeKind(),
            location.lineageFactionId(),
            lineage.locationsById().size()
        );
    }

    private static void fireKillAHiveAdvancement(ServerLevel level, HiveLocation location) {
        var radius = HiveLocationRegistry.INSTANCE.config().bossBarDisplayRadiusBlocks();
        var radiusSqr = (double) radius * radius;
        var centerChunks = location.claimedChunks();

        for (var player : level.players()) {
            if (!(player instanceof ServerPlayer serverPlayer)) {
                continue;
            }
            // Eligible if inside the location's claimed chunks or within the boss bar radius of its centre.
            var inChunk = centerChunks.contains(new ChunkPos(serverPlayer.blockPosition()));
            var inRadius = serverPlayer.blockPosition().distSqr(location.centerPos()) <= radiusSqr;
            if (inChunk || inRadius) {
                AlienAdvancements.KILL_A_HIVE.grant(serverPlayer);
            }
        }
    }
}
