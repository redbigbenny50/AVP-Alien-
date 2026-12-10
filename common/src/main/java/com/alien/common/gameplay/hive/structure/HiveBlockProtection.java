package com.alien.common.gameplay.hive.structure;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The one rule for what hive building may overwrite: never an unbreakable block (bedrock, end portal frames, reinforced
 * deepslate) and never one in BLib's should-not-be-destroyed tag. Stamps that only lay resin (floors, egg clusters)
 * also leave anything with a block entity alone, so a chest or machine in the way keeps its contents.
 */
public final class HiveBlockProtection {

    private HiveBlockProtection() {
        throw new UnsupportedOperationException();
    }

    /** {@return whether hive building must leave this block as it is} */
    public static boolean isProtected(BlockGetter level, BlockPos pos, BlockState state) {
        return !state.isAir()
            && (state.getDestroySpeed(level, pos) < 0.0F
                || state.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED));
    }

    /** {@return whether a resin stamp (floor, cluster) must skip this block}: protected, or holding something. */
    public static boolean skipForStamp(BlockGetter level, BlockPos pos, BlockState state) {
        return isProtected(level, pos, state) || state.hasBlockEntity();
    }
}
