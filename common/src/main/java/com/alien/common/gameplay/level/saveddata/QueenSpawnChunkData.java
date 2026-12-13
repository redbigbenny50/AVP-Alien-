package com.alien.common.gameplay.level.saveddata;

import com.blib.api.common.spatial.v1.region.RegionPos;
import com.blib.api.common.time.v1.Cooldown;
import com.just.core.functional.option.Option;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Map;

/**
 * Tracks permanently blacklisted queen spawn chunks (128x128-chunk regions of BitSets), plus wild queen chunks and the
 * first-queen guarantee clock.
 */
public class QueenSpawnChunkData extends SavedData {

    private static final String DATA_NAME = "queen_spawn_chunk_data_v2";

    private static final String NBT_REGIONS = "blacklistedRegions";

    /** Set on saves written with {@link BitSet#toLongArray()}. */
    private static final String NBT_BITS_V2 = "BitsV2";

    private static final String NBT_SPAWN_COOLDOWN_IN_TICKS = "spawnCooldownInTicks";

    private static final String NBT_WILD_QUEEN_CHUNKS = "wildQueenChunks";

    private static final String NBT_FIRST_QUEEN_SPAWNED = "firstQueenSpawned";

    private static final String NBT_FIRST_QUEEN_DEADLINE = "firstQueenDeadlineGameTime";

    private final Map<RegionPos, BitSet> regionChunkBits;

    private final Cooldown spawnCooldown;

    /** Chunks where a naturally spawned (wild) queen took root, used to keep wild queens far apart. */
    private final java.util.Set<Long> wildQueenChunks = new java.util.HashSet<>();

    /** True once any wild queen has taken root in this level; satisfies the first-queen guarantee. */
    private boolean firstQueenSpawned;

    /** Game time by which the first wild queen must exist or one is forced; -1 until the clock is armed. */
    private long firstQueenDeadlineGameTime = -1L;

    private QueenSpawnChunkData() {
        this(Map.of());
    }

    private QueenSpawnChunkData(Map<RegionPos, BitSet> regionChunkBits) {
        this.regionChunkBits = new HashMap<>();
        this.regionChunkBits.putAll(regionChunkBits);
        this.spawnCooldown = Cooldown.withCooldownTime(NBT_SPAWN_COOLDOWN_IN_TICKS, Duration.ofMinutes(5));
    }

    /** Counts the spawn cooldown down; marks the data for saving while it runs, so a restart keeps what is left. */
    public void tick() {
        if (spawnCooldown.isActive()) {
            spawnCooldown.tick();
            setDirty();
        }
    }

    /** Starts the spawn cooldown again and marks the data for saving. */
    public void resetSpawnCooldown() {
        spawnCooldown.reset();
        setDirty();
    }

    public void addWildQueenChunk(ChunkPos pos) {
        wildQueenChunks.add(pos.toLong());
        setDirty();
    }

    public boolean isFirstQueenSpawned() {
        return firstQueenSpawned;
    }

    public void markFirstQueenSpawned() {
        if (!firstQueenSpawned) {
            firstQueenSpawned = true;
            setDirty();
        }
    }

    public long getFirstQueenDeadlineGameTime() {
        return firstQueenDeadlineGameTime;
    }

    public void setFirstQueenDeadlineGameTime(long gameTime) {
        this.firstQueenDeadlineGameTime = gameTime;
        setDirty();
    }

    /** True when no wild queen has taken root within {@code minChebyshevChunks} chunks of {@code pos}. */
    public boolean isFarFromWildQueenChunks(ChunkPos pos, int minChebyshevChunks) {
        for (var packed : wildQueenChunks) {
            var other = new ChunkPos(packed);
            if (Math.max(Math.abs(other.x - pos.x), Math.abs(other.z - pos.z)) < minChebyshevChunks) {
                return false;
            }
        }
        return true;
    }

    public void addChunkToBlacklist(BlockPos pos) {
        addChunkToBlacklist(new ChunkPos(pos));
    }

    public void addChunkToBlacklist(ChunkPos pos) {
        var region = RegionPos.fromChunkPos(pos);
        var bitSet = regionChunkBits.computeIfAbsent(region, k -> new BitSet(RegionPos.REGION_SIZE * RegionPos.REGION_SIZE));
        var bitIndex = bitIndexInRegion(pos.x, pos.z);

        bitSet.set(bitIndex);

        setDirty();
    }

