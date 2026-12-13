package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.action;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostSensors;
import com.alien.common.gameplay.hive.party.HostCaptureRules;
import com.alien.common.gameplay.hive.party.HostCaptureTask;
import com.alien.common.gameplay.hive.party.HostClaims;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.action.Action;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Walk to a viable host and grab it. Movement must be a GOAP action holding the MOVE mask, like the egg haul;
 * {@code HostCaptureTask} only does the grab and the vent hand-off.
 */
public final class CaptureHostAction {

    private CaptureHostAction() {}

    /**
     * How much faster than its quarry the drone travels: enough to close the gap, not enough to look like teleporting.
     */
    private static final double OVERTAKE_MARGIN = 1.12;

    /** An unhurried approach for prey that isn't going anywhere. */
    private static final double STALK_SPEED = 0.7;

    /** Never slower than this once actually pursuing, and never so fast it looks like teleporting. */
    private static final double MIN_CHASE_SPEED = 0.7;

    private static final double MAX_CHASE_SPEED = 1.6;

    /** Vanilla sprinting is a flat +30% on top of walking speed. */
    private static final double SPRINT_MULTIPLIER = 1.3;

    /** Close enough to seize the host. */
    private static final double GRAB_RANGE_SQUARED = 2.0 * 2.0;

    /** Ticks of unbroken NO_PATH before a drone accepts that it simply cannot get to this one. */
    private static final int NO_PATH_PATIENCE_TICKS = 100;

    /** Consecutive failed pathfinds per captor. */
    private static final Map<Xenomorph, Integer> FAILED_PATH_TICKS = new WeakHashMap<>();

    /**
     * Distance-based stall net. A quarry on an unreachable shelf keeps the navigator MOVING to the cliff edge forever,
     * which never trips the NO_PATH counter. A chase that hasn't closed by {@link #PROGRESS_EPSILON_SQUARED} within
     * {@link #STALL_TIMEOUT_TICKS} is written off like a NO_PATH.
     */
    private static final Map<Xenomorph, ChaseProgress> CHASE_PROGRESS = new WeakHashMap<>();

    /** A chase that has not gotten closer in this long is pinned at an obstacle, whatever the navigator claims. */
    private static final long STALL_TIMEOUT_TICKS = 600L;

    /** "Meaningfully improved": at least ~3 blocks closer, so a wandering quarry's jitter never counts as progress. */
    private static final double PROGRESS_EPSILON_SQUARED = 9.0D;

    /** Best distance achieved toward one specific quarry, and when it last improved. */
    private record ChaseProgress(
        java.util.UUID targetId,
        double bestDistSquared,
        long lastProgressGameTime
    ) {}

    /**
     * Before writing off a stalled quarry, try the ducts: if a hive vent is within
     * {@link #DUCT_TO_QUARRY_RANGE_SQUARED} of the quarry and the hunter is in its territory or near a vent, it ducts
     * there and the chase restarts. One duct per quarry.
     */
    private static final Map<Xenomorph, java.util.UUID> DUCTED_FOR_QUARRY = new WeakHashMap<>();

    /** A vent this close to the quarry counts as "on its shelf". */
    private static final double DUCT_TO_QUARRY_RANGE_SQUARED = 16.0 * 16.0;

    /** The hunter must be plausibly on the network: within territory, or this close to any of its hive's vents. */
    private static final double DUCT_ENTRY_RANGE_SQUARED = 32.0 * 32.0;

    /** How long a chosen quarry is kept before the full scan runs again. */
    private static final int QUARRY_RESCAN_TICKS = 10;

    private record KeptQuarry(
        java.lang.ref.WeakReference<LivingEntity> target,
        int tick
    ) {}

    private static final Map<Xenomorph, KeptQuarry> QUARRY = new WeakHashMap<>();

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();

