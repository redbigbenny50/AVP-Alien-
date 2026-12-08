package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.server.level.ServerLevel;

/**
 * Marks a location's loaded claimed chunks as decorated. Polled from HiveLocationLoadedTickTask's 20-tick gate with the
 * non-blocking {@code getChunkNow}, instead of a chunk-load listener: BLib's {@code MixinChunkMap_ChunkLoadEvent} calls
 * a blocking getChunk before any listener runs, which can re-enter the distance manager and crash with a
 * ConcurrentModificationException. Until BLib fixes that, nothing in this mod family may register CHUNK_LOAD.
 */
public final class ResinDecorator {

    private ResinDecorator() {}

    /**
     * Called per loaded location right after CatchUpEngine.catchUpTo. Marks every loaded, still-claimed, undecorated
     * chunk; once marked a chunk costs one set lookup, so steady state makes no chunk-source calls.
     */
    public static void sweepLoaded(ServerLevel level, HiveLocation location) {
        for (var chunk : location.claimedChunks()) {
            if (location.decoratedChunks().contains(chunk)) {
                continue;
            }
            // Non-blocking loadedness probe; the blocking getChunk is what crashed the chunk system (see class doc).
            if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
                continue;
            }
            location.decoratedChunks().add(chunk);
        }
    }
}
