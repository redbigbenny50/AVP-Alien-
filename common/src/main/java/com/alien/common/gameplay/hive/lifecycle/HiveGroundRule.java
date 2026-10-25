package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * ⭐⭐⭐ A HIVE IS NEVER FOUNDED ABOVE THE GROUND. Hives only ever go DOWN.
 * <p>
 * [stated] Oct 24 - "no one should be able to lift off the ground to make hives only down", after a daughter hive on a
 * superflat world was built at y 64 - the ground is y -60 - and stood on 124-block resin pillars. Every royal (queen,
 * empress, daughter) and every route that creates or builds a hive (founding, the paper mint of an unloaded daughter,
 * forced foundings, commands, recovery, migration) answers to this one rule.
 * </p>
 * <h2>The rule</h2> A hive's centre may sit AT the ground (standing on it, the flat-world case) or anywhere BELOW it.
 * Anything higher - a centre in open air over the surface - is lowered to the ground at that column. It never raises a
 * centre.
 * <p>
 * "The ground" is the top of the column's solid blocks with leaves, logs and fluids not counted, so a queen standing in
 * a tree, or a centre over a lake, is not treated as being on the ground. Unloaded columns are measured from the world
 * generator's own terrain height, so nothing is ever loaded or generated to answer.
 * </p>
 * <h2>Where it does not apply</h2>
 * <ul>
 * <li><b>Ceiling dimensions</b> (the Nether and its like): the height map reports the bedrock roof there, and hives in
 * those dimensions build on cavern shelves over open drops by design - that is what their support pillars are for.</li>
 * <li><b>End-style dimensions:</b> the hive is a fortress on an island over the void; there is no ground to
 * measure.</li>
 * <li><b>Build-free mode:</b> a mapmaker places the queen exactly where the map wants her - a tower top is a legitimate
 * answer there.</li>
 * </ul>
 */
public final class HiveGroundRule {

    private HiveGroundRule() {}

    /** Whether the rule governs hives in this level at all - see the class doc. */
    public static boolean applies(ServerLevel level) {
        return !level.dimensionType().hasCeiling()
            && !com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level)
            && !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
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

        // OCEAN_FLOOR already skips fluids; trees are walked down through by hand (leaves block motion, so the height
        // map counts a canopy as ground).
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
