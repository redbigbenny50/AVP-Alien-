package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.action;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.just.ai.goap.action.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public class SwimToLandAction {

    private static final double NAVIGATION_SPEED = 1.0;

    /** How often the shore search and re-path run: once a second, as SwimToShoreAction. */
    private static final int REPATH_INTERVAL_TICKS = 20;

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var target = xenomorph.getTarget();

        if (target == null) {
            return Action.Signal.ABORT;
        }

        // Out of lava counts as landed too, for nether strains that swim in it.
        if (xenomorph.onGround() && !xenomorph.isInWater() && !(xenomorph.isNetherAfflicted() && xenomorph.isInLava())) {
            return Action.Signal.CONTINUE;
        }

        var landPos = findAdjacentLandPosition(xenomorph);

        if (landPos != null) {
            xenomorph.setPos(landPos.getX() + 0.5, landPos.getY(), landPos.getZ() + 0.5);
            return Action.Signal.CONTINUE;
        }

        // The shore search (heightmap rings) and the re-path are once a second, as in SwimToShoreAction: every tick, a
        // xeno swimming toward a target on land re-searched and restarted its path 20 times a second. The navigator
        // keeps steering in between.
        if (xenomorph.tickCount % REPATH_INTERVAL_TICKS != 0 && xenomorph.getNavigation().getPath() != null) {
            return Action.Signal.CONTINUE;
        }

        // No adjacent land: head for the nearest shore (same search as SWIM_TO_SHORE). A ground navigator can't path
        // from water to a target on land, so pathing at the target here just paddles on the spot.
        var shore = SwimToShoreAction.findNearestDrySurface(
            xenomorph,
            SwimToShoreAction.SHORE_SEARCH_RADIUS,
            SwimToShoreAction.SHORE_SEARCH_STEP
        );

        if (shore != null) {
            xenomorph.getLookControl().setLookAt(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5);
            xenomorph.getNavigation().moveTo(shore.getX() + 0.5, shore.getY(), shore.getZ() + 0.5, NAVIGATION_SPEED);
            return Action.Signal.CONTINUE;
        }

        // No shore in range (open water): swim straight at the target.
        xenomorph.getLookControl().setLookAt(target);
        xenomorph.getNavigation().moveTo(target, NAVIGATION_SPEED);

        return Action.Signal.CONTINUE;
    }

    private static @Nullable BlockPos findAdjacentLandPosition(Xenomorph xenomorph) {
        var pos = xenomorph.blockPosition();
        var level = xenomorph.level();
        // Full standing height: the box is shrunk while under water and grows back on landing.
        var mobHeight = (int) Math.ceil(
            com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(xenomorph)
        );

        for (var direction : Direction.Plane.HORIZONTAL) {
            var candidate = pos.relative(direction);

            if (isWalkable(level, candidate, mobHeight)) {
                return candidate;
            }

            var candidateAbove = candidate.above();

            if (isWalkable(level, candidateAbove, mobHeight)) {
                return candidateAbove;
            }
        }

        return null;
    }

    private static boolean isWalkable(Level level, BlockPos feetPos, int entityHeight) {
        var groundState = level.getBlockState(feetPos.below());

        if (!groundState.isSolid() || groundState.liquid()) {
            return false;
        }

        for (int i = 0; i < entityHeight; i++) {
            var blockState = level.getBlockState(feetPos.above(i));

            if (blockState.isSolid() || blockState.liquid()) {
                return false;
            }
        }

        return true;
    }

    private SwimToLandAction() {
        throw new UnsupportedOperationException();
    }
}
