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
 * Carry a captured host to the nearest surface vent and hand it into the host chamber.
 * <p>
 * Hosts are NEVER walked home overland - the vent is the way in. The drone walks to the vent, and once it is within
 * reach the host is ducted straight into a free host-chamber spot.
 * <p>
 * <b>Do not path to the vent block.</b> A vent has no standable centre: chamber vents sit IN a wall (often two or three
 * blocks up) and party-dropped surface vents sit inside a resin collar. Aiming the navigator at the block itself yields
 * NO_PATH forever, and because this action must keep hold of the host rather than abort, the drone simply stands still
 * with its captive - which is exactly what a tester sees as "it froze". {@link HiveVents#emergencePosNear} returns the
 * standable floor spot beside the vent; the egg haul already learned this lesson the hard way.
 * <p>
 * Every stall path also logs a reason. An action that can neither finish nor abort is invisible otherwise.
 * <p>
 * 🚨 Nov 13 - TWO STALLS LOGGED NOTHING, AND ONE OF THEM WAS THE COMMON ONE. [tester log latest-54 + screenshot]
 * "Drones with captured villagers were stuck near the surface vent" - and not one "stalled" line in the log.
 * </p>
 * <ul>
 * <li><b>A carrier at the vent with the host chamber full.</b> The hand-off was called every tick, found no free spot,
 * returned without a word, and was called again: the drone stood at the vent with its host, and each tick cost a full
 * read of the chamber. It now asks the hive's room first ({@link HostLarder}, a count kept for a second), says why it
 * is waiting, and does its waiting INSIDE: it goes through the vent with the host and holds it beside the host chamber
 * ({@link #waitInsideForRoom}), where the walk to a spot is short when one opens.</li>
 * <li><b>The reason was written only when the drone's tick count happened to be a multiple of 100.</b> A stall that is
 * noticed once a minute (the warp clock) therefore reached the log one time in a hundred. Reasons are now throttled by
 * time per carrier ({@link #stall}): the first one always shows.</li>
 * </ul>
 * <p>
 * The cause - a hunt taking more hosts than the hive has spots - is fixed where hosts are taken ({@code
 * HostSensors.findCaptureTarget}); what is here is for the carrier that ends up with no spot anyway (the webbing was
 * cut, the chamber's chunk unloaded, a carrier loaded from an older save).
 * </p>
 */
public final class DeliverHostAction {

    private DeliverHostAction() {}

    /** How close the carrier must get to the vent approach before the hand-off fires. */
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

    /** The game time before which each carrier may not try again to go through a vent to wait inside. */
    private static final Map<Entity, Long> WAIT_INSIDE_NOT_BEFORE = new WeakHashMap<>();

    /** A carrier that went in to wait does not do it again for this long, so one that ends up outside cannot loop. */
    private static final long WAIT_INSIDE_COOLDOWN_TICKS = 1200L;

    /** A carrier that found no way in looks again after this long - not every tick: the look sorts the hive's vents. */
    private static final long WAIT_INSIDE_RETRY_TICKS = 200L;

    /**
     * Vents this carrier could not reach, so it stops hammering the same one.
     * <p>
     * "Near-surface" is measured against the heightmap of the vent's OWN column, so a vent under a hill or in a dip can
     * qualify while sitting well below the ground the carrier is standing on - and a carrier outside the hive cannot
     * walk down to it. Picking strictly the closest such vent and never reconsidering means a permanent stall with a
     * live host on its back. Instead: fail once, write it off, try the next nearest.
     */
    private static final Map<Entity, Set<BlockPos>> UNREACHABLE_VENTS = new WeakHashMap<>();

    /**
     * LAST-RESORT WARP ([stated] "if the alien grabs a host and they cant navigate back just let them warp back to the
     * host chamber directly as a fallback... let it take maybe 60s or so when a clear path isnt visible"): a carrier
     * that has made no real progress TOWARD ITS HIVE for a full minute - pushed onto a ventless nether tier, cliffed
     * off from every vent, whatever - ducts the host straight into the chamber (the exact handoff a vent arrival
     * performs) and steps through after it. Progress is measured as closing distance on the hive centre, the one number
     * that is honest across both the outside-to-vent leg and the inside-to-chamber leg; vent write-off churn and
     * MOVING-at-a-wall never reset it.
     */
    private static final Map<Entity, DeliveryProgress> DELIVERY_PROGRESS = new WeakHashMap<>();

    /** A minute without closing on home = no clear path is visible. */
    private static final long WARP_FALLBACK_TICKS = 1200L;

    /** Must get >=~3 blocks closer to home to count as progress - pacing never resets the clock. */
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
            return Action.Signal.ABORT; // lost it (rescued, killed, escaped) - or the warp delivered it
        }
        if (!carried.isAlive()) {
            carried.stopRiding();
            return Action.Signal.ABORT;
        }
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return Action.Signal.CONTINUE;
        }

        // Nov 13 - the hive that sent this drone's party, else the nearest (HostLarder.deliveryLocation says why): one
        // answer shared with every "is there room" check, so a host is never taken for one hive and carried to another.
        var location = HostLarder.deliveryLocation(xenomorph);
        if (location == null) {
            stall(xenomorph, "no hive location resolved - cannot deliver the host");
            return Action.Signal.CONTINUE;
        }

        // Nov 13 - this host has a spot spoken for until it is webbed in or lost. Every tick, not only at the grab, so
        // a carrier loaded from disk mid-haul is counted as well (HostLarder).
        HostLarder.noteCarrying(xenomorph, location);

        // The warp clock guards BOTH legs below (outside-to-vent and inside-to-chamber).
        var centerPos = location.centerPos();
        var homeDistSquared = xenomorph.distanceToSqr(centerPos.getX() + 0.5, centerPos.getY(), centerPos.getZ() + 0.5);
        var gameTime = serverLevel.getGameTime();
        var progress = DELIVERY_PROGRESS.get(xenomorph);
        if (progress == null || homeDistSquared <= progress.bestDistSquared() - DELIVERY_PROGRESS_EPSILON_SQUARED) {
            DELIVERY_PROGRESS.put(xenomorph, new DeliveryProgress(homeDistSquared, gameTime));
        } else if (gameTime - progress.lastProgressGameTime() >= WARP_FALLBACK_TICKS) {
            HostCaptureTask.deliverToHostChamber(xenomorph, carried, serverLevel, location);
            if (HostCaptureTask.carriedHost(xenomorph) == null) {
                // Delivered. Step through the duct after it: the carrier re-appears at the hive centre instead of
                // staying stranded wherever it was stuck.
                var centerChunk = new net.minecraft.world.level.ChunkPos(centerPos);
                xenomorph.teleportTo(
                    centerChunk.getMiddleBlockX() + 0.5,
                    location.throneFloorY(serverLevel) + 1, // Oct 1: was hiveFloorY - inside rock in build-free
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
                // No free chamber spot yet - keep holding, and give the world another minute before retrying.
                DELIVERY_PROGRESS.put(xenomorph, new DeliveryProgress(homeDistSquared, gameTime));
                // Nov 13 - and do the holding inside the hive, beside the host chamber, not wherever it is stranded.
                if (waitInsideForRoom(xenomorph, serverLevel, location, xenomorph.blockPosition())) {
                    NeoMoveToPosAction.onFinish(context); // whatever route it was on led somewhere else
                } else {
                    stall(xenomorph, "stranded with the host and no free chamber spot - holding until one opens");
                }
            }
            return Action.Signal.CONTINUE;
        }
        // ALREADY INSIDE THE HIVE? Then walk it straight to the chamber. A drone that picked a cow up in a corridor
        // must not carry it OUT of the hive to a surface vent just to duct it back in again.
        if (InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            return deliverFromInside(context, xenomorph, carried, serverLevel, location);
        }

        var vent = nearestSurfaceVent(serverLevel, location, xenomorph);
        if (vent == null) {
            var writtenOff = UNREACHABLE_VENTS.get(xenomorph);
            if (writtenOff != null && !writtenOff.isEmpty()) {
                // Every vent has been written off. The world may have changed (a fresh vent dug, a wall broken), so
                // forget the failures and start over rather than holding the host forever.
                stall(xenomorph, "every near-surface vent was unreachable - retrying them all");
                writtenOff.clear();
                return Action.Signal.CONTINUE;
            }
            stall(xenomorph, "no near-surface vent to carry the host to - holding it");
            return Action.Signal.CONTINUE; // no way in yet - keep hold of the host
        }

        // The vent block itself is unreachable (in a wall, or inside a resin collar). Walk to the standable spot beside
        // it instead, exactly as the egg haul does.
        var approach = HiveVents.emergencePosNear(serverLevel, vent);
        var approachPos = approach != null ? approach : vent;
        var ventTarget = Vec3.atBottomCenterOf(approachPos);

        // Arrival is tested against the SPOT WE PATHED TO, not the raw vent block. emergencePosNear can hand back a
        // standable cell two blocks out and one up from the vent; the carrier would then stand exactly on its target
        // and still be >VENT_USE_RANGE from the vent on some axis, so the old isAtVent(vent) test never fired - it
        // walked right up to the vent and then past it, holding the host forever. We are "at the vent" when we have
        // reached the approach spot (or, as a fallback, are genuinely within use-range of the vent itself).
        if (isAt(xenomorph, approachPos) || isAtVent(xenomorph, vent)) {
            NeoMoveToPosAction.onFinish(context);
            UNREACHABLE_VENTS.remove(xenomorph);

            // 🚨 Nov 13 - AT THE VENT WITH NOWHERE TO PUT THE HOST. The hand-off below does nothing without a free
            // spot, so this used to run every tick for as long as the chamber stayed full - silently, the drone
            // standing at the vent with its host, and a full read of the chamber each time. See the class comment.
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

        // ⚠ ventTarget is reassigned above, so it cannot be captured by a lambda directly.
        var ventTargetFinal = ventTarget;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/DeliverHostAction",
            () -> NeoMoveToPosAction.perform(context, ventTargetFinal, 0.5)
        );
        return switch (result) {
            case MOVING, FINISHED -> Action.Signal.CONTINUE;
            default -> {
                // Cannot path to this vent. Write it off for this carrier and take the next nearest next tick, rather
                // than standing here forever hammering an unreachable target with a live host on our back.
                UNREACHABLE_VENTS.computeIfAbsent(xenomorph, ignored -> new HashSet<>()).add(vent);
                NeoMoveToPosAction.onFinish(context);

                // A vent the carrier reached the foot of but cannot CLIMB to (a SURFACE vent stamped on a spire top
                // before the placement Y-guard existed) is not a transient failure - it is unreachable forever. If
                // this carrier is standing far below such a vent, relocate the vent down to where the carrier IS: it
                // is standing on reachable, standable ground by definition. This heals the bad vents already stamped
                // on existing worlds, which the placement fix alone cannot move.
                maybeRelocateUnreachableVent(serverLevel, location, xenomorph, vent);

                stall(xenomorph, "cannot path to the vent at " + vent + " - writing it off, trying the next nearest");
                yield Action.Signal.CONTINUE;
            }
        };
    }

    /**
     * Delivery for a carrier that is already inside the hive: walk to the free chamber spot and web the host up there.
     * No vent involved - there is nothing to duct through, we are already home.
     * <p>
     * The drone paths to the cell IN FRONT of the spot (the same cell the host's egg is later set in), because the spot
     * itself is a web block in a wall and is not somewhere anything can stand.
     */
    private static Action.Signal deliverFromInside(
        Action.Context<? extends Xenomorph> context,
        Xenomorph xenomorph,
        net.minecraft.world.entity.LivingEntity carried,
        ServerLevel serverLevel,
        HiveLocation location
    ) {
        // Nov 13 - the hive's room first: a count kept for a second (HostLarder). A carrier waiting inside for a spot
        // used to read the whole chamber every tick for as long as it waited.
        var spot = HostLarder.freeSpots(serverLevel, location) > 0
            ? HostChamberSlots.firstFreeSpot(serverLevel, location)
            : null;
        if (spot == null) {
            // The larder filled up while we were carrying this one. Hold it; a spot may free up.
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

        // ⚠ target is reassigned above, so it cannot be captured by a lambda directly.
        var targetFinal = target;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/DeliverHostAction",
            () -> NeoMoveToPosAction.perform(context, targetFinal, 0.5)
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
     * Writes why a carrier cannot finish its delivery.
     * <p>
     * ⚠ Nov 13 - throttled by TIME, per carrier. The old test was "this drone's tick count is a multiple of 100", which
     * writes a stall that happens every tick once in five seconds, but a stall that is only noticed now and then (the
     * warp clock notices once a minute) almost never: the tester's drones stood at a vent for a minute and a half
     * without a line. Now the first reason is always written; a different reason no sooner than
     * {@link #STALL_LOG_GAP_TICKS} after the last line (so a carrier cycling through unreachable vents writes no more
     * than it used to); the same reason again once a minute.
     * </p>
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
     * A carrier with a host and no free spot goes INSIDE to wait: through the vent with its host, out at the hive's own
     * vent nearest a host chamber. From there it is "inside the hive" ({@link #deliverFromInside}): it holds the host
     * until the hive has room again, then walks it the few blocks to the spot.
     * <p>
     * [tester screenshot] the alternative is what was reported - a drone standing on the grass by the surface vent with
     * a villager in its arms. The vent is the way in ("the pair is ducted straight into the host chamber"); only the
     * last step, the webbing, has to wait for a spot.
     * </p>
     * <p>
     * ⚠ Not when it is already inside, not into a chunk that is not loaded ({@code HiveVents.ductTravel} refuses), and
     * at most once in {@link #WAIT_INSIDE_COOLDOWN_TICKS} per carrier - so a carrier that somehow ends up outside again
     * walks back to the vent like any other and cannot bounce in and out. One that finds no way in looks again every
     * {@link #WAIT_INSIDE_RETRY_TICKS}, not every tick. Build-free hives have no host chamber to wait beside; their
     * carriers hold where they are, as before.
     * </p>
     *
     * @param entry where the "going in" sound plays: the vent it stands at, or its own spot when stranded
     * @return true when the carrier went in, is already in, or a spot has just opened; false when it has to hold where
     *         it is
     */
    private static boolean waitInsideForRoom(Xenomorph xenomorph, ServerLevel level, HiveLocation location, BlockPos entry) {
        if (InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            return true; // already waiting inside; deliverFromInside says so in the log
        }

        var now = level.getGameTime();
        var notBefore = WAIT_INSIDE_NOT_BEFORE.get(xenomorph);

        // (A stamp from far in the future is from another world's clock - ignored.)
        if (notBefore != null && now < notBefore && notBefore - now <= WAIT_INSIDE_COOLDOWN_TICKS) {
            return false;
        }

        // The count that brought us here can be a second old. Look again before the trip: a spot that opened in that
        // second (a host just died) is used from where the carrier stands, on the next tick.
        if (HostLarder.recountFreeSpots(level, location) > 0) {
            return true;
        }

        var wentThrough = false;

        // Nearest the host chamber first. A vent whose mouth is blocked has no way out (ductTravel refuses it and
        // nothing has moved), so the next nearest is tried - a few, not the whole hive.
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

    /**
     * SURFACE vents only: a captive comes in through the front door, never a cave-mouth outpost or an interior duct.
     */
    /**
     * Close enough to USE the vent: within {@link #VENT_USE_RANGE} blocks on EVERY axis - beside it, above it, below
     * it, diagonally, all count. Vents are embedded in walls and floors, so a straight-line distance to the vent could
     * fail even while the carrier stood right next to it.
     */
    /** A vent this far above the stalled carrier is a climb it will never make - relocate it, do not just retry it. */
    private static final int UNREACHABLE_VENT_Y_GAP = 6;

    /**
     * If a SURFACE vent sits far above a carrier that cannot path to it, move the vent down to the carrier.
     * <p>
     * The carrier reached its current spot on foot, so that spot is reachable-and-standable; the vent, stamped on a
     * spire top by the old heightmap placement, is not. Only fires for a genuine vertical gap
     * ({@link #UNREACHABLE_VENT_Y_GAP}) and only for SURFACE vents - a frontier/structure vent underground is SUPPOSED
     * to be below the carrier and must never be dragged to the surface.
     */
    private static void maybeRelocateUnreachableVent(
        ServerLevel level,
        HiveLocation location,
        Xenomorph xenomorph,
        BlockPos vent
    ) {
        // isKind is also the spam guard: the moment we relocate, removeVent() clears this vent's kind, so a carrier
        // that keeps stalling finds it is no longer a known SURFACE vent and does not re-place it.
        if (!location.ventManager().isKind(vent, VentKind.SURFACE)) {
            return; // only the surface "front door" relocates (and an already-relocated vent no longer matches)
        }
        var carrierPos = xenomorph.blockPosition();
        if (vent.getY() - carrierPos.getY() < UNREACHABLE_VENT_Y_GAP) {
            return; // not a big climb - this is an ordinary transient path failure, just retry the vent
        }
        // The destination must be a genuine vent cell: an OPEN space resting against a solid face - the same contract
        // VentPlacement expects. The carrier is standing here, but "standing" is not enough (it could be on a slab, on
        // web, or mid-step over a gap). If its feet cell does not qualify, do not stamp a floating vent - just leave
        // the vent written off and let the carrier try the next one.
        if (!VentPlacement.isOpen(level, carrierPos) || !VentPlacement.restsOnSolidFace(level, carrierPos)) {
            return;
        }
        // Oct 6 - a carrier stalled inside the hive's rooms or tunnels does not get a vent stamped where it stands.
        if (VentPlacement.isInsideBuiltStructure(location, carrierPos)) {
            return;
        }
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }
        // Move the record and the blocks: drop the old vent, stamp a fresh SURFACE vent where the carrier stands.
        location.ventManager().removeVent(vent);
        // place() now registers into the manager itself, so no separate addVent is needed.
        VentPlacement.place(level, carrierPos, AlienVariantTypes.getFor(variant), VentKind.SURFACE, location);
        var writtenOff = UNREACHABLE_VENTS.get(xenomorph);
        if (writtenOff != null) {
            writtenOff.remove(vent); // the replacement is reachable; do not carry the old write-off forward
        }
        com.alien.Alien.LOGGER.info(
            "Hive: relocated an unreachable SURFACE vent from {} down to {} where a host carrier could stand.",
            vent,
            carrierPos
        );
    }

    /** Standing on (or within one block of) a specific cell - used to confirm arrival at the approach spot. */
    private static boolean isAt(Xenomorph xenomorph, BlockPos target) {
        var pos = xenomorph.blockPosition();
        return Math.abs(pos.getX() - target.getX()) <= 1
            && Math.abs(pos.getY() - target.getY()) <= 1
            && Math.abs(pos.getZ() - target.getZ()) <= 1;
    }

    private static boolean isAtVent(Xenomorph xenomorph, BlockPos vent) {
        var pos = xenomorph.blockPosition();
        return Math.abs(pos.getX() - vent.getX()) <= VENT_USE_RANGE
            && Math.abs(pos.getY() - vent.getY()) <= VENT_USE_RANGE
            && Math.abs(pos.getZ() - vent.getZ()) <= VENT_USE_RANGE;
    }

    private static BlockPos nearestSurfaceVent(ServerLevel level, HiveLocation location, Xenomorph xenomorph) {
        var writtenOff = UNREACHABLE_VENTS.get(xenomorph);

        BlockPos nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        // ⭐ Oct 2 - A CARRIER ALREADY INSIDE THE HIVE HANDS OFF AT AN INTERIOR VENT. The surface-only rule is about
        // where a captive from OUTSIDE comes in; a host grabbed loose inside the hive used to be walked all the way OUT
        // to a surface vent to be brought back IN. [stated] "they should use the vents whenever possible."
        var candidates = new java.util.ArrayList<BlockPos>(PartyVentUtil.findSurfaceVents(level, location));
        if (com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.InteriorSweepDuty.isInsideHive(location, xenomorph)) {
            candidates.addAll(location.ventManager().ventsOfKind(VentKind.STRUCTURE));
        }
        for (var vent : candidates) {
            if (writtenOff != null && writtenOff.contains(vent)) {
                continue; // this carrier already failed to reach this one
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
