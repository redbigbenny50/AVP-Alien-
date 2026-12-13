package com.alien.common.gameplay.hive.tick;

import com.alien.Alien;
import com.alien.common.gameplay.hive.dimension.EndStyleHiveRules;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.lifecycle.LocationDeathHandler;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.gameplay.hive.vent.VentPlacement;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * The End-style hive's own tick, run from {@code HiveLocationLoadedTickTask}'s End branch after defense and vent
 * banking, instead of the normal autonomy systems. Makes every loaded member persistent; keeps up to
 * {@link EndStyleHiveRules#ACTIVE_WORKER_CAP} workers out from the identity bank; lets workers place one vent per
 * claimed chunk, once ever; and culls a hive reduced to pure bank after {@link EndStyleHiveRules#CULL_GRACE_MILLIS}.
 */
public final class EndHiveTickTask {

    private EndHiveTickTask() {}

    /** Fortress chores run on the hive's coarse cadence - none of this is a reaction. */
    private static final long CHORE_INTERVAL_TICKS = 200L;

    /** How far around a worker the vent-spot search looks for an open cell against a solid face. */
    private static final int VENT_SPOT_SEARCH_RADIUS = 3;

    public static void run(
        MinecraftServer server,
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long currentTick
    ) {
        if (currentTick % CHORE_INTERVAL_TICKS != 0L) {
            return;
        }
        var members = loadedMembers(level, location);
        sweepPersistence(members);
        deployWorkers(level, location, members);
        placeWorkerVents(level, location, lineage, members);
        enforceEndermanResinRule(level, location, lineage, members);
        tickCullClock(level, location, lineage, members);
    }

    /** Living loaded members of this location inside the claimed footprint, full height. */
    private static List<com.alien.common.gameplay.entity.living.alien.Alien> loadedMembers(
        ServerLevel level,
        HiveLocation location
    ) {
        var chunks = location.claimedChunks();
        if (chunks.isEmpty()) {
            return List.of();
        }
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var chunk : chunks) {
            minX = Math.min(minX, chunk.getMinBlockX());
            minZ = Math.min(minZ, chunk.getMinBlockZ());
            maxX = Math.max(maxX, chunk.getMaxBlockX());
            maxZ = Math.max(maxZ, chunk.getMaxBlockZ());
        }
        var box = new AABB(minX, level.getMinBuildHeight(), minZ, maxX + 1, level.getMaxBuildHeight(), maxZ + 1);
        var locationFactionId = location.id().value();
        return level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.Alien.class,
            box,
            alien -> {
                if (!alien.isAlive()) {
                    return false;
                }
                for (var factionId : Alien.MOD.factions().getFactionIds(alien.getUUID())) {
                    if (factionId.equals(locationFactionId)) {
                        return true;
                    }
                }
                return false;
            }
        );
    }

    /** Makes every loaded member persistence-required so an End hive never loses members to despawn. */
    private static void sweepPersistence(List<com.alien.common.gameplay.entity.living.alien.Alien> members) {
        for (var member : members) {
            if (!member.isPersistenceRequired()) {
                member.setPersistenceRequired();
            }
        }
    }

    /**
     * Keeps up to {@link EndStyleHiveRules#ACTIVE_WORKER_CAP} workers in the world from the identity bank. They emerge
     * at a vent, or at the hive centre when there is none yet, so the first workers can place the first vents.
     */
    private static void deployWorkers(
        ServerLevel level,
        HiveLocation location,
        List<com.alien.common.gameplay.entity.living.alien.Alien> members
    ) {
        var active = 0;
        for (var member : members) {
            if (member.getType().is(AlienEntityTypeTags.DRONES)) {
                active++;
            }
        }
        if (active >= EndStyleHiveRules.ACTIVE_WORKER_CAP) {
            return;
        }

        var workerType = workerTypeFor(location);
        if (workerType == null) {
            return;
        }

        var emergence = emergencePos(level, location);
        if (emergence == null) {
            return;
        }

        // One per chore pass, so the crew assembles gradually.
        var worker = HiveLoadedSpawner.trySpawnFromReserves(level, location, workerType, emergence);
        if (worker != null) {
            if (worker instanceof com.alien.common.gameplay.entity.living.alien.Alien alienWorker) {
                alienWorker.setPersistenceRequired();
            }
        }
    }

    /**
     * One worker vent per claimed chunk, once ever: a broken worker vent is never replaced by the hive. Player-placed
     * strain vents restore a chunk instead and bind themselves.
     */
    private static void placeWorkerVents(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        List<com.alien.common.gameplay.entity.living.alien.Alien> members
    ) {
        for (var member : members) {
            if (!member.getType().is(AlienEntityTypeTags.DRONES)) {
                continue;
            }
            var chunk = member.chunkPosition();
            if (!location.claimedChunks().contains(chunk)) {
                continue;
            }
            var packed = chunk.toLong();
            if (location.endWorkerVentedChunks().contains(packed)) {
                continue; // this chunk had its one worker vent - broken means broken.
            }
            if (!chunkHasVent(location, chunk) == false) {
                continue; // already vented (by an earlier pass or by the player) - record nothing, spend nothing.
            }
            var spot = findVentSpot(level, member.blockPosition());
            if (spot == null) {
                continue;
            }
            // Never a vent inside the hive's own built rooms or tunnels.
            if (VentPlacement.isInsideBuiltStructure(location, spot)) {
                continue;
            }
            VentPlacement.place(
                level,
                spot,
                com.alien.common.data.AlienVariantTypes.getFor(lineage.variant()),
                VentKind.SURFACE,
                location
            );
            location.endWorkerVentedChunks().add(packed);
            Alien.LOGGER.info(
                "End hive at {}: worker placed the vent for chunk {} at {} ({} of {} chunks vented).",
                location.centerPos(),
                chunk,
                spot,
                location.endWorkerVentedChunks().size(),
                location.claimedChunks().size()
            );
            return; // one vent per chore pass - visible, gradual work.
        }
    }

    /** Whether any registered vent of this hive sits inside the given chunk. */
    private static boolean chunkHasVent(HiveLocation location, ChunkPos chunk) {
        for (var vent : location.ventManager().allVents()) {
            if (vent.getX() >> 4 == chunk.x && vent.getZ() >> 4 == chunk.z) {
                return true;
            }
        }
        return false;
    }

    /** An open cell resting against a solid face, near the worker - the same validity VentPlacement demands. */
    private static BlockPos findVentSpot(ServerLevel level, BlockPos near) {
        for (int r = 0; r <= VENT_SPOT_SEARCH_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        var pos = near.offset(dx, dy, dz);
                        if (VentPlacement.isOpen(level, pos) && VentPlacement.restsOnSolidFace(level, pos)) {
                            return pos;
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     * Emergence at the mouth of the nearest vent in a loaded chunk; the hive center for a ventless young fortress.
     * Returns null when neither is loaded: the hive ticks while any claimed chunk is loaded, and reading an unloaded
     * spot would load its chunk and spawn a worker that is unloaded again at once.
     */
    private static BlockPos emergencePos(ServerLevel level, HiveLocation location) {
        var center = location.centerPos();
        BlockPos vent = null;
        double bestDist = Double.MAX_VALUE;
        for (var candidate : location.ventManager().allVents()) {
            if (!level.hasChunkAt(candidate)) {
                continue;
            }
            double dist = candidate.distSqr(center);
            if (dist < bestDist) {
                bestDist = dist;
                vent = candidate;
            }
        }
        if (vent != null) {
            var mouth = com.alien.common.gameplay.hive.vent.HiveVents.emergencePosNear(level, vent);
            if (mouth != null) {
                return mouth;
            }
        }
        if (!level.hasChunkAt(center)) {
            return null;
        }
        // Snap to the top solid surface at the center column so a fresh worker never spawns inside the island.
        var surface = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, center);
        return surface.getY() > level.getMinBuildHeight() ? surface : center;
    }

    /** The strain's drone type - the End's worker caste. */
    private static EntityType<?> workerTypeFor(HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.DRONE, variant);
    }

    /**
     * The cull clock: a hive with no vents and no living surface members, only a bank, is culled after
     * {@link EndStyleHiveRules#CULL_GRACE_MILLIS} of real time unless reconnected, and its territory drops.
     */
    private static void tickCullClock(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        List<com.alien.common.gameplay.entity.living.alien.Alien> members
    ) {
        // Members sitting in unloaded chunks still count as alive: only the loaded ones are in the list, and a visit
        // to one edge chunk used to start the clock on a hive whose members were simply out of range.
        var pureBank = location.ventManager().ventCount() == 0
            && members.isEmpty()
            && com.alien.common.gameplay.hive.economy.CastePopulation.awayXenomorphCount(location) == 0;

        if (!pureBank) {
            if (location.endPureBankSinceMillis() != 0L) {
                location.setEndPureBankSinceMillis(0L);
                Alien.LOGGER.info(
                    "End hive at {}: reconnected (vent or active members restored) - the cull clock is cleared.",
                    location.centerPos()
                );
            }
            return;
        }

        // Vents are known only once their chunk is ticking (the vent list is not saved), so with part of the claim
        // unloaded a vent may still stand out of sight. Hold the clock where it is until the whole claim is ticking.
        if (!allClaimedChunksLoaded(level, location)) {
            return;
        }

        var now = System.currentTimeMillis();
        if (location.endPureBankSinceMillis() == 0L) {
            location.setEndPureBankSinceMillis(now);
            Alien.LOGGER.info(
                "End hive at {}: reduced to pure bank (no vents, no surface members). Culled in 7 real days unless "
                    + "a vent is placed or active members return.",
                location.centerPos()
            );
            return;
        }

        if (now - location.endPureBankSinceMillis() >= EndStyleHiveRules.CULL_GRACE_MILLIS) {
            Alien.LOGGER.info(
                "End hive at {}: culled - seven real days as a pure bank with no reconnection. The territory drops.",
                location.centerPos()
            );
            LocationDeathHandler.killAdmin(
                level,
                location,
                lineage,
                "end-style cull: 7 real days as pure bank (no vents, no surface members)"
            );
        }
    }

    /** An adult xenomorph fighter: in the xenomorph tag, not a juvenile, burster or royal. */
    private static boolean isEndermanResponder(com.alien.common.gameplay.entity.living.alien.Alien member) {
        var type = member.getType();
        return type.is(com.alien.common.registry.tag.AlienEntityTypeTags.XENOMORPHS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.CHESTBURSTERS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.EMPRESSES)
            && !AlienPredicates.isJuvenile(member);
    }

    private static boolean allClaimedChunksLoaded(ServerLevel level, HiveLocation location) {
        for (var chunk : location.claimedChunks()) {
            // Block-ticking, not just loaded: a vent registers itself from its block-entity tick.
            if (!level.shouldTickBlocksAt(chunk.toLong())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Endermen only: one standing on the hive's resin inside a claimed chunk is targeted by up to three adult fighters
     * that have no target. New responders are only sent while it stands on the resin; ones already sent keep it as an
     * ordinary target until the fight ends.
     */
    private static void enforceEndermanResinRule(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        List<com.alien.common.gameplay.entity.living.alien.Alien> members
    ) {
        if (members.isEmpty()) {
            return;
        }
        var resinTag = com.alien.common.data.AlienVariantTypes.getFor(lineage.variant()).resinBlockTag();
        var chunks = location.claimedChunks();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var chunk : chunks) {
            minX = Math.min(minX, chunk.getMinBlockX());
            minZ = Math.min(minZ, chunk.getMinBlockZ());
            maxX = Math.max(maxX, chunk.getMaxBlockX());
            maxZ = Math.max(maxZ, chunk.getMaxBlockZ());
        }
        var box = new AABB(minX, level.getMinBuildHeight(), minZ, maxX + 1, level.getMaxBuildHeight(), maxZ + 1);
        for (
            var enderman : level.getEntitiesOfClass(
                net.minecraft.world.entity.monster.EnderMan.class,
                box,
                e -> e.isAlive()
                    && chunks.contains(e.chunkPosition())
                    && level.getBlockState(e.blockPosition().below()).is(resinTag)
            )
        ) {
            var set = 0;
            for (var member : members) {
                // Adult fighters only. Eggs, facehuggers, bursters, juveniles and royals are members too, but they
                // must not be sent, and must not use up a responder slot.
                if (!isEndermanResponder(member)) {
                    continue;
                }

                if (member.getTarget() == null && member.distanceToSqr(enderman) <= 48.0 * 48.0) {
                    member.setTarget(enderman);
                    // Count it only if the target took.
                    if (member.getTarget() == enderman && ++set >= 3) {
                        break; // a few answer - the island does not empty for one trespasser.
                    }
                }
            }
        }
    }
}
