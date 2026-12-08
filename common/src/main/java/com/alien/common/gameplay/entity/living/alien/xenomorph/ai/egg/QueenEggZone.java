package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The queen's clutch zone: a bounded rectangle of ground in front of her, oriented by her facing, so eggs never spill
 * into hallways. {@link #ZONE_WIDTH} wide by {@link #ZONE_DEPTH} deep, starting {@link #ZONE_FRONT_OFFSET} blocks in
 * front of her. Candidates come nearest-first so the clutch fills from her outward.
 */
public final class QueenEggZone {

    private QueenEggZone() {}

    /** Side-to-side extent of the clutch zone, centered on the queen's facing axis. */
    public static final int ZONE_WIDTH = 10;

    /** How far the zone extends away from the queen. */
    public static final int ZONE_DEPTH = 8;

    /** Gap between the queen and the near edge of the zone (she does not stand in her own clutch). */
    public static final int ZONE_FRONT_OFFSET = 2;

    /** Vertical slack when looking for standable ground within the zone. */
    private static final int VERTICAL_SEARCH_RANGE = 4;

    /**
     * Minimum clear distance to the nearest other egg. Below 1 so eggs can sit in adjacent cells; larger values filled
     * the zone after a few eggs and left haulers stuck holding eggs.
     */
    private static final double EGG_SPACING = 0.6;

    /**
     * Candidate egg cells in front of {@code queen}, nearest first. Empty when the queen is gone or the zone has no
     * standable ground. Takes any royal (queen or empress); only position, facing and box are used.
     */
    public static List<BlockPos> candidates(Level level, @Nullable net.minecraft.world.entity.LivingEntity queen) {
        var out = new ArrayList<BlockPos>();
        if (queen == null || !queen.isAlive()) {
            return out;
        }
        var origin = queen.blockPosition();
        var facing = queen.getDirection();
        var right = facing.getClockWise();

        int halfWidth = ZONE_WIDTH / 2;
        for (int depth = 0; depth < ZONE_DEPTH; depth++) {
            for (int lateral = -halfWidth; lateral < ZONE_WIDTH - halfWidth; lateral++) {
                var base = origin
                    .relative(facing, ZONE_FRONT_OFFSET + depth)
                    .relative(right, lateral);
                var spot = firstStandable(level, base);

                // Never offer a cell an egg would share with her body; the nearest cells otherwise overlap her.
                if (spot != null && !overlapsRoyal(spot, queen)) {
                    out.add(spot);
                }
            }
        }
        out.sort(Comparator.comparingDouble(pos -> pos.distSqr(origin)));
        return out;
    }

    /** True if {@code pos} lies inside the queen's clutch zone (bounds check for placement guards). */
    public static boolean contains(@Nullable net.minecraft.world.entity.LivingEntity queen, BlockPos pos) {
        if (queen == null) {
            return false;
        }
        var origin = queen.blockPosition();
        var facing = queen.getDirection();
        var right = facing.getClockWise();

        int forward = distanceAlong(origin, pos, facing);
        int lateral = distanceAlong(origin, pos, right);
        int halfWidth = ZONE_WIDTH / 2;

        return forward >= ZONE_FRONT_OFFSET
            && forward < ZONE_FRONT_OFFSET + ZONE_DEPTH
            && lateral >= -halfWidth
            && lateral < ZONE_WIDTH - halfWidth;
    }

    private static int distanceAlong(BlockPos origin, BlockPos pos, Direction direction) {
        int dx = pos.getX() - origin.getX();
        int dz = pos.getZ() - origin.getZ();
        return dx * direction.getStepX() + dz * direction.getStepZ();
    }

    /** A free, standable cell at or near {@code base}'s column, or null if the column offers none. */
    private static @Nullable BlockPos firstStandable(Level level, BlockPos base) {
        for (int dy = 0; dy <= VERTICAL_SEARCH_RANGE; dy++) {
            for (int sign = 1; sign >= -1; sign -= 2) {
                var pos = base.above(dy * sign);
                if (isFreeEggCell(level, pos)) {
                    return pos.immutable();
                }
                if (dy == 0) {
                    break; // only test the base column once
                }
            }
        }
        return null;
    }

    /** Air, replaceable, or the hive's own resin growth - none of which blocks an egg. */
    private static boolean isEmptyForEgg(net.minecraft.world.level.block.state.BlockState state) {
        return state.isAir()
            || state.canBeReplaced()
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS);
    }

    private static boolean isFreeEggCell(Level level, BlockPos pos) {
        var below = level.getBlockState(pos.below());
        if (!below.isFaceSturdy(level, pos.below(), Direction.UP)) {
            return false;
        }
        var state = level.getBlockState(pos);
        var above = level.getBlockState(pos.above());
        // Resin growth (veins/webs) constantly spreads over hive floors, so it must never block an egg.
        if (!isEmptyForEgg(state) || !isEmptyForEgg(above)) {
            return false;
        }
        // Don't reject a cell just because an entity overlaps it: the hauler and queen stand in this zone. Only an
        // ovomorph already there matters, which hasEggSpacing covers.
        return hasEggSpacing(level, pos);
    }

    private static boolean hasEggSpacing(Level level, BlockPos pos) {
        var box = new AABB(pos).inflate(EGG_SPACING);
        return level.getEntitiesOfClass(Ovomorph.class, box).isEmpty();
    }

    /** How far an egg's cell must clear the royal's hitbox, in blocks. */
    private static final double ROYAL_CLEARANCE = 0.25;

    /** Whether an egg standing in this cell would touch her body (a whole-block box, so the egg always fits). */
    private static boolean overlapsRoyal(BlockPos spot, net.minecraft.world.entity.LivingEntity queen) {
        return queen.getBoundingBox().inflate(ROYAL_CLEARANCE).intersects(new net.minecraft.world.phys.AABB(spot));
    }
}
