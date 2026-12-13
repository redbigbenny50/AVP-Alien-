package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.action;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.just.ai.goap.action.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * A xenomorph in water with nothing to chase swims out of it.
 * <p>
 * {@link SwimToLandAction} needs an attack target, so without this one an idle xenomorph just floated. Any dry surface
 * counts: the search takes the motion-blocking heightmap top, so a deck, bridge or platform is as good as a beach.
 */
public final class SwimToShoreAction {

    private static final double NAVIGATION_SPEED = 1.0;

    /** Rings searched outward from the actor, in blocks. Cheap because only one column per candidate is touched. */
    static final int SHORE_SEARCH_RADIUS = 24;

    /** Candidate columns are sampled every this many blocks, so a 24-block search costs ~290 lookups, not ~2400. */
    static final int SHORE_SEARCH_STEP = 3;

    /** How far the simulated crossing may reach when nobody is watching. See {@link #tryUnobservedCrossing}. */
    private static final int SIMULATED_CROSSING_RADIUS = 160;

    /** Nobody within this range means the crossing can be simulated rather than swum. */
    private static final double OBSERVER_RANGE = 96.0;

    /**
     * How often the navigator is re-issued, and a failed shore search retried. Same reason as WanderAction's
     * WANDER_REPATH_INTERVAL_TICKS: perform runs every tick, so starting a journey must be idempotent.
     */
    private static final int REPATH_INTERVAL_TICKS = 20;

    /** The shore this crossing is aimed at, cached so the ring search is not re-run every tick. */
    private static final com.just.ai.goap.StateKey<BlockPos> KEY_SHORE_TARGET =
        com.just.ai.goap.StateKey.sensed("swim_shore_target");

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var blackboard = context.getBlackboard(com.just.ai.goap.state.Blackboard.Scope.ACTION);

        // Released in the shallows, not only on dry land: the same test the sensor uses, so action and goal agree.
        if (!com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.isSubmerged(xenomorph)) {
            blackboard.set(KEY_SHORE_TARGET, null);
            return Action.Signal.CONTINUE; // out: the goal is satisfied and the plan ends here
        }

        // One block of dry footing right beside it: a mob wedged against a shelf can fail to path onto a block it
        // touches.
        var adjacent = findAdjacentLandPosition(xenomorph);
        if (adjacent != null) {
            blackboard.set(KEY_SHORE_TARGET, null);
            xenomorph.setPos(adjacent.getX() + 0.5, adjacent.getY(), adjacent.getZ() + 0.5);
            return Action.Signal.CONTINUE;
        }

        var navigation = xenomorph.getNavigation();
        var shore = blackboard.getOrDefault(KEY_SHORE_TARGET, (BlockPos) null);

        // The search is throttled too: it walks heightmap rings, too costly every tick for every stranded xenomorph.
        if (shore == null && xenomorph.tickCount % REPATH_INTERVAL_TICKS == 0) {
            shore = findNearestDrySurface(xenomorph, SHORE_SEARCH_RADIUS, SHORE_SEARCH_STEP);

            // Nothing in the near ring: aim at a distant shore and swim there. The observer check below only decides
            // whether the crossing is simulated or swum; without this an observed xenomorph in open water would never
            // move.
            if (shore == null) {
                shore = findNearestDrySurface(xenomorph, SIMULATED_CROSSING_RADIUS, SHORE_SEARCH_STEP * 4);
            }

            blackboard.set(KEY_SHORE_TARGET, shore);
        }

        if (shore == null) {
            return Action.Signal.CONTINUE; // nothing dry in reach; float and try again on the next beat
        }

        if (!isObserved(xenomorph)) {
            blackboard.set(KEY_SHORE_TARGET, null);
            navigation.stop();
            xenomorph.setPos(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5);
            return Action.Signal.CONTINUE;
        }

        // Swim there visibly: players are meant to see a deliberate crossing. Only the adjacent-block step and the
        // unobserved crossing move it instantly.
        xenomorph.getLookControl().setLookAt(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5);

