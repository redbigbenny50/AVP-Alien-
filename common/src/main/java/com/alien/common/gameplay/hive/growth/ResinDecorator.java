package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.server.level.ServerLevel;

/**
 * Marks a location's loaded claimed chunks as decorated. Polled from HiveLocationLoadedTickTask's 20-tick gate with the
 * non-blocking {@code getChunkNow}. (An old BLib chunk-load event used a blocking getChunk and could crash the chunk
 * system; it now queues its listeners to run between ticks, so CHUNK_LOAD is safe to use, as long as a listener does
 * not block on loading other chunks.)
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
            // Non-blocking loadedness probe: a blocking getChunk here could load chunks from inside a tick task.
            if (level.getChunkSource().getChunkNow(chunk.x, chunk.z) == null) {
                continue;
            }
            location.decoratedChunks().add(chunk);
        }
    }
}
