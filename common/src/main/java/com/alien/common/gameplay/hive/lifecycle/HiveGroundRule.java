package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * A hive is never founded above the ground: its centre may sit at the ground or below it, and anything higher is
 * lowered to the ground at that column (never raised). Applies to every royal and every route that creates a hive.
 * "Ground" ignores leaves, logs and fluids; unloaded columns use the generator's terrain height. Not applied in ceiling
 * dimensions (shelves over drops are by design), End-style dimensions, or build-free mode.
 */
public final class HiveGroundRule {

    private HiveGroundRule() {}

    /**
     * Whether the rule governs a hive about to be founded in this level - see the class doc. Build-free here is the
     * current setting; for a hive that already exists use {@link #loweredOrNull(ServerLevel, HiveLocation)}, which
     * reads the mode that hive was founded in.
     */
    public static boolean applies(ServerLevel level) {
        return appliesInLevel(level) && !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
    }

    /** Whether this level has a ground the rule can use: not a ceiling dimension and not End-style. */
    private static boolean appliesInLevel(ServerLevel level) {
        return !level.dimensionType().hasCeiling()
            && !com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level);
    }

    /**
     * The Y a royal stands at on the ground at (x, z): one above the top solid block, leaves, logs and fluids not
     * counted. Never loads a chunk - an unloaded column is answered by the world generator's own terrain height.
     */
    public static int groundStandY(ServerLevel level, int x, int z) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) {
            var source = level.getChunkSource();
            return source.getGenerator()
                .getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, source.randomState());
        }

        // OCEAN_FLOOR already skips fluids; trees are walked down by hand (leaves block motion, so the heightmap counts
        // a
        // canopy as ground).
        var y = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
        var pos = new BlockPos.MutableBlockPos(x, y - 1, z);
        var bottom = level.getMinBuildHeight();
        while (pos.getY() > bottom) {
            var state = level.getBlockState(pos);
            if (!state.is(BlockTags.LEAVES) && !state.is(BlockTags.LOGS)) {
                break;
            }
            pos.move(0, -1, 0);
        }
        return pos.getY() + 1;
    }

    /**
     * The centre lowered onto the ground if it sits above it, or null when it is already at or below the ground (or the
     * rule does not apply here).
     */
    public static @Nullable BlockPos loweredOrNull(ServerLevel level, BlockPos centre) {
        if (!applies(level)) {
            return null;
        }
        return lowered(level, centre);
    }

    /**
     * As {@link #loweredOrNull(ServerLevel, BlockPos)} for an existing hive's centre, going by the build-free mode that
     * hive was founded in rather than the current setting, so a carved hive is still lowered after the setting is
     * switched on (and a build-free one is never lowered after it is switched off).
     */
    public static @Nullable BlockPos loweredOrNull(
        ServerLevel level,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        if (!appliesInLevel(level) || com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return null;
        }
        return lowered(level, location.centerPos());
    }

    private static @Nullable BlockPos lowered(ServerLevel level, BlockPos centre) {
        var standY = groundStandY(level, centre.getX(), centre.getZ());
        if (centre.getY() <= standY) {
            return null;
        }
        return new BlockPos(centre.getX(), standY, centre.getZ());
    }

    /**
     * The centre, never above the ground - lowered and logged when it was. Use wherever a hive's centre is chosen.
     *
     * @param what a few words for the log, e.g. "founding" or "daughter hive placeholder"
     */
    public static BlockPos neverAboveGround(ServerLevel level, BlockPos centre, String what) {
        var lowered = loweredOrNull(level, centre);
        if (lowered == null) {
            return centre;
        }
        Alien.LOGGER.info(
            "Hive ground rule: {} at {} was {} blocks above the ground - lowered to {}",
            what,
            centre,
            centre.getY() - lowered.getY(),
            lowered
        );
        return lowered;
    }
}