        // The quarry is kept and re-checked cheaply each tick; the full scan (a 65-block entity search and claim
        // filters) reruns every QUARRY_RESCAN_TICKS or when the kept one stops being valid. Scanning every tick, each
        // hunting drone did that search 20 times a second, and its pick could flip between ticks.
        var kept = QUARRY.get(xenomorph);
        LivingEntity target = null;
        if (
            kept != null
                && xenomorph.tickCount - kept.tick() < QUARRY_RESCAN_TICKS
                && kept.target().get() instanceof LivingEntity held
                && held.isAlive()
                && !held.isPassenger()
                && !HostClaims.isClaimedByOther(held, xenomorph)
        ) {
            target = held;
        }
        if (target == null) {
            target = HostSensors.findCaptureTarget(xenomorph);
            if (target == null) {
                QUARRY.remove(xenomorph);
                return Action.Signal.ABORT; // nothing worth taking any more
            }
            QUARRY.put(xenomorph, new KeptQuarry(new java.lang.ref.WeakReference<>(target), xenomorph.tickCount));
        }
        if (!HostCaptureRules.isCapturable(xenomorph, target)) {
            return Action.Signal.ABORT; // it healed, got implanted, or someone else took it
        }

        // Call dibs, and keep calling it; the claim lapses on its own, so an interrupted pursuit never reserves a host
        // forever.
        HostClaims.claim(target, xenomorph);

        if (xenomorph.distanceToSqr(target) <= GRAB_RANGE_SQUARED) {
            // Ask about room again on the grab tick: a kept quarry skips the scan's check for up to
            // QUARRY_RESCAN_TICKS,
            // and another drone may have just taken the last spot.
            if (xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                var deliveryLarder = com.alien.common.gameplay.hive.party.HostLarder.deliveryLocation(xenomorph);

                if (
                    deliveryLarder != null
                        && !com.alien.common.gameplay.hive.party.HostLarder.hasRoomFor(serverLevel, deliveryLarder, xenomorph)
                ) {
                    HostClaims.release(target);
                    QUARRY.remove(xenomorph);
                    return Action.Signal.ABORT;
                }
            }
            HostClaims.release(target); // it is on our back now; the passenger check guards it from here
            CHASE_PROGRESS.remove(xenomorph);
            FAILED_PATH_TICKS.remove(xenomorph);
            DUCTED_FOR_QUARRY.remove(xenomorph);
            if (!HostCaptureTask.capture(xenomorph, target)) {
                // It would not mount (see HostCaptureTask.capture): write it off like unreachable quarry rather than
                // re-grabbing every tick.
                giveUpOnQuarry(context, xenomorph, target);
                return Action.Signal.ABORT;
            }
            // This host now has a spot spoken for: the next drone's "is there room" counts it (HostLarder).
            var larder = com.alien.common.gameplay.hive.party.HostLarder.deliveryLocation(xenomorph);

            if (larder != null) {
                com.alien.common.gameplay.hive.party.HostLarder.noteCarrying(xenomorph, larder);
            }

            // Action.Signal has no FINISHED: the IS_CARRYING_HOST effect flips and the planner moves on.
            return Action.Signal.CONTINUE;
        }

        xenomorph.getLookControl().setLookAt(target, 30.0F, 30.0F);

        // Final copy for the lambda below (target is assigned in two places above).
        var quarry = target;

