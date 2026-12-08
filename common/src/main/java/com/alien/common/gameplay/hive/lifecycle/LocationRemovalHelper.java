package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationRemovalReason;
import com.alien.common.gameplay.level.saveddata.HiveRuinsData;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;

/**
 * Minimal primitive to remove a {@link HiveLocation}: releases every claimed chunk (BLib territory and the registry
 * index), sets its {@code removalReason} and unregisters it from the lineage and the registry. Only for callers that
 * already handled reserves and members (e.g. {@code MigrationDispatch}); for a death use {@link LocationDeathHandler},
 * which adds the membership and advancement handling.
 */
public final class LocationRemovalHelper {

    private LocationRemovalHelper() {}

    public static void remove(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        HiveLocationRemovalReason reason
    ) {
        // A removed location leaves its rooms standing. Hand every built chunk plus its slab band to the ruins index
        // before the registry forgets them, so the natural-spawn deny keeps covering the derelict hive.
        var ruins = HiveRuinsData.getOrCreate(level);
        var builtChunks = new HashSet<>(location.structureRoleByChunk().keySet());
        builtChunks.addAll(location.structurePieceByChunk().keySet());
        for (var chunk : builtChunks) {
            ruins.recordBuiltChunk(chunk, location.hiveFloorY(), location.hiveCeilingY());
        }
        if (!builtChunks.isEmpty()) {
            Alien.LOGGER.info(
                "Hive: location {} left {} built chunk(s) as a ruin (band Y {}..{}); natural spawning stays denied there.",
                location.id(),
                builtChunks.size(),
                location.hiveFloorY(),
                location.hiveCeilingY()
            );
        }

        // Snapshot the claimed chunks before iterating - release() mutates the set.
        var chunksToRelease = new HashSet<>(location.claimedChunks());
        for (var chunk : chunksToRelease) {
            HiveLocationClaims.release(level, location, chunk, true);
        }

        location.setRemovalReason(reason);
        HiveLocationRegistry.INSTANCE.unregister(location.id());
        lineage.removeLocation(location.id());

        // Delete the per-location BLib faction too, or it lingers in the FactionBrowser with no backing data.
        var locationFactionId = location.id().value();
        if (Alien.MOD.factions().exists(locationFactionId)) {
            Alien.MOD.factions().remove(locationFactionId);
        }

        Alien.LOGGER.info(
            "Hive: removed location {} (lineage {}); reason={}",
            location.id(),
            location.lineageFactionId(),
            reason.typeKind()
        );
    }
}
