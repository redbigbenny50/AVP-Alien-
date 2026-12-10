package com.alien.common.gameplay.hive.containment;

import com.alien.common.registry.init.AlienDataStoreTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells a contained xenomorph (a zoo exhibit) from a genuinely stuck one, so absorption into reserves doesn't delete
 * somebody's specimen. Still and recently visited by a player means contained; still and abandoned means stuck.
 * Stillness is max excursion from an anchor, so pacing counts. Anchors are in memory and reset on unload, which fails
 * toward not judging it contained.
 */
public final class ContainmentDetector {

    /** How long a xenomorph must stay put before stillness counts. Generous: idle wander drifts within minutes. */
    private static final long STILLNESS_WINDOW_TICKS = 4L * 60L * 20L;

    /**
     * How far it may stray from its anchor and still count as still: wider than the cells it protects, narrower than
     * idle wander's re-roll.
     */
    private static final double STILLNESS_RADIUS_SQR = 12.0 * 12.0;

    /** How long a player's visit vouches for a chunk: two in-game days. Erring short would delete exhibits. */
    private static final long VISIT_MEMORY_TICKS = 2L * 24000L;

    /** Chunk radius searched around the xenomorph for a recent visit. 3x3 covers a zoo without covering a base. */
    private static final int VISIT_CHUNK_RADIUS = 1;

    private record Anchor(
        BlockPos pos,
        long sinceGameTime,
        double maxExcursionSqr
    ) {}

    private static final Map<UUID, Anchor> ANCHORS = new ConcurrentHashMap<>();

    private ContainmentDetector() {}

    /** Forgets every record when the server stops. */
    public static void clear() {
        ANCHORS.clear();
    }

    /** Records a player here, stamping the 3x3 around them so standing beside a cell counts. Called once a second. */
    public static void stampPlayerVisit(ServerLevel level, ChunkPos center, long gameTime) {
        // Only stamp near a hive: stamps are saved per chunk, and one far from any hive can never be read.
        if (!hiveWithinReach(level, center)) {
            return;
        }

        for (var dx = -VISIT_CHUNK_RADIUS; dx <= VISIT_CHUNK_RADIUS; dx++) {
            for (var dz = -VISIT_CHUNK_RADIUS; dz <= VISIT_CHUNK_RADIUS; dz++) {
                var chunk = new ChunkPos(center.x + dx, center.z + dz);
                if (!level.hasChunk(chunk.x, chunk.z)) {
                    continue; // never force-load a chunk to write a bookkeeping stamp
                }
                com.alien.Alien.MOD
                    .storage()
                    .getChunk(level, chunk, AlienDataStoreTypes.PLAYER_VISIT)
                    .ifSome(store -> store.stamp(gameTime));
            }
        }
    }

    /**
     * Whether a live hive is close enough for absorption here. Walks the registry (a handful of locations) per call.
     */
    private static boolean hiveWithinReach(ServerLevel level, ChunkPos center) {
        for (var location : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
            if (!location.isAlive() || !location.dimension().equals(level.dimension())) {
                continue;
            }
            var hiveChunk = new ChunkPos(location.centerPos());
            if (
                Math.abs(hiveChunk.x - center.x) <= HIVE_PROXIMITY_CHUNKS
                    && Math.abs(hiveChunk.z - center.z) <= HIVE_PROXIMITY_CHUNKS
            ) {
                return true;
            }
        }
        return false;
    }

    /** How near a hive a chunk must be to be worth stamping; comfortably wider than anything that reads the stamp. */
    private static final int HIVE_PROXIMITY_CHUNKS = 24;

    /**
     * True means leave this xenomorph alone: it is in somebody's containment. Call it last among the absorb checks; it
     * does a chunk-store lookup per surrounding chunk.
     */
    public static boolean isContained(ServerLevel level, net.minecraft.world.entity.Entity entity) {
        var gameTime = level.getGameTime();
        if (!isStill(entity, gameTime)) {
            return false;
        }
        return visitedRecently(level, entity.chunkPosition(), gameTime);
    }

    /** Drops an entity's anchor. Called when it is absorbed or dies so the map cannot grow without bound. */
    public static void forget(UUID entityId) {
        ANCHORS.remove(entityId);
    }

    /** Records where a loaded alien is (from its tick), so stillness is known before its chunk unloads. */
    public static void sample(net.minecraft.world.entity.Entity entity, long gameTime) {
        isStill(entity, gameTime);
    }

    private static boolean isStill(net.minecraft.world.entity.Entity entity, long gameTime) {
        var anchor = ANCHORS.get(entity.getUUID());
        if (anchor == null) {
            ANCHORS.put(entity.getUUID(), new Anchor(entity.blockPosition(), gameTime, 0.0));
            return false;
        }

        var excursionSqr = Math.max(anchor.maxExcursionSqr(), anchor.pos().distSqr(entity.blockPosition()));
        if (excursionSqr > STILLNESS_RADIUS_SQR) {
            // It went somewhere. Re-anchor here and start the window again.
            ANCHORS.put(entity.getUUID(), new Anchor(entity.blockPosition(), gameTime, 0.0));
            return false;
        }

        ANCHORS.put(entity.getUUID(), new Anchor(anchor.pos(), anchor.sinceGameTime(), excursionSqr));
        return gameTime - anchor.sinceGameTime() >= STILLNESS_WINDOW_TICKS;
    }

    private static boolean visitedRecently(ServerLevel level, ChunkPos center, long gameTime) {
        for (var dx = -VISIT_CHUNK_RADIUS; dx <= VISIT_CHUNK_RADIUS; dx++) {
            for (var dz = -VISIT_CHUNK_RADIUS; dz <= VISIT_CHUNK_RADIUS; dz++) {
                var chunk = new ChunkPos(center.x + dx, center.z + dz);
                if (!level.hasChunk(chunk.x, chunk.z)) {
                    continue;
                }
                // No store yet means nobody has been here, so ordinary stuck-member cleanup still works.
                var visited = com.alien.Alien.MOD
                    .storage()
                    .getChunk(level, chunk, AlienDataStoreTypes.PLAYER_VISIT)
                    .isSomeAnd(store -> store.visitedWithin(gameTime, VISIT_MEMORY_TICKS));
                if (visited) {
                    return true;
                }
            }
        }
        return false;
    }
}
