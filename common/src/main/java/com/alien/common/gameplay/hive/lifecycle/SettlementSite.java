package com.alien.common.gameplay.hive.lifecycle;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * Turns "where the queen happened to stop" into "where a hive can actually exist" for the settle-where-she-stands path,
 * which otherwise checks neither liquid nor footing. Water doesn't refuse her outright: she is moved down to the
 * seabed, and only refused if there is none within reach.
 */
public final class SettlementSite {

    /** How far down to look for a seabed before giving up on an ocean site. */
    public static int MAX_DESCENT = 48;

    /** How far up to look for open air when she is buried, before the pocket carve is asked to rescue her. */
    public static int MAX_ASCENT = 8;

    private SettlementSite() {
        throw new UnsupportedOperationException();
    }

    /**
     * {@return the position she should found at, or {@code null} if this place can't hold a hive} Ordinary ground is
     * returned unchanged; water walks down to the first solid floor (the arrival pocket then drains it); no seabed
     * within {@link #MAX_DESCENT} returns null and she keeps looking.
     */
    public static @Nullable BlockPos resolve(LivingEntity queen, BlockPos candidate) {
        if (!(queen.level() instanceof ServerLevel level)) {
            return candidate;
        }

        if (!isLiquidAt(level, candidate) && !isLiquidAt(level, candidate.below())) {
            return candidate;
        }

        // In or over water: walk down to the seabed.
        var probe = candidate.mutable();

        for (var step = 0; step < MAX_DESCENT; step++) {
            probe.move(0, -1, 0);

            if (level.isOutsideBuildHeight(probe.getY())) {
                return null;
            }

            var state = level.getBlockState(probe);

            if (!state.liquid() && state.isSolidRender(level, probe)) {
                // Stand her on it, not in it.
                return probe.above().immutable();
            }
        }

        return null;
    }

    /** {@return whether she is sealed inside blocks and needs the pocket carved before she can breathe} */
    public static boolean isBuried(LivingEntity queen, BlockPos position) {
        if (!(queen.level() instanceof ServerLevel level)) {
            return false;
        }

        return level.getBlockState(position).isSuffocating(level, position)
            || level.getBlockState(position.above()).isSuffocating(level, position.above());
    }

    private static boolean isLiquidAt(ServerLevel level, BlockPos position) {
        return level.getBlockState(position).liquid();
    }
}
