package com.alien.common.gameplay.level.saveddata;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Per-dimension record of chunks a dead or departed hive had built in, and its Y band. Removing a location releases its
 * claims but leaves the dark ruin standing, so the natural-spawn deny uses this to keep covering the whole room.
 * {@link #recordObservedBand(ChunkPos, int)} backfills ruins from before this existed the first time a spawn is denied
 * on hive material there. Entries are permanent.
 */
public class HiveRuinsData extends SavedData {

    private static final String DATA_NAME = "hive_ruins_v1";

    private static final String NBT_CHUNKS = "ruinChunks";

    private static final String NBT_BANDS = "ruinBands";

    /** Mirrors {@code HiveLocation.SLAB_HEIGHT}; used when rebuilding a band from an observed floor Y. */
    private static final int RUIN_BAND_HEIGHT = 16;

    /** Mirrors {@code HiveLocation.SLAB_TOLERANCE} - the same small padding {@code withinSlab} applies. */
    private static final int RUIN_BAND_PADDING = 2;

    /** Packed chunk -> band. Bands are half-open [lo, hi), unioned when a chunk is recorded more than once. */
    private final Map<Long, Band> bandsByChunk = new HashMap<>();

    private HiveRuinsData() {}

    /** Half-open Y band [lo, hi) that a ruin occupies within one chunk. */
    private record Band(
        int lo,
        int hi
    ) {

        Band union(Band other) {
            return new Band(Math.min(lo, other.lo), Math.max(hi, other.hi));
        }

        boolean contains(int y) {
            return y >= lo && y < hi;
        }
    }

    /**
     * Records a chunk a dying location had built into, using that location's own slab band. Call once per built chunk
     * as the location is removed - before the registry forgets it.
     *
     * @param floorY   the location's {@code hiveFloorY()}
     * @param ceilingY the location's {@code hiveCeilingY()}
     */
    public void recordBuiltChunk(ChunkPos chunk, int floorY, int ceilingY) {
        put(chunk, new Band(floorY - RUIN_BAND_PADDING, ceilingY + RUIN_BAND_PADDING));
    }

    /**
     * Backfills a chunk from one observed floor Y, for hives that died before this index existed. A natural spawn
     * candidate stands on the floor.
     */
    public void recordObservedBand(ChunkPos chunk, int observedFloorY) {
        put(
            chunk,
            new Band(observedFloorY - RUIN_BAND_PADDING, observedFloorY + RUIN_BAND_HEIGHT + RUIN_BAND_PADDING)
        );
    }

    private void put(ChunkPos chunk, Band band) {
        var packed = chunk.toLong();
        var existing = bandsByChunk.get(packed);
        var merged = existing == null ? band : existing.union(band);
        if (merged.equals(existing)) {
            return;
        }
        bandsByChunk.put(packed, merged);
        setDirty();
    }

    /** True if this chunk holds a hive ruin whose band covers {@code y}. */
    public boolean isRuinedSlab(ChunkPos chunk, int y) {
        var band = bandsByChunk.get(chunk.toLong());
        return band != null && band.contains(y);
    }

    /** True if this chunk holds a hive ruin at any height - diagnostics only. */
    public boolean hasRuin(ChunkPos chunk) {
        return bandsByChunk.containsKey(chunk.toLong());
    }

    public int ruinChunkCount() {
        return bandsByChunk.size();
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        var chunks = new long[bandsByChunk.size()];
        var bands = new int[bandsByChunk.size() * 2];

        var i = 0;
        for (var entry : bandsByChunk.entrySet()) {
            chunks[i] = entry.getKey();
            bands[i * 2] = entry.getValue().lo();
            bands[i * 2 + 1] = entry.getValue().hi();
            i++;
        }

        compoundTag.putLongArray(NBT_CHUNKS, chunks);
        compoundTag.putIntArray(NBT_BANDS, bands);

        return compoundTag;
    }

    public static HiveRuinsData load(CompoundTag compoundTag, HolderLookup.Provider provider) {
        var data = new HiveRuinsData();

        var chunks = compoundTag.getLongArray(NBT_CHUNKS);
        var bands = compoundTag.getIntArray(NBT_BANDS);

        for (var i = 0; i < chunks.length && i * 2 + 1 < bands.length; i++) {
            data.bandsByChunk.put(chunks[i], new Band(bands[i * 2], bands[i * 2 + 1]));
        }

        return data;
    }

    public static HiveRuinsData getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    private static Factory<HiveRuinsData> factory() {
        return new Factory<>(HiveRuinsData::new, HiveRuinsData::load, null);
    }
}
