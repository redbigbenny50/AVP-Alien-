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
 * Oct 9 - WHERE PLAYERS HAVE PLACED HIVE RESIN, so the hive never "repairs" it.
 * <p>
 * [stated] "someone is reporting when they place resin blocks in a hive then try removing it they replace it. it should
 * not do that for player placed blocks of any type even resin." Any resin removed inside a hive's land is recorded as a
 * wound (MixinBlockBehaviour_HiveBreachFlag) and the loose-cell repair puts the same block back - it had no way to tell
 * the hive's own walls from a block a player had just put down. Player placements are now remembered here, per
 * dimension, and a remembered position is never flagged: breaking it just removes it, as with any block.
 * <p>
 * Only resin is recorded (no other block is ever restored), and a position is forgotten the moment its block is
 * removed, so the set holds only resin that players have placed and that still stands. Saved with the level, so it
 * survives restarts. Resin placed before this existed is not known and is still treated as hive wall once.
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
