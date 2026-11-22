package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Nov 9 - THE CEILING AMBUSH. [stated] "if theres multiple xenos attacking in a tight space like hive corridors some
 * will choose to climb onto ceiling to attack also", with the rulings: a mix - strike down from the ceiling, and drop
 * onto the prey when it is directly underneath; one in three of the crowded attackers, at most two per target;
 * walls-only castes stay on the ground.
 * <p>
 * <b>When.</b> A ceiling-climbing caste attacking a target that at least two other xenomorphs are already attacking
 * within {@value #CROWD_RADIUS} blocks, in a tight space - a ceiling {@value #MIN_CEILING_HEIGHT} to
 * {@value #MAX_CEILING_HEIGHT} blocks over the prey's feet and walls close on both sides along one axis (a corridor or
 * tunnel). In the open nobody does it.
 * </p>
 * <p>
 * <b>Once per fight.</b> Each xenomorph rolls once per target, the first time the corridor is crowded and there is a
 * free slot - not every tick - so nothing flickers up and down. A failed roll stays failed for that target.
 * </p>
 * <p>
 * <b>What it does.</b> It takes a hold on the ceiling about a block and a half from the prey, on its own side, and
 * strikes down with its crawl attacks from there ({@link Xenomorph#canMeleeReach}). The moment the prey is directly
 * underneath, it lets go and drops on it, and fights on from the ground. It gives up the climb after
 * {@value #CLIMB_GIVE_UP_TICKS} ticks if it never got up.
 * </p>
 * <p>
 * <b>Cost.</b> One check a second, staggered, and only for a xenomorph already fighting with no decision made for this
 * target: a few block reads for the corridor test and one entity query for the crowd.
 * </p>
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
     * {@return the point to move to instead of the prey while the ambush is on, or null} The ceiling hold; the
     * navigator is told to aim at the hold itself, not the floor under it.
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

        // Aim at the hold itself for the whole ambush - on the ceiling too: with this off, a re-plan toward the hold
        // would aim at the floor under it and bring the xeno straight back down. A no-op unless it changes.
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

        // The roll, once per target.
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
     * {@return the hold: under the ceiling, on the ambusher's side of the prey}
     * <p>
     * Nov 13 - as far under the ceiling as this caste is thick lying flat: one block for a body two blocks tall, two
     * for the predalien (four tall, two flat). One block under was no hold at all for it.
     * </p>
     */
    private BlockPos holdFor(LivingEntity target, int ceilingY) {
        var away = new Vec3(xenomorph.getX() - target.getX(), 0.0, xenomorph.getZ() - target.getZ());
        away = away.lengthSqr() < 1.0E-4 ? new Vec3(1.0, 0.0, 0.0) : away.normalize();

        var flat = xenomorph.getType().getDimensions().height() * com.alien.common.gameplay.entity.living.alien.Alien.CRAWL_HEIGHT_SCALE;
        var under = Math.max(1, (int) Math.ceil(flat));

        return BlockPos.containing(
            target.getX() + away.x * HOLD_OFFSET,
            ceilingY - under,
            target.getZ() + away.z * HOLD_OFFSET
        );
    }

    /**
     * {@return the Y of the ceiling block {@value #MIN_CEILING_HEIGHT}-{@value #MAX_CEILING_HEIGHT} over the prey, or
     * null}
     */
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
