package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.action;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.InteriorSweepDuty;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.HostCaptureTask;
import com.alien.common.gameplay.hive.party.HostLarder;
import com.alien.common.gameplay.hive.party.PartyVentUtil;
import com.alien.common.gameplay.hive.structure.HostChamberSlots;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.gameplay.hive.vent.VentPlacement;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.action.Action;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Carries a captured host to the nearest surface vent (or an interior vent when already inside) and ducts it into a
 * free host-chamber spot. Paths to the standable spot beside the vent ({@link HiveVents#emergencePosNear}), since vents
 * sit in walls. With the chamber full, the carrier goes inside to wait ({@code waitInsideForRoom}). Stall reasons are
 * logged, throttled per carrier ({@code stall}).
 */
public final class DeliverHostAction {

    private DeliverHostAction() {}

    /** A carrier may use a vent from ANY side within this many blocks on each axis (a box, not a sphere). */
    private static final int VENT_USE_RANGE = 2;

    /** Close enough to the chamber spot to web the host into it. */
    private static final double CHAMBER_REACH_SQUARED = 2.5 * 2.5;

    /** A carrier writes at most one stall line in this long, whatever the reasons. */
    private static final long STALL_LOG_GAP_TICKS = 100L;

    /** The SAME reason from the same carrier is written again only after this long: once a minute. */
    private static final long STALL_LOG_REPEAT_TICKS = 1200L;

    /** The last stall reason each carrier wrote, and when. */
    private static final Map<Entity, StallNote> LAST_STALL = new WeakHashMap<>();

    private record StallNote(
        String reason,
        long gameTime
    ) {}

    /** Game time before which each carrier may not try again to go inside to wait. */
    private static final Map<Entity, Long> WAIT_INSIDE_NOT_BEFORE = new WeakHashMap<>();

    /** A carrier that went in to wait does not do it again for this long, so one that ends up outside cannot loop. */
    private static final long WAIT_INSIDE_COOLDOWN_TICKS = 1200L;

    /** A carrier that found no way in looks again after this long, not every tick (the look sorts the hive's vents). */
    private static final long WAIT_INSIDE_RETRY_TICKS = 200L;

    /**
     * Vents this carrier couldn't reach. A vent counted as near-surface by its own column can still sit below the
     * carrier's ground, so fail once, write it off, and try the next nearest.
     */
    private static final Map<Entity, Set<BlockPos>> UNREACHABLE_VENTS = new WeakHashMap<>();

    /**
     * Last-resort warp: a carrier that hasn't closed distance on its hive centre for a minute ducts the host straight
     * into the chamber and follows it. Vent write-offs and pacing at a wall don't reset the clock.
     */
    private static final Map<Entity, DeliveryProgress> DELIVERY_PROGRESS = new WeakHashMap<>();

    /** A minute without closing on home means no clear path. */
    private static final long WARP_FALLBACK_TICKS = 1200L;

    /** Must get about 3 blocks closer to home to count as progress. */
    private static final double DELIVERY_PROGRESS_EPSILON_SQUARED = 9.0D;

    private record DeliveryProgress(
        double bestDistSquared,
        long lastProgressGameTime
    ) {}

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();

        var carried = HostCaptureTask.carriedHost(xenomorph);
        if (carried == null) {
            DELIVERY_PROGRESS.remove(xenomorph);
            return Action.Signal.ABORT; // Lost it (rescued, killed, escaped), or the warp delivered it.
        }
        if (!carried.isAlive()) {
            carried.stopRiding();
            return Action.Signal.ABORT;
        }
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return Action.Signal.CONTINUE;
        }

        // The hive that sent this drone's party, else the nearest: the same answer every room check uses, so a host is
        // never taken for one hive and carried to another.
        var location = HostLarder.deliveryLocation(xenomorph);
        if (location == null) {
            stall(xenomorph, "no hive location resolved - cannot deliver the host");
            return Action.Signal.CONTINUE;
        }

        // Reserve a spot for this host every tick (not only at the grab), so a carrier loaded mid-haul counts too.
        HostLarder.noteCarrying(xenomorph, location);

        // The warp clock guards both legs (outside-to-vent and inside-to-chamber).
        var centerPos = location.centerPos();
        var homeDistSquared = xenomorph.distanceToSqr(centerPos.getX() + 0.5, centerPos.getY(), centerPos.getZ() + 0.5);
        var gameTime = serverLevel.getGameTime();
        var progress = DELIVERY_PROGRESS.get(xenomorph);
        if (progress == null || homeDistSquared <= progress.bestDistSquared() - DELIVERY_PROGRESS_EPSILON_SQUARED) {
            DELIVERY_PROGRESS.put(xenomorph, new DeliveryProgress(homeDistSquared, gameTime));
        } else if (gameTime - progress.lastProgressGameTime() >= WARP_FALLBACK_TICKS) {
            HostCaptureTask.deliverToHostChamber(xenomorph, carried, serverLevel, location);
            if (HostCaptureTask.carriedHost(xenomorph) == null) {
                // Delivered: the carrier follows through the duct and reappears at the hive centre.
                var centerChunk = new net.minecraft.world.level.ChunkPos(centerPos);
                xenomorph.teleportTo(
                    centerChunk.getMiddleBlockX() + 0.5,
                    location.throneFloorY(serverLevel) + 1, // Throne floor, not hiveFloorY (which is inside rock in
                                                            // build-free hives).
                    centerChunk.getMiddleBlockZ() + 0.5
                );
                NeoMoveToPosAction.onFinish(context);
                DELIVERY_PROGRESS.remove(xenomorph);
                UNREACHABLE_VENTS.remove(xenomorph);
                com.alien.Alien.LOGGER.info(
                    "Host delivery: carrier stranded {}s without progress - WARPED host into the chamber at {}",
                    WARP_FALLBACK_TICKS / 20L,
                    location.id()
                );
            } else {
                // No free chamber spot yet: keep holding and give it another minute before retrying.
                DELIVERY_PROGRESS.put(xenomorph, new DeliveryProgress(homeDistSquared, gameTime));
                // Hold inside the hive beside the host chamber, not wherever it is stranded.
                if (waitInsideForRoom(xenomorph, serverLevel, location, xenomorph.blockPosition())) {
                    NeoMoveToPosAction.onFinish(context); // Whatever route it was on led somewhere else.
                } else {
                    stall(xenomorph, "stranded with the host and no free chamber spot - holding until one opens");
                }
            }
            return Action.Signal.CONTINUE;
        }
        // Already inside the hive: walk straight to the chamber rather than out to a surface vent and back.
        if (InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            return deliverFromInside(context, xenomorph, carried, serverLevel, location);
        }

        var vent = nearestSurfaceVent(serverLevel, location, xenomorph);
        if (vent == null) {
            var writtenOff = UNREACHABLE_VENTS.get(xenomorph);
            if (writtenOff != null && !writtenOff.isEmpty()) {
                // Every vent written off: the world may have changed, so forget the failures and start over.
                stall(xenomorph, "every near-surface vent was unreachable - retrying them all");
                writtenOff.clear();
                return Action.Signal.CONTINUE;
            }
            stall(xenomorph, "no near-surface vent to carry the host to - holding it");
            return Action.Signal.CONTINUE; // No way in yet: keep hold of the host.
        }

        // The vent block itself is unreachable (in a wall or resin collar): walk to the standable spot beside it.
        var approach = HiveVents.emergencePosNear(serverLevel, vent);
        var approachPos = approach != null ? approach : vent;
        var ventTarget = Vec3.atBottomCenterOf(approachPos);

        // Arrival is tested against the spot we pathed to (which can be out of VENT_USE_RANGE of the vent), or being
        // within use range of the vent itself.
        if (isAt(xenomorph, approachPos) || isAtVent(xenomorph, vent)) {
            NeoMoveToPosAction.onFinish(context);
            UNREACHABLE_VENTS.remove(xenomorph);

            // At the vent with nowhere to put the host: the hand-off can't happen, so go inside to wait instead.
            if (HostLarder.freeSpots(serverLevel, location) <= 0) {
                if (!waitInsideForRoom(xenomorph, serverLevel, location, vent)) {
                    stall(
                        xenomorph,
                        "at the vent at " + vent + " but the host chamber has no free spot (full, or its chunk is not"
                            + " loaded) - holding the host here until one opens"
                    );
                }

                return Action.Signal.CONTINUE;
            }

            HostCaptureTask.deliverToHostChamber(xenomorph, carried, serverLevel, location);
            // Action.Signal has no FINISHED: the IS_CARRYING_HOST effect flips and the planner moves on.
            return Action.Signal.CONTINUE;
        }

        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/DeliverHostAction",
            () -> NeoMoveToPosAction.perform(context, ventTarget, 0.5)
        );
        return switch (result) {
            case MOVING, FINISHED -> Action.Signal.CONTINUE;
            default -> {
                // Can't path to this vent: write it off and try the next nearest next tick.
                UNREACHABLE_VENTS.computeIfAbsent(xenomorph, ignored -> new HashSet<>()).add(vent);
                NeoMoveToPosAction.onFinish(context);

                // A surface vent far above the carrier (stamped on a spire top) is unreachable for good: move it down
                // to where the carrier stands. This also heals vents already placed in existing worlds.
                maybeRelocateUnreachableVent(serverLevel, location, xenomorph, vent);

                stall(xenomorph, "cannot path to the vent at " + vent + " - writing it off, trying the next nearest");
                yield Action.Signal.CONTINUE;
            }
        };
    }

    /**
     * Delivery for a carrier already inside the hive: walk to the free chamber spot and web the host there. Paths to
     * the cell in front of the spot, since the spot itself is a web block in a wall.
     */
    private static Action.Signal deliverFromInside(
        Action.Context<? extends Xenomorph> context,
        Xenomorph xenomorph,
        net.minecraft.world.entity.LivingEntity carried,
        ServerLevel serverLevel,
        HiveLocation location
    ) {
        // Check the hive's room first: a count cached for a second (HostLarder).
        var spot = HostLarder.freeSpots(serverLevel, location) > 0
            ? HostChamberSlots.firstFreeSpot(serverLevel, location)
            : null;
        if (spot == null) {
            // The chamber filled up meanwhile: hold the host until a spot opens.
            NeoMoveToPosAction.onFinish(context);
            stall(xenomorph, "inside the hive but the host chamber has no free spot - holding the host until one opens");
            return Action.Signal.CONTINUE;
        }

        var approach = HostChamberSlots.eggDropFor(spot);
        var target = Vec3.atBottomCenterOf(approach);

        if (xenomorph.distanceToSqr(target) <= CHAMBER_REACH_SQUARED) {
            NeoMoveToPosAction.onFinish(context);
            HostCaptureTask.deliverToHostChamber(xenomorph, carried, serverLevel, location);
            return Action.Signal.CONTINUE;
        }

        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/DeliverHostAction",
            () -> NeoMoveToPosAction.perform(context, target, 0.5)
        );
        return switch (result) {
            case MOVING, FINISHED -> Action.Signal.CONTINUE;
            default -> {
                stall(xenomorph, "cannot path to the host chamber at " + approach + " - holding the host");
                yield Action.Signal.CONTINUE;
            }
        };
    }

    public static void onFinish(Action.Context<? extends Xenomorph> context) {
        NeoMoveToPosAction.onFinish(context);
    }

    /**
     * Logs why a carrier can't finish its delivery, throttled per carrier by time: the first reason always shows, a
     * different one no sooner than {@link #STALL_LOG_GAP_TICKS} after the last line, the same one once a minute.
     */
    private static void stall(Xenomorph xenomorph, String reason) {
        var now = xenomorph.level().getGameTime();
        var last = LAST_STALL.get(xenomorph);

        if (last != null && now >= last.gameTime()) {
            var since = now - last.gameTime();

            if (since < STALL_LOG_GAP_TICKS || (since < STALL_LOG_REPEAT_TICKS && last.reason().equals(reason))) {
                return;
            }
        }

        LAST_STALL.put(xenomorph, new StallNote(reason, now));
        com.alien.Alien.LOGGER.warn("Host carrier at {} stalled: {}", xenomorph.blockPosition(), reason);
    }

    /**
     * A carrier with a host and no free spot goes inside to wait: through the vent, out at the hive vent nearest a host
     * chamber, where it holds the host until room opens ({@link #deliverFromInside}). At most once per
     * {@link #WAIT_INSIDE_COOLDOWN_TICKS} per carrier; retries every {@link #WAIT_INSIDE_RETRY_TICKS}. Build-free hives
     * have no host chamber, so their carriers hold where they are.
     *
     * @param entry where the "going in" sound plays: the vent it stands at, or its own spot when stranded
     * @return true when the carrier went in, is already in, or a spot just opened; false when it must hold where it is
     */
    private static boolean waitInsideForRoom(Xenomorph xenomorph, ServerLevel level, HiveLocation location, BlockPos entry) {
        if (InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            return true; // Already waiting inside; deliverFromInside logs it.
        }

        var now = level.getGameTime();
        var notBefore = WAIT_INSIDE_NOT_BEFORE.get(xenomorph);

        // A stamp far in the future is from another world's clock: ignore it.
        if (notBefore != null && now < notBefore && notBefore - now <= WAIT_INSIDE_COOLDOWN_TICKS) {
            return false;
        }

        // The count can be a second old: recount before the trip, and use a spot that just opened from here.
        if (HostLarder.recountFreeSpots(level, location) > 0) {
            return true;
        }

        var wentThrough = false;

        // Nearest the host chamber first; a vent with a blocked mouth is refused by ductTravel, so try the next few.
        for (var exit : ventsNearestHostChamber(level, location)) {
            if (HiveVents.ductTravel(xenomorph, entry, exit)) {
                wentThrough = true;
                break;
            }
        }

        if (!wentThrough) {
            WAIT_INSIDE_NOT_BEFORE.put(xenomorph, now + WAIT_INSIDE_RETRY_TICKS);
            return false;
        }

        WAIT_INSIDE_NOT_BEFORE.put(xenomorph, now + WAIT_INSIDE_COOLDOWN_TICKS);
        com.alien.Alien.LOGGER.info(
            "Host delivery: the host chamber of {} has no free spot - a carrier took its host in through the vent to wait"
                + " beside the chamber (at {}) until one opens.",
            location.id(),
            xenomorph.blockPosition()
        );

        return true;
    }

    /** How many of the hive's vents a carrier tries, nearest the host chamber first, when it goes in to wait. */
    private static final int WAIT_INSIDE_VENT_TRIES = 4;

    /**
     * {@return the hive's own (STRUCTURE) vents closest to one of its host chambers, nearest first} Only vents in
     * loaded chunks, at most {@link #WAIT_INSIDE_VENT_TRIES}. Empty when the hive has no host chamber or no such vent.
     */
    private static java.util.List<BlockPos> ventsNearestHostChamber(ServerLevel level, HiveLocation location) {
        var chambers = HostChamberSlots.hostChamberGroups(location);

        if (chambers.isEmpty()) {
            return java.util.List.of();
        }

        var byDistance = new java.util.ArrayList<Map.Entry<BlockPos, Double>>();

        for (var vent : location.ventManager().ventsOfKind(VentKind.STRUCTURE)) {
            if (!level.hasChunkAt(vent)) {
                continue;
            }

            var nearest = Double.MAX_VALUE;

            for (var origin : chambers) {
                // A host chamber is 2x2 chunks; its middle is the far corner of its min-corner chunk.
                double dx = vent.getX() - (origin.getMinBlockX() + 16);
                double dz = vent.getZ() - (origin.getMinBlockZ() + 16);
                nearest = Math.min(nearest, dx * dx + dz * dz);
            }

            byDistance.add(Map.entry(vent, nearest));
        }

        // Distance first, then position, so the order never depends on how the vent set happens to iterate.
        byDistance.sort(
            Map.Entry.<BlockPos, Double>comparingByValue().thenComparing(Map.Entry::getKey)
        );

        var nearestFirst = new java.util.ArrayList<BlockPos>(WAIT_INSIDE_VENT_TRIES);

        for (var entry : byDistance) {
            if (nearestFirst.size() >= WAIT_INSIDE_VENT_TRIES) {
                break;
            }

            nearestFirst.add(entry.getKey());
        }

        return nearestFirst;
    }

    /** A vent this far above a stalled carrier is a climb it will never make: relocate it rather than retry. */
    private static final int UNREACHABLE_VENT_Y_GAP = 6;

    /**
     * Moves a surface vent that sits far above a carrier unable to reach it down beside the carrier (reachable by
     * definition). Only for a real vertical gap ({@link #UNREACHABLE_VENT_Y_GAP}) and only surface vents: underground
     * vents are meant to be below. The old vent stays in the world as a frontier vent, so it is no longer a host door.
     */
    private static void maybeRelocateUnreachableVent(
        ServerLevel level,
        HiveLocation location,
        Xenomorph xenomorph,
        BlockPos vent
    ) {
        // isKind is also the spam guard: the old vent is retired to FRONTIER below (block entity and manager), so a
        // relocated vent no longer matches, even after its block entity re-binds. The retired flag is saved and stops
        // the stale-frontier pass from promoting it back to SURFACE.
        if (!location.ventManager().isKind(vent, VentKind.SURFACE)) {
            return; // Only the surface vent relocates (an already-relocated one no longer matches).
        }
        var carrierPos = xenomorph.blockPosition();
        if (vent.getY() - carrierPos.getY() < UNREACHABLE_VENT_Y_GAP) {
            return; // Not a big climb: an ordinary path failure, just retry the vent.
        }
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }
        // The new spot is a cell beside the carrier, never its own (a vent there would bury it). It must be a real vent
        // cell (open, resting on a solid face, as VentPlacement expects) outside the hive's own rooms and tunnels;
        // otherwise leave the vent written off.
        BlockPos newVentPos = null;
        for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var candidate = carrierPos.relative(direction);
            if (
                VentPlacement.isOpen(level, candidate)
                    && VentPlacement.restsOnSolidFace(level, candidate)
                    && !VentPlacement.isInsideBuiltStructure(location, candidate)
            ) {
                newVentPos = candidate;
                break;
            }
        }
        if (newVentPos == null) {
            return;
        }
        // Retire the old vent as a frontier vent. The manager is in memory only and the block entity re-registers its
        // saved kind every second, so the kind must change on the block entity too.
        if (
            level.getBlockEntity(vent) instanceof com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity oldVent
        ) {
            oldVent.retireToFrontier();
            location.ventManager().addVent(vent.immutable(), VentKind.FRONTIER);
        } else {
            location.ventManager().removeVent(vent);
        }
        // place() registers the vent with the manager itself.
        VentPlacement.place(level, newVentPos, AlienVariantTypes.getFor(variant), VentKind.SURFACE, location);
        var writtenOff = UNREACHABLE_VENTS.get(xenomorph);
        if (writtenOff != null) {
            writtenOff.remove(vent); // The replacement is reachable; drop the old write-off.
        }
        com.alien.Alien.LOGGER.info(
            "Hive: relocated an unreachable SURFACE vent from {} down to {} beside a host carrier.",
            vent,
            newVentPos
        );
    }

    /** Standing on (or within one block of) a specific cell - used to confirm arrival at the approach spot. */
    private static boolean isAt(Xenomorph xenomorph, BlockPos target) {
        var pos = xenomorph.blockPosition();
        return Math.abs(pos.getX() - target.getX()) <= 1
            && Math.abs(pos.getY() - target.getY()) <= 1
            && Math.abs(pos.getZ() - target.getZ()) <= 1;
    }

    /** Within {@link #VENT_USE_RANGE} blocks of the vent on every axis (a box: vents sit in walls and floors). */
    private static boolean isAtVent(Xenomorph xenomorph, BlockPos vent) {
        var pos = xenomorph.blockPosition();
        return Math.abs(pos.getX() - vent.getX()) <= VENT_USE_RANGE
            && Math.abs(pos.getY() - vent.getY()) <= VENT_USE_RANGE
            && Math.abs(pos.getZ() - vent.getZ()) <= VENT_USE_RANGE;
    }

    /** Nearest vent this carrier hasn't written off: surface vents, plus interior ones when it is already inside. */
    private static BlockPos nearestSurfaceVent(ServerLevel level, HiveLocation location, Xenomorph xenomorph) {
        var writtenOff = UNREACHABLE_VENTS.get(xenomorph);

        BlockPos nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        // A carrier already inside the hive may also hand off at an interior vent, instead of walking out to a surface
        // vent to be brought back in.
        var candidates = new java.util.ArrayList<BlockPos>(PartyVentUtil.findSurfaceVents(level, location));
        if (com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            candidates.addAll(location.ventManager().ventsOfKind(VentKind.STRUCTURE));
        }
        for (var vent : candidates) {
            if (writtenOff != null && writtenOff.contains(vent)) {
                continue; // This carrier already failed to reach this one.
            }
            double distance = xenomorph.distanceToSqr(vent.getX() + 0.5, vent.getY(), vent.getZ() + 0.5);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = vent;
            }
        }
        return nearest;
    }
}