    public boolean isChunkBlacklisted(BlockPos pos) {
        return isChunkBlacklisted(new ChunkPos(pos));
    }

    public boolean isChunkBlacklisted(ChunkPos pos) {
        var region = RegionPos.fromChunkPos(pos);
        var bitSet = regionChunkBits.get(region);

        if (bitSet == null) {
            return false;
        }

        var bitIndex = bitIndexInRegion(pos.x, pos.z);

        return bitSet.get(bitIndex);
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        var regionsTag = new CompoundTag();

        for (var entry : regionChunkBits.entrySet()) {
            var region = entry.getKey();
            // BitSet's own long form, which reads back exactly. The old byte packing put a region's last partial group
            // in the other byte order, so its bits moved on every load (bit 5 came back as 61).
            regionsTag.put(Long.toString(region.toLong()), new LongArrayTag(entry.getValue().toLongArray()));
        }

        compoundTag.put(NBT_REGIONS, regionsTag);
        compoundTag.putBoolean(NBT_BITS_V2, true);
        spawnCooldown.save(compoundTag);
        compoundTag.putLongArray(NBT_WILD_QUEEN_CHUNKS, wildQueenChunks.stream().mapToLong(Long::longValue).toArray());
        compoundTag.putBoolean(NBT_FIRST_QUEEN_SPAWNED, firstQueenSpawned);
        compoundTag.putLong(NBT_FIRST_QUEEN_DEADLINE, firstQueenDeadlineGameTime);

        return compoundTag;
    }

    public static QueenSpawnChunkData load(CompoundTag compoundTag, HolderLookup.Provider provider) {
        var regionMap = new HashMap<RegionPos, BitSet>();

        var regionsTag = compoundTag.getCompound(NBT_REGIONS);
        var v2 = compoundTag.getBoolean(NBT_BITS_V2);

        for (var key : regionsTag.getAllKeys()) {
            var packedKey = Long.parseLong(key);
            var region = RegionPos.fromLong(packedKey);

            var longs = regionsTag.getLongArray(key);
            // Older saves used the byte packing; read them its way (their scrambled tail bits cannot be recovered).
            var bitSet = v2 ? BitSet.valueOf(longs) : BitSet.valueOf(toByteArray(longs));

            regionMap.put(region, bitSet);
        }

        var queenSpawnChunkData = new QueenSpawnChunkData(regionMap);

        queenSpawnChunkData.spawnCooldown.load(compoundTag);

        for (var packed : compoundTag.getLongArray(NBT_WILD_QUEEN_CHUNKS)) {
            queenSpawnChunkData.wildQueenChunks.add(packed);
        }

        queenSpawnChunkData.firstQueenSpawned = compoundTag.getBoolean(NBT_FIRST_QUEEN_SPAWNED);
        queenSpawnChunkData.firstQueenDeadlineGameTime = compoundTag.contains(NBT_FIRST_QUEEN_DEADLINE)
            ? compoundTag.getLong(NBT_FIRST_QUEEN_DEADLINE)
            : -1L;

        return queenSpawnChunkData;
    }

    public static Option<QueenSpawnChunkData> getOrCreate(Level level) {
        return level.isClientSide
            ? Option.none()
            : Option.some(
                ((ServerLevel) level).getDataStorage()
                    .computeIfAbsent(factory(level), DATA_NAME)
            );
    }

    private static Factory<QueenSpawnChunkData> factory(Level level) {
        return new Factory<>(QueenSpawnChunkData::new, QueenSpawnChunkData::load, null);
    }

    private static int bitIndexInRegion(int chunkX, int chunkZ) {
        var localX = chunkX & (RegionPos.REGION_SIZE - 1);
        var localZ = chunkZ & (RegionPos.REGION_SIZE - 1);
        return localZ * RegionPos.REGION_SIZE + localX;
    }

    private static byte[] toByteArray(long[] longs) {
        var buffer = ByteBuffer.allocate(longs.length * Long.BYTES);

        for (var l : longs) {
            buffer.putLong(l);
        }

        return buffer.array();
    }

    public Cooldown getSpawnCooldown() {
        return spawnCooldown;
    }
}