        // Idempotent: re-issue only when there is no path, plus a slow heartbeat. moveTo every tick restarts the path,
        // and a path that ended short of the shore reads as done every tick, so isDone() can't be the trigger.
        if (navigation.getPath() == null || xenomorph.tickCount % REPATH_INTERVAL_TICKS == 0) {
            var accepted = navigation.moveTo(
                shore.getX() + 0.5,
                shore.getY(),
                shore.getZ() + 0.5,
                NAVIGATION_SPEED
            );

            // The navigator refused this shore; drop it so the next beat picks another.
            if (!accepted) {
                blackboard.set(KEY_SHORE_TARGET, null);
            }
        }

        return Action.Signal.CONTINUE;
    }

    /** Whether a non-spectator player is close enough that the crossing has to actually happen on screen. */
    private static boolean isObserved(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return true; // can't tell: assume watched and swim rather than teleport in front of someone
        }

        var observer = serverLevel.getNearestPlayer(xenomorph, OBSERVER_RANGE);

        return observer != null && !observer.isSpectator();
    }

    static @Nullable BlockPos findNearestDrySurface(Xenomorph xenomorph, int radius, int step) {
        var level = xenomorph.level();
        var origin = xenomorph.blockPosition();
        // Full standing height: the box is shrunk while under water and grows back on landing.
        var height = (int) Math.ceil(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(xenomorph));

        for (var ring = step; ring <= radius; ring += step) {
            BlockPos best = null;
            var bestDistSqr = Double.MAX_VALUE;

            for (var dx = -ring; dx <= ring; dx += step) {
                for (var dz = -ring; dz <= ring; dz += step) {
                    // Ring, not disc: the interior was covered by a nearer iteration.
                    if (Math.abs(dx) != ring && Math.abs(dz) != ring) {
                        continue;
                    }

                    var x = origin.getX() + dx;
                    var z = origin.getZ() + dz;
                    if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) {
                        continue; // never force-load a chunk from an AI scan
                    }

                    var surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    var candidate = new BlockPos(x, surfaceY, z);
                    if (!isWalkable(level, candidate, height)) {
                        continue;
                    }

                    var distSqr = candidate.distSqr(origin);
                    if (distSqr < bestDistSqr) {
                        best = candidate;
                        bestDistSqr = distSqr;
                    }
                }
            }

            if (best != null) {
                return best; // nearest ring wins; no need to search wider
            }
        }

        return null;
    }

    /** Dry footing directly beside the actor, at its level or one step up. Shared shape with SwimToLandAction. */
    private static @Nullable BlockPos findAdjacentLandPosition(Xenomorph xenomorph) {
        var pos = xenomorph.blockPosition();
        var level = xenomorph.level();
        // Full standing height: the box is shrunk while under water and grows back on landing.
        var height = (int) Math.ceil(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(xenomorph));

        for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var candidate = pos.relative(direction);

            if (isWalkable(level, candidate, height)) {
                return candidate;
            }

            var above = candidate.above();
            if (isWalkable(level, above, height)) {
                return above;
            }

            // A two-block bank too: the swim cannot climb, so a pit wall two blocks up would otherwise trap it.
            var twoAbove = candidate.above(2);
            if (isWalkable(level, twoAbove, height) && isClearAbove(level, pos, height + 2)) {
                return twoAbove;
            }
        }

        return null;
    }

    /**
     * Whether the column the body would pass through on the way up - its own column, {@code clearance} blocks high -
     * has no solid block in it. Water is allowed; it is the water being left.
     */
    private static boolean isClearAbove(Level level, BlockPos feetPos, int clearance) {
        for (var i = 1; i < clearance; i++) {
            if (level.getBlockState(feetPos.above(i)).isSolid()) {
                return false;
            }
        }

        return true;
    }

    /** Solid, non-liquid ground with a clear, dry column above it. */
    private static boolean isWalkable(Level level, BlockPos feetPos, int entityHeight) {
        var ground = level.getBlockState(feetPos.below());

        if (!ground.isSolid() || ground.liquid()) {
            return false;
        }

        for (var i = 0; i < entityHeight; i++) {
            var state = level.getBlockState(feetPos.above(i));

            if (state.isSolid() || state.liquid()) {
                return false;
            }
        }

        return true;
    }

    private SwimToShoreAction() {
        throw new UnsupportedOperationException();
    }
}
