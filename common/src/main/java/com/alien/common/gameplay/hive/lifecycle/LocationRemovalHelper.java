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

        // A cleared hive's resin ground gets a brief reprieve from this lineage's spread. A migrated hive left on its
        // own, so it gets none.
        if (!(reason instanceof HiveLocationRemovalReason.Migrated)) {
            lineage.recordClearedChunks(
                location.decoratedChunks(),
                level.getGameTime() + com.alien.common.gameplay.hive.growth.AbstractSpreadAttempt.CLEARED_HIVE_REPRIEVE_TICKS
            );
        }

        location.setRemovalReason(reason);
        HiveLocationRegistry.INSTANCE.unregister(location.id());
        lineage.removeLocation(location.id());

        // An empress on her way here by succession convoy is held as this location's saved tag. Hand it to the
        // nearest live hive of the lineage, or she was lost with the location and the crown pointed at nobody.
        if (location.pendingEmpressTag() != null) {
            com.alien.common.gameplay.hive.location.HiveLocation heir = null;
            var best = Double.MAX_VALUE;
            for (var other : lineage.locationsById().values()) {
                if (
                    other == location || !other.isAlive() || other.pendingEmpressTag() != null
                        || !other.dimension().equals(location.dimension())
                ) {
                    continue;
                }
                var distance = other.centerPos().distSqr(location.centerPos());
                if (distance < best) {
                    best = distance;
                    heir = other;
                }
            }
            if (heir != null) {
                heir.setPendingEmpressTag(location.pendingEmpressTag());
                location.setPendingEmpressTag(null);
                Alien.LOGGER.info("Hive: the empress bound for {} is now bound for {}", location.id(), heir.id());
            } else {
                Alien.LOGGER.warn("Hive: the empress bound for {} has no live hive of her lineage left to go to", location.id());
            }
        }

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
