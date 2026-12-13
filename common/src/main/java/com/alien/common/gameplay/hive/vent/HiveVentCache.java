package com.alien.common.gameplay.hive.vent;

import com.just.core.cache.Cache;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Section-bucketed cache of vent positions, so the AI can quickly ask "is there a vent in this section?" */
public class HiveVentCache extends Cache<BlockPos, Void> {

    private final Map<SectionPos, Set<BlockPos>> ventPositionsBySectionPos;

    /** The same positions by chunk column (ChunkPos as a long), so a chunk's vents need no walk of every vent. */
    private final Map<Long, Set<BlockPos>> ventPositionsByChunk;

    public HiveVentCache() {
        this.ventPositionsBySectionPos = new HashMap<>();
        this.ventPositionsByChunk = new HashMap<>();
    }

    @Override
    protected void onAddToCache(BlockPos id, @Nullable Void oldValue, Void newValue) {
        var sectionPos = SectionPos.of(id);
        ventPositionsBySectionPos.computeIfAbsent(sectionPos, $ -> new HashSet<>()).add(id);
        ventPositionsByChunk.computeIfAbsent(chunkKey(id), $ -> new HashSet<>()).add(id);

        super.onAddToCache(id, oldValue, newValue);
    }

    /**
     * Removes a vent from the cache and both indexes. Use this, not {@code remove}: every value here is null, and the
     * cache only calls {@link #onRemoveFromCache} for a non-null value, so a plain remove left the vent in both indexes
     * until a restart.
     */
    public void removeVent(BlockPos id) {
        unindex(id);
        remove(id);
    }

    @Override
    protected void onRemoveFromCache(BlockPos id, Void value) {
        unindex(id);
        super.onRemoveFromCache(id, value);
    }

    private void unindex(BlockPos id) {
        var sectionPos = SectionPos.of(id);

        ventPositionsBySectionPos.compute(sectionPos, ($1, ventPositions) -> {
            if (ventPositions == null) {
                return null;
            }

            ventPositions.remove(id);

            if (ventPositions.isEmpty()) {
                return null;
            }

            return ventPositions;
        });

        ventPositionsByChunk.computeIfPresent(chunkKey(id), ($1, ventPositions) -> {
            ventPositions.remove(id);
            return ventPositions.isEmpty() ? null : ventPositions;
        });
    }

    private static long chunkKey(BlockPos pos) {
        return net.minecraft.world.level.ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The vents in one chunk column, at any Y; a read-only view, empty when there are none. */
    public Set<BlockPos> getVentsForChunk(net.minecraft.world.level.ChunkPos chunkPos) {
        var vents = ventPositionsByChunk.get(chunkPos.toLong());
        return vents == null ? Set.of() : java.util.Collections.unmodifiableSet(vents);
    }

    public Set<BlockPos> getVentsForSection(BlockPos blockPos) {
        return getVentsForSection(SectionPos.of(blockPos));
    }

    public Set<BlockPos> getVentsForSection(SectionPos sectionPos) {
        return ventPositionsBySectionPos.getOrDefault(sectionPos, Set.of());
    }

    /**
     * All known vent positions across every section. Returns a fresh aggregated set; intended for debug/inspection
     * (counts, listings), not hot-path AI queries.
     */
    public Set<BlockPos> allVents() {
        var all = new HashSet<BlockPos>();
        for (var positions : ventPositionsBySectionPos.values()) {
            all.addAll(positions);
        }
        return all;
    }
}