        // Run it down at combat speed and lead the target: path to where it is going, not where it is.
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/CaptureHostAction",
            () -> NeoMoveToPosAction.perform(
                context,
                // A quarry deep inside the hive is reached through the ducts when shorter; the aim point is steady
                // (ChaseTarget).
                com.alien.common.gameplay.hive.vent.DuctRouting.stepToward(
                    xenomorph,
                    com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseTarget
                        .steady(xenomorph, quarry, interceptPoint(xenomorph, quarry))
                ),
                chaseSpeedFor(xenomorph, quarry)
            )
        );

        if (xenomorph.tickCount % 60 == 0) {
            // Debug, not info: every hunting drone hits this every few seconds.
            com.alien.Alien.LOGGER.debug(
                "[hostdbg] CAPTURE: me={} quarry={} at {} distSq={} move={} navDone={} onGround={}",
                xenomorph.blockPosition(),
                target.getType().getDescriptionId(),
                target.blockPosition(),
                String.format("%.1f", xenomorph.distanceToSqr(target)),
                result,
                xenomorph.getNavigation().isDone(),
                xenomorph.onGround()
            );
        }

        // Never abort on a failed path: the planner would re-plan and abort forever while the drone stood still. But an
        // unreachable host must not pin it for life either, so give up on the host, not on hunting.
        switch (result) {
            case MOVING, FINISHED -> FAILED_PATH_TICKS.remove(xenomorph);
            default -> {
                var failed = FAILED_PATH_TICKS.merge(xenomorph, 1, Integer::sum);
                if (failed >= NO_PATH_PATIENCE_TICKS) {
                    if (!tryDuctToQuarry(xenomorph, target)) {
                        giveUpOnQuarry(context, xenomorph, target);
                    } else {
                        FAILED_PATH_TICKS.remove(xenomorph);
                        CHASE_PROGRESS.remove(xenomorph);
                    }
                    return Action.Signal.CONTINUE;
                }
            }
        }
        // Distance-based stall net: MOVING at a cliff edge is not progress. See CHASE_PROGRESS.
        var distanceSquared = xenomorph.distanceToSqr(target);
        var gameTime = xenomorph.level().getGameTime();
        var progress = CHASE_PROGRESS.get(xenomorph);
        if (
            progress == null
                || !progress.targetId().equals(target.getUUID())
                || distanceSquared <= progress.bestDistSquared() - PROGRESS_EPSILON_SQUARED
        ) {
            CHASE_PROGRESS.put(xenomorph, new ChaseProgress(target.getUUID(), distanceSquared, gameTime));
        } else if (gameTime - progress.lastProgressGameTime() >= STALL_TIMEOUT_TICKS) {
            if (!tryDuctToQuarry(xenomorph, target)) {
                giveUpOnQuarry(context, xenomorph, target);
            } else {
                FAILED_PATH_TICKS.remove(xenomorph);
                CHASE_PROGRESS.remove(xenomorph);
            }
        }

        return Action.Signal.CONTINUE;
    }

    /**
     * Try the duct network before giving up: teleport to the hive vent nearest the quarry if one sits on its shelf.
     * True = ducted (chase restarts from the vent); false = the network doesn't reach, write it off.
     */
    private static boolean tryDuctToQuarry(Xenomorph xenomorph, LivingEntity target) {
        if (target.getUUID().equals(DUCTED_FOR_QUARRY.get(xenomorph))) {
            return false; // already ducted for this prey - the vent didn't help
        }
        if (!(xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return false;
        }
        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.findNearestInDim(
            serverLevel.dimension(),
            xenomorph.blockPosition()
        );
        if (location == null) {
            return false;
        }
        var vents = com.alien.common.gameplay.hive.party.PartyVentUtil.findSurfaceVents(serverLevel, location);
        if (vents.isEmpty()) {
            return false;
        }
        net.minecraft.core.BlockPos ventNearQuarry = null;
        var bestDist = DUCT_TO_QUARRY_RANGE_SQUARED;
        var onNetwork = location.claimedChunks().contains(new net.minecraft.world.level.ChunkPos(xenomorph.blockPosition()));
        for (var vent : vents) {
            var toQuarry = target.distanceToSqr(vent.getX() + 0.5, vent.getY() + 0.5, vent.getZ() + 0.5);
            if (toQuarry <= bestDist) {
                bestDist = toQuarry;
                ventNearQuarry = vent;
            }
            if (
                !onNetwork
                    && xenomorph.distanceToSqr(vent.getX() + 0.5, vent.getY() + 0.5, vent.getZ() + 0.5) <= DUCT_ENTRY_RANGE_SQUARED
            ) {
                onNetwork = true;
            }
        }
        if (ventNearQuarry == null || !onNetwork) {
            return false;
        }
        var emerge = com.alien.common.gameplay.hive.party.PartyVentUtil.surfaceEmergeSpot(serverLevel, ventNearQuarry);
        var landing = emerge != null ? emerge : ventNearQuarry.above();
        xenomorph.teleportTo(landing.getX() + 0.5, landing.getY(), landing.getZ() + 0.5);
        DUCTED_FOR_QUARRY.put(xenomorph, target.getUUID());
        com.alien.Alien.LOGGER.info(
            "[hostdbg] ducted through vent {} to reach quarry {} at {} - chase restarting",
            ventNearQuarry,
            target.getType().getDescriptionId(),
            target.blockPosition()
        );
        return true;
    }

    /**
     * Write this quarry off as unreachable and clear both stall trackers - the sensor hands the drone a different host
     * next tick. Give up on the HOST, never on hunting.
     */
    private static void giveUpOnQuarry(Action.Context context, Xenomorph xenomorph, LivingEntity target) {
        FAILED_PATH_TICKS.remove(xenomorph);
        CHASE_PROGRESS.remove(xenomorph);
        HostClaims.writeOffUnreachable(target, xenomorph);
        NeoMoveToPosAction.onFinish(context);
        com.alien.Alien.LOGGER.info(
            "[hostdbg] gave up on unreachable quarry {} at {} - looking for another",
            target.getType().getDescriptionId(),
            target.blockPosition()
        );
    }

    /**
     * Match the quarry's pace plus a small margin, from its actual movement and attributes: stalk a grazing animal at
     * {@link #STALK_SPEED}, jog down a fleeing villager, and run hard after a sprinting player.
     */
    private static double chaseSpeedFor(Xenomorph xenomorph, LivingEntity target) {
        // Not actually running away? Walk it down. No need for a spectacle.
        // Known movement, not delta movement: a player's server-side delta movement stays near zero while they walk.
        var movement = target.getKnownMovement();
        var horizontal = new Vec3(movement.x, 0.0, movement.z);
        if (horizontal.length() < 0.02) {
            return STALK_SPEED;
        }

        var chaserSpeed = xenomorph.getAttributeValue(Attributes.MOVEMENT_SPEED);
        if (chaserSpeed < 0.01) {
            return MAX_CHASE_SPEED;
        }

        var targetSpeed = target.getAttributeValue(Attributes.MOVEMENT_SPEED);
        if (target.isSprinting()) {
            targetSpeed *= SPRINT_MULTIPLIER;
        }

        var needed = (targetSpeed / chaserSpeed) * OVERTAKE_MARGIN;
        return Math.clamp(needed, MIN_CHASE_SPEED, MAX_CHASE_SPEED);
    }

    /**
     * Where the host WILL be, not where it is: project its horizontal velocity over the time we need to reach it.
     * Chasing a fleeing target's current position means always arriving where it just left.
     */
    private static Vec3 interceptPoint(Xenomorph xenomorph, LivingEntity target) {
        var targetPos = target.position();
        // Known movement: for a player this is the last step their client sent (delta movement is near zero there).
        var velocity = target.getKnownMovement();
        var horizontal = new Vec3(velocity.x, 0.0, velocity.z);
        if (horizontal.length() < 0.01) {
            return targetPos; // standing still - no need to lead it
        }
        var chaserSpeed = xenomorph.getAttributeValue(Attributes.MOVEMENT_SPEED);
        if (chaserSpeed < 0.01) {
            return targetPos;
        }
        var ticksToArrive = xenomorph.distanceTo(target) / chaserSpeed;
        var lead = horizontal.scale(ticksToArrive);
        // Capped, as the combat intercept is: a far-off running player would otherwise be led dozens of blocks ahead.
        if (lead.lengthSqr() > MAX_INTERCEPT_LEAD * MAX_INTERCEPT_LEAD) {
            lead = lead.normalize().scale(MAX_INTERCEPT_LEAD);
        }
        return targetPos.add(lead);
    }

    /** Furthest ahead of the quarry the chase will aim, in blocks. */
    private static final double MAX_INTERCEPT_LEAD = 16.0;

    public static void onFinish(Action.Context<? extends Xenomorph> context) {
        NeoMoveToPosAction.onFinish(context);
    }
}
