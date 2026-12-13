package com.alien.common.gameplay.level.saveddata;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.NotNull;

import java.util.HashSet;
import java.util.Set;

/**
 * Where players have placed hive resin, so the hive never "repairs" it: removed resin in a hive's land is otherwise
 * flagged as a wound and restored. Per dimension and saved with the level; a position is forgotten as soon as its block
 * is removed. Resin placed before this existed is unknown and treated as hive wall.
 */
public class PlayerPlacedResinData extends SavedData {

    private static final String DATA_NAME = "avp_alien_player_placed_resin";

    private static final String NBT_POSITIONS = "positions";

    /** A hard ceiling so a world built entirely of resin cannot grow this without bound. */
    private static final int MAX_POSITIONS = 500_000;

    private final Set<Long> positions = new HashSet<>();

    private PlayerPlacedResinData() {}

    /** Remembers a resin block a player has placed. */
    public void record(BlockPos pos) {
        if (positions.size() >= MAX_POSITIONS) {
            return;
        }

        if (positions.add(pos.asLong())) {
            setDirty();
        }
    }

    /** {@return whether a player placed the resin at this position} Read only; nothing is forgotten. */
    public boolean contains(BlockPos pos) {
        return positions.contains(pos.asLong());
    }

    /** {@return whether the block that was at this position was player-placed} The position is forgotten either way. */
    public boolean consume(BlockPos pos) {
        if (positions.remove(pos.asLong())) {
            setDirty();
            return true;
        }

        return false;
    }

    @Override
    public @NotNull CompoundTag save(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        compoundTag.putLongArray(NBT_POSITIONS, positions.stream().mapToLong(Long::longValue).toArray());
        return compoundTag;
    }

    public static PlayerPlacedResinData load(CompoundTag compoundTag, HolderLookup.Provider provider) {
        var data = new PlayerPlacedResinData();

        for (var packed : compoundTag.getLongArray(NBT_POSITIONS)) {
            data.positions.add(packed);
        }

        return data;
    }

    public static PlayerPlacedResinData getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    private static Factory<PlayerPlacedResinData> factory() {
        return new Factory<>(PlayerPlacedResinData::new, PlayerPlacedResinData::load, null);
    }
}
