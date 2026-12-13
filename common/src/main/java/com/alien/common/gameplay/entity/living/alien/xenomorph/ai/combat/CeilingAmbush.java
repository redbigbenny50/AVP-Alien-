package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Ceiling ambush in crowded corridors. A ceiling-climbing caste whose target already has at least two other xenos on it
 * (within 4 blocks), under a 3-5 block ceiling with walls close on both sides, rolls once per target with a 1 in 3
 * chance (at most two ambushers per target). An ambusher holds the ceiling beside the prey, strikes down with crawl
 * attacks ({@link Xenomorph#canMeleeReach}) and drops onto the prey once it is directly below. It gives up if it can't
 * get up within 200 ticks. Checked once a second, staggered.
 */
public final class CeilingAmbush {

    private static final int CHECK_INTERVAL_TICKS = 20;

    private static final double CROWD_RADIUS = 4.0;

    private static final int MIN_CROWD = 2;

    private static final int MAX_AMBUSHERS_PER_TARGET = 2;

    private static final float AMBUSH_CHANCE = 1.0F / 3.0F;

    private static final int MIN_CEILING_HEIGHT = 3;

    private static final int MAX_CEILING_HEIGHT = 5;

    /** How close the walls must be on both sides, in blocks, for the space to count as a corridor. */
    private static final int CORRIDOR_HALF_WIDTH = 2;

    /** How far from the prey, horizontally, the ceiling hold is taken. */
    private static final double HOLD_OFFSET = 1.5;

    /** Directly underneath: the prey's centre within this many blocks of the ambusher's, horizontally. */
    private static final double DROP_RADIUS = 0.9;

    private static final int CLIMB_GIVE_UP_TICKS = 200;

    private final Xenomorph xenomorph;

    /** The target this xenomorph has already rolled for (entity id), or -1. */
    private int decidedTargetId = -1;

    /** The target being ambushed (entity id), or -1 when not ambushing. */
    private int ambushTargetId = -1;

    private int ambushStartedAt;

    private @Nullable BlockPos hold;

    public CeilingAmbush(Xenomorph xenomorph) {
        this.xenomorph = xenomorph;
    }

    /** {@return whether this xenomorph is taking, or holding, the ceiling against its target} */
    public boolean isActive() {
        return ambushTargetId != -1;
    }

    /**
     * {@return the point to move to instead of the prey while the ambush is on, or null} The navigator aims at the hold
     * itself, not the floor under it.
     */
    public @Nullable Vec3 aimPoint() {
        return hold == null ? null : Vec3.atBottomCenterOf(hold);
    }

    /** Server, once per tick, after the climb permission is updated. */
    public void tick() {
        var target = xenomorph.getTarget();

        if (target == null || !target.isAlive()) {
            decidedTargetId = -1;
            end();
            return;
        }

        if (isActive()) {
            tickActive(target);
        } else if (
            decidedTargetId != target.getId()
                && (xenomorph.tickCount + xenomorph.getId()) % CHECK_INTERVAL_TICKS == 0
        ) {
            tryDecide(target);
        }

        // Aim at the hold itself for the whole ambush; otherwise a re-plan aims at the floor under it and brings the
        // xeno back down. No-op unless it changes.
        xenomorph.getPathNavigator().setSurfaceGoalPreferred(isActive());
    }

    private void tickActive(LivingEntity target) {
        if (target.getId() != ambushTargetId || !xenomorph.isSurfaceClimbCapableNow()) {
            end();
            return;
        }

        // The prey moves: keep the hold over its current spot, re-picked once a second.
        if ((xenomorph.tickCount + xenomorph.getId()) % CHECK_INTERVAL_TICKS == 0) {
            var ceiling = ceilingAbove(target);

            if (ceiling == null) {
                end(); // out of the corridor: fight on the ground
                return;
            }

            hold = holdFor(target, ceiling);
        }

        if (onCeiling()) {
            var dx = target.getX() - xenomorph.getX();
            var dz = target.getZ() - xenomorph.getZ();

            if (dx * dx + dz * dz <= DROP_RADIUS * DROP_RADIUS && target.getY() < xenomorph.getY()) {
                drop(target);
            }

            return;
        }

        if (!xenomorph.isClimbingSurface() && xenomorph.tickCount - ambushStartedAt > CLIMB_GIVE_UP_TICKS) {
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(xenomorph, "ceiling ambush: gave up, never got up");
            end(); // never got up: fight on the ground
        }
    }

    private void tryDecide(LivingEntity target) {
        if (!xenomorph.climbsCeilings() || !xenomorph.isSurfaceClimbCapableNow()) {
            decidedTargetId = target.getId(); // this caste never takes the ceiling
            return;
        }

        var ceiling = ceilingAbove(target);

        if (ceiling == null || !isCorridor(target)) {
            return; // not a tight space (yet): ask again in a second
        }

        var crowd = 0;
        var ambushers = 0;

        for (
            var other : xenomorph.level()
                .getEntitiesOfClass(
                    Xenomorph.class,
                    target.getBoundingBox().inflate(CROWD_RADIUS),
                    other -> other != xenomorph && other.isAlive() && other.getTarget() == target
                )
        ) {
            crowd++;

            if (other.getCeilingAmbush().ambushTargetId == target.getId()) {
                ambushers++;
            }
        }

        if (crowd < MIN_CROWD || ambushers >= MAX_AMBUSHERS_PER_TARGET) {
            return; // not crowded yet, or the slots are taken: ask again
        }

        // Roll once per target.
        decidedTargetId = target.getId();

        if (xenomorph.getRandom().nextFloat() >= AMBUSH_CHANCE) {
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(xenomorph, "ceiling ambush: rolled no");
            return;
        }

        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(
            xenomorph,
            "ceiling ambush: taking the ceiling (crowd " + crowd + ", ambushers " + ambushers + ")"
        );

        ambushTargetId = target.getId();
        ambushStartedAt = xenomorph.tickCount;
        hold = holdFor(target, ceiling);
    }

    private void drop(LivingEntity target) {
        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(xenomorph, "ceiling ambush: dropping on its prey");
        SurfaceClimbController.detach(xenomorph);

        var dx = target.getX() - xenomorph.getX();
        var dz = target.getZ() - xenomorph.getZ();
        xenomorph.setDeltaMovement(dx * 0.3, -0.3, dz * 0.3);
        end();
    }

    private void end() {
        ambushTargetId = -1;
        hold = null;
    }

    private boolean onCeiling() {
        return xenomorph.isClimbingSurface() && xenomorph.blib$getSurfaceClimbState().isOnCeiling();
    }

    /**
     * {@return the hold: under the ceiling, on the ambusher's side of the prey} As far below the ceiling as the caste
     * is tall when lying flat (at least one block), so big castes like the predalien still fit.
     */
    private BlockPos holdFor(LivingEntity target, int ceilingY) {
        var away = new Vec3(xenomorph.getX() - target.getX(), 0.0, xenomorph.getZ() - target.getZ());
        away = away.lengthSqr() < 1.0E-4 ? new Vec3(1.0, 0.0, 0.0) : away.normalize();

        var flat = xenomorph.getType().getDimensions().height() * xenomorph.getScale()
            * com.alien.common.gameplay.entity.living.alien.Alien.CRAWL_HEIGHT_SCALE;
        var under = Math.max(1, (int) Math.ceil(flat));

        return BlockPos.containing(
            target.getX() + away.x * HOLD_OFFSET,
            ceilingY - under,
            target.getZ() + away.z * HOLD_OFFSET
        );
    }

    /** {@return the Y of a ceiling 3-5 blocks over the prey's feet, or null} */
    private @Nullable Integer ceilingAbove(LivingEntity target) {
        var level = xenomorph.level();
        var feet = target.blockPosition();
        var cursor = new BlockPos.MutableBlockPos();

        for (var height = 1; height <= MAX_CEILING_HEIGHT; height++) {
            cursor.set(feet.getX(), feet.getY() + height, feet.getZ());

            if (!level.getBlockState(cursor).getCollisionShape(level, cursor).isEmpty()) {
                return height >= MIN_CEILING_HEIGHT ? cursor.getY() : null;
            }
        }

        return null;
    }

    /** {@return whether there are walls close on both sides of the prey along one axis} */
    private boolean isCorridor(LivingEntity target) {
        var head = target.blockPosition().above();

        return (wallWithin(head, 1, 0) && wallWithin(head, -1, 0)) || (wallWithin(head, 0, 1) && wallWithin(head, 0, -1));
    }

    private boolean wallWithin(BlockPos from, int dx, int dz) {
        var level = xenomorph.level();
        var cursor = new BlockPos.MutableBlockPos();

        for (var step = 1; step <= CORRIDOR_HALF_WIDTH; step++) {
            cursor.set(from.getX() + dx * step, from.getY(), from.getZ() + dz * step);

            if (!level.getBlockState(cursor).getCollisionShape(level, cursor).isEmpty()) {
                return true;
            }
        }

        return false;
    }
}
