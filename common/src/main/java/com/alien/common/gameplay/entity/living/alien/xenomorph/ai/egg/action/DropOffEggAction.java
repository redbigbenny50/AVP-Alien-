package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.action;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.QueenEggZone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.structure.HiveChamberSlots;
import com.alien.common.gameplay.hive.structure.HostEggDelivery;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

public class DropOffEggAction {

    private static final StateKey<Vec3> KEY_TARGET_POS = StateKey.sensed("egg_drop_target_pos");

    private static final StateKey<Boolean> KEY_HAS_SEARCHED = StateKey.sensed("egg_drop_has_searched");

    private static final StateKey<List<BlockPos>> KEY_FAILED_SPOTS = StateKey.sensed("egg_drop_failed_spots");

    private static final StateKey<Integer> KEY_NEXT_SEARCH_TICK = StateKey.sensed("egg_drop_next_search_tick");

    private static final StateKey<BlockPos> KEY_VENT_ENTRY = StateKey.sensed("egg_drop_vent_entry");

    private static final StateKey<BlockPos> KEY_VENT_EXIT = StateKey.sensed("egg_drop_vent_exit");

    private static final StateKey<Integer> KEY_TARGET_SET_TICK = StateKey.sensed("egg_drop_target_set_tick");

    /** How many times this hauler has abandoned its stamped host-drop target on this haul. */
    private static final StateKey<Integer> KEY_STAMP_ATTEMPTS = StateKey.sensed("egg_drop_stamp_attempts");

    /**
     * A stamped delivery survives this many abandons before the stamp is cleared and the egg goes to the nursery. Early
     * abandons don't blacklist the cell: the vents are unlocked (KEY_WALK_FAILED), so the re-search picks the same cell
     * and tries the duct instead.
     */
    private static final int STAMP_MAX_ATTEMPTS = 3;

    /** Walk attempts spent on the current nursery bed before it is written off. See {@code abandonTarget}. */
    private static final StateKey<Integer> KEY_BED_ATTEMPTS = StateKey.sensed("egg_drop_bed_attempts");

    /** One walk, then one ducted retry, then the bed is blacklisted. */
    private static final int BED_MAX_ATTEMPTS = 2;

    private static final double DROP_OFF_RANGE_SQUARED = 2.0 * 2.0;

    private static final double VENT_REACH_SQUARED = 2.5 * 2.5; // close enough to slip into a vent

    /** Abandon the duct shortcut and walk instead if the entry vent is not reached in this long (anti-freeze). */
    private static final int VENT_LEG_TIMEOUT_TICKS = 200;

    private static final StateKey<Integer> KEY_VENT_LEG_START_TICK = StateKey.sensed("egg_dropoff_vent_leg_start");

    /** Entry vents this hauler couldn't reach on this run; never offered again for this haul. */
    private static final StateKey<Set<BlockPos>> KEY_FAILED_VENTS = StateKey.sensed("egg_dropoff_failed_vents");

    /**
     * Set once a hauler has failed to walk to a spot. From then on the duct is allowed however near the next target
     * looks, since walking is what failed.
     */
    private static final StateKey<Boolean> KEY_WALK_FAILED = StateKey.sensed("egg_dropoff_walk_failed");

    private static final double VENT_WORTHWHILE_DIST_SQUARED = 32.0 * 32.0; // shorter hauls just walk

    /**
     * The ducted route must beat the direct walk by at least this many blocks, so haulers don't flip-flop when the two
     * are near-equal.
     */
    private static final double VENT_MIN_SHORTCUT_BLOCKS = 8.0;

    private static final int VENT_SEARCH_RADIUS_CHUNKS = 1; // vents within ~a chunk of each endpoint

    private static final int SEARCH_RETRY_DELAY_TICKS = 20;

    /**
     * Consecutive fully exhausted searches (every bed, host drop and queen-zone cell refused) before the hauler banks
     * or shelves the egg where it stands. A couple can be transient; this many means the hive has nowhere for an egg. A
     * rooted egg can't be held, so it stops asking for pickup.
     */
    private static final int SHELVE_AFTER_EXHAUSTED_SEARCHES = 6;

    /**
     * The exhaustion count, kept per entity rather than on the blackboard: sensed keys reset between planning cycles,
     * so the count never reached {@link #SHELVE_AFTER_EXHAUSTED_SEARCHES}. Weak keys, no NBT; a reload just resets it.
     */
    private static final java.util.Map<Xenomorph, Integer> EXHAUSTED_SEARCHES = new java.util.WeakHashMap<>();

    private static final int MAX_REMEMBERED_FAILED_SPOTS = 32;

    private static final int MAX_PATH_VALIDATION_ATTEMPTS = 24;

    private static final int STUCK_TIMEOUT_TICKS = 200; // ~10 s pursuing one spot without arriving, then re-pick

    private static final int EGG_GRID_SPACING_BLOCKS = 3;

    private static final double MIN_HORIZONTAL_OVOMORPH_SPACING_BLOCKS = 2.0;

    private static final List<BlockPos> EGG_GRID_POS_OFFSETS = generateSpiralOffsets(16);

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);

        if (!isCarryingOvomorph(xenomorph)) {
            return Action.Signal.CONTINUE;
        }

        var hasSearched = blackboard.getOrDefault(KEY_HAS_SEARCHED, false);
        var targetPos = blackboard.getOrDefault(KEY_TARGET_POS, (Vec3) null);

        if (!hasSearched || targetPos == null) {
            var nextSearchTick = blackboard.getOrDefault(KEY_NEXT_SEARCH_TICK, 0);

            // tickCount resets to 0 on reload while the blackboard can keep an old retry tick, so a wait longer than
            // the retry
            // delay is stale: search immediately.
            var waitRemaining = nextSearchTick - xenomorph.tickCount;
            if (waitRemaining > 0 && waitRemaining <= SEARCH_RETRY_DELAY_TICKS) {
                return Action.Signal.CONTINUE;
            }

            blackboard.set(KEY_HAS_SEARCHED, true);

            var failedSpots = getFailedSpots(blackboard);
            // Amnesty: a large failed set means the whole nursery got poisoned; forget it and retry.
            if (failedSpots.size() > 24) {
                failedSpots.clear();
            }
            // Host delivery first: an embedded host waiting for an egg outranks nursery storage. Then a free nursery
            // bed, and
            // only when the nursery is full or unreachable, the queen's clutch zone.
            java.util.Optional<net.minecraft.core.BlockPos> hostDrop = java.util.Optional.empty();
            if (xenomorph.level() instanceof net.minecraft.server.level.ServerLevel hostDropLevel) {
                var hostDropLocation = resolveLocation(hostDropLevel, xenomorph);
                var ownEgg = getPassengerOvomorphs(xenomorph).stream().findFirst().orElse(null);
                if (hostDropLocation != null && ownEgg != null) {
                    // A stamped egg already knows its host cell, so no query runs; just re-check that the host still
                    // wants it. A served
                    // or dead host clears the stamp and the egg becomes a normal nursery haul.
                    var stamped = ownEgg.getHostDropTarget();
                    if (stamped != null) {
                        if (HostEggDelivery.isHostDropStillValid(hostDropLevel, hostDropLocation, stamped)) {
                            hostDrop = java.util.Optional.of(stamped);
                        } else {
                            ownEgg.setHostDropTarget(null);
                        }
                    }
                    if (hostDrop.isEmpty() && ownEgg.getHostDropTarget() == null) {
                        // An unstamped egg may still serve a waiting host. The carrier-aware query ignores our own egg,
                        // and a spot another
                        // hauler is heading to is not free.
                        hostDrop = HostEggDelivery.findHostDropForCarrier(hostDropLevel, hostDropLocation, ownEgg)
                            .filter(spot -> !isClaimedByOther(xenomorph, spot));
                        // Self-stamp now, so the ferry gate and other carriers see this delivery and don't duplicate
                        // it.
                        hostDrop.ifPresent(ownEgg::setHostDropTarget);
                    }
                }
            }

            var isHostDrop = hostDrop.isPresent();
            var freeSpot = isHostDrop
                ? hostDrop
                : findChamberBedSpot(xenomorph, failedSpots);
            var isChamberBed = !isHostDrop && freeSpot.isPresent();
            if (freeSpot.isEmpty()) {
                // Overflow: nurseries full or unreachable, so use the queen's clutch zone, a bounded patch in front of
                // her.
                freeSpot = findQueenZoneSpot(xenomorph, failedSpots);
            }
            setFailedSpots(blackboard, failedSpots);

            if (freeSpot.isEmpty()) {
                // Nowhere to put this egg: log why.
                logNoEggDestination(xenomorph, blackboard);

                // Amnesty on exhaustion: once every bed is blacklisted the failed set stops growing and never hits the
                // size
                // amnesty, so drop it here and let the next retry reconsider the whole nursery.
                blackboard.set(KEY_FAILED_SPOTS, List.<BlockPos>of());

                // A frozen hauler is the one forbidden outcome: after enough exhausted searches, bank or root the egg
                // here.
                var exhausted = EXHAUSTED_SEARCHES.merge(xenomorph, 1, Integer::sum);
                if (exhausted >= SHELVE_AFTER_EXHAUSTED_SEARCHES) {
                    // Bank it first (even over the cap); shelving on the floor is the last resort if the reserve
                    // refuses it.
                    if (bankOverflowEgg(xenomorph)) {
                        EXHAUSTED_SEARCHES.remove(xenomorph);
                        return Action.Signal.ABORT;
                    }

                    var shelf = findShelfSpot(xenomorph);
                    placeEggs(xenomorph, shelf);
                    com.alien.Alien.LOGGER.info(
                        "Egg haul SHELVED at {}: no destination after {} exhausted searches - egg rooted in place, "
                            + "hauler released.",
                        BlockPos.containing(shelf),
                        exhausted
                    );
                    EXHAUSTED_SEARCHES.remove(xenomorph);
                    return Action.Signal.ABORT;
                }

                scheduleSearchRetry(blackboard, xenomorph.tickCount);
                return Action.Signal.CONTINUE;
            }

            // A destination exists again: the shelve countdown starts fresh.
            EXHAUSTED_SEARCHES.remove(xenomorph);

            // Ours now; other haulers look elsewhere. The claim expires if we never arrive.
            claimSpot(xenomorph, freeSpot.get());
            // Bottom centre, not getCenter(): this is the egg's feet position, and the block centre put eggs half a
            // block up.
            targetPos = Vec3.atBottomCenterOf(freeSpot.get());
            blackboard.set(KEY_TARGET_POS, targetPos);
            blackboard.set(KEY_TARGET_SET_TICK, xenomorph.tickCount);
            if (isChamberBed || isHostDrop) {
                planVentLeg(xenomorph, freeSpot.get(), blackboard);
            }
        }

        if (targetPos == null) {
            return Action.Signal.ABORT;
        }

        // Duct leg: with an entry vent planned, head there first; the drone duct-travels to the exit vent near the
        // chamber and walks the rest. Any trouble on this leg abandons the duct and walks.
        var ventEntry = blackboard.getOrDefault(KEY_VENT_ENTRY, (BlockPos) null);
        if (ventEntry != null) {
            // Approach a standable spot beside or below the vent, never the vent block itself: vents sit in walls,
            // often
            // above the floor, and can't be reached directly.
            var ventApproach = HiveVents.emergencePosNear(xenomorph.level(), ventEntry);
            var ventTarget = ventApproach != null
                ? Vec3.atBottomCenterOf(ventApproach)
                : Vec3.atCenterOf(ventEntry);
            var ventResult = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
                "path/DropOffEggAction",
                () -> NeoMoveToPosAction.perform(context, ventTarget, 0.5)
            );
            if (xenomorph.distanceToSqr(ventTarget) <= VENT_REACH_SQUARED) {
                var ventExit = blackboard.getOrDefault(KEY_VENT_EXIT, (BlockPos) null);
                blackboard.set(KEY_VENT_ENTRY, (BlockPos) null);
                blackboard.set(KEY_VENT_EXIT, (BlockPos) null);
                NeoMoveToPosAction.onFinish(context);
                if (ventExit != null) {
                    HiveVents.ductTravel(xenomorph, ventEntry, ventExit);
                }
                return Action.Signal.CONTINUE;
            }
            // Give up on the duct if the entry vent isn't reached in time, and walk instead.
            var ventLegStart = blackboard.getOrDefault(KEY_VENT_LEG_START_TICK, xenomorph.tickCount);
            blackboard.set(KEY_VENT_LEG_START_TICK, ventLegStart);
            var ventLegElapsed = xenomorph.tickCount - ventLegStart;
            if (ventLegElapsed < 0 || ventLegElapsed > VENT_LEG_TIMEOUT_TICKS) {
                // Couldn't reach this entry vent: blacklist it for this haul and re-plan onto the next-nearest one.
                // Only when no
                // usable vent remains does it walk.
                var failedVents = getFailedVents(blackboard);
                failedVents.add(ventEntry);
                setFailedVents(blackboard, failedVents);
                blackboard.set(KEY_VENT_ENTRY, (BlockPos) null);
                blackboard.set(KEY_VENT_EXIT, (BlockPos) null);
                blackboard.set(KEY_VENT_LEG_START_TICK, xenomorph.tickCount);
                NeoMoveToPosAction.onFinish(context);
                planVentLeg(xenomorph, BlockPos.containing(targetPos), blackboard);
                return Action.Signal.CONTINUE;
            }
            switch (ventResult) {
                case MOVING -> { /* still walking to the vent */ }
                default -> {
                    blackboard.set(KEY_VENT_ENTRY, (BlockPos) null);
                    blackboard.set(KEY_VENT_EXIT, (BlockPos) null);
                    NeoMoveToPosAction.onFinish(context);
                }
            }
            return Action.Signal.CONTINUE;
        }

        // targetPos is reassigned above, so a lambda can't capture it directly.
        var dropTarget = targetPos;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/DropOffEggAction",
            () -> NeoMoveToPosAction.perform(context, dropTarget, 0.5)
        );
        var arrived = xenomorph.distanceToSqr(targetPos) <= DROP_OFF_RANGE_SQUARED;

        return switch (result) {
            case MOVING -> {
                if (arrived) {
                    yield arriveAtTarget(context, xenomorph, blackboard, targetPos);
                }
                // Wedged or orbiting a node it can't reach: after a generous window pick a different spot.
                if (isTargetStale(blackboard, xenomorph.tickCount)) {
                    // Couldn't walk there in time: unlock the duct for the rest of this haul, since a nearby spot can
                    // still be
                    // unreachable on foot (a dead-end room, a wall, a drop).
                    blackboard.set(KEY_WALK_FAILED, true);
                    yield abandonTarget(context, blackboard, targetPos, xenomorph.tickCount);
                }
                yield Action.Signal.CONTINUE;
            }
            case FINISHED -> {
                if (arrived) {
                    yield arriveAtTarget(context, xenomorph, blackboard, targetPos);
                }
                // Navigation finished but still short of the bed (path truncated): blacklist the spot and re-search, or
                // it
                // re-finishes every tick.
                yield abandonTarget(context, blackboard, targetPos, xenomorph.tickCount);
            }
            case NO_PATH -> abandonTarget(context, blackboard, targetPos, xenomorph.tickCount);
            default -> abandonTarget(context, blackboard, targetPos, xenomorph.tickCount);
        };
    }

    public static void onFinish(Action.Context<? extends Xenomorph> context) {
        NeoMoveToPosAction.onFinish(context);
    }

    /** Roots the carried egg(s) at the target, unless another drone claimed the spot mid-approach (then re-search). */
    private static Action.Signal arriveAtTarget(
        Action.Context<? extends Xenomorph> context,
        Xenomorph xenomorph,
        Blackboard blackboard,
        Vec3 targetPos
    ) {
        if (isSpotTaken(xenomorph, targetPos)) {
            return abandonTarget(context, blackboard, targetPos, xenomorph.tickCount);
        }
        placeEggs(xenomorph, targetPos);
        EggSpotClaims.release(BlockPos.containing(targetPos)); // delivered: release the reservation
        blackboard.set(KEY_WALK_FAILED, false); // delivered: stop forcing the duct
        blackboard.set(KEY_STAMP_ATTEMPTS, 0); // delivered: the next stamped haul starts clean
        blackboard.set(KEY_BED_ATTEMPTS, 0); // delivered: the next bed starts with its full retry budget
        return Action.Signal.CONTINUE;
    }

    /** Gives up on the current target: blacklist it, clear the search so a fresh spot is picked, stop navigating. */
    private static Action.Signal abandonTarget(
        Action.Context<? extends Xenomorph> context,
        Blackboard blackboard,
        Vec3 targetPos,
        int currentTick
    ) {
        var target = BlockPos.containing(targetPos);
        // A stamped host delivery keeps its cell off the failed list for early abandons (the vents are now unlocked),
        // and
        // clears the stamp only after the attempt cap; the ferry re-serves the host after its cooldown.
        var stampedEgg = getPassengerOvomorphs(context.getActor())
            .stream()
            .filter(egg -> target.equals(egg.getHostDropTarget()))
            .findFirst()
            .orElse(null);
        if (stampedEgg != null) {
            var attempts = blackboard.getOrDefault(KEY_STAMP_ATTEMPTS, 0) + 1;
            blackboard.set(KEY_STAMP_ATTEMPTS, attempts);
            if (attempts < STAMP_MAX_ATTEMPTS) {
                EggSpotClaims.release(target); // giving up this leg, not the delivery
                scheduleSearchRetry(blackboard, currentTick);
                NeoMoveToPosAction.onFinish(context);
                return Action.Signal.CONTINUE;
            }
            stampedEgg.setHostDropTarget(null);
            blackboard.set(KEY_STAMP_ATTEMPTS, 0);
        }
        // Nursery bed, walk failed: give the duct its turn before writing the bed off, or a bed reachable only through
        // the hive's ducts would be blacklisted on the first failed walk.
        var walkFailed = blackboard.getOrDefault(KEY_WALK_FAILED, false);
        var bedAttempts = blackboard.getOrDefault(KEY_BED_ATTEMPTS, 0) + 1;
        if (walkFailed && bedAttempts < BED_MAX_ATTEMPTS) {
            blackboard.set(KEY_BED_ATTEMPTS, bedAttempts);
            EggSpotClaims.release(target); // release the claim, but keep the bed selectable
            scheduleSearchRetry(blackboard, currentTick);
            NeoMoveToPosAction.onFinish(context);
            return Action.Signal.CONTINUE;
        }
        blackboard.set(KEY_BED_ATTEMPTS, 0);

        rememberFailedSpot(blackboard, target);
        EggSpotClaims.release(target); // giving up: let another hauler have it
        scheduleSearchRetry(blackboard, currentTick);
        NeoMoveToPosAction.onFinish(context);
        return Action.Signal.CONTINUE;
    }

    /** True once the drone has been pursuing the current target longer than the stuck window without arriving. */
    private static boolean isTargetStale(Blackboard blackboard, int currentTick) {
        var setTick = blackboard.getOrDefault(KEY_TARGET_SET_TICK, currentTick);
        // A set tick in the future means the entity reloaded and tickCount reset: treat the target as stale.
        if (setTick > currentTick) {
            return true;
        }
        return currentTick - setTick > STUCK_TIMEOUT_TICKS;
    }

    /** True when another ovomorph occupies (or a race just claimed) the spot; the caller re-searches. */
    private static boolean isClaimedByOther(Xenomorph xenomorph, BlockPos spot) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        return EggSpotClaims.isClaimedByOther(serverLevel, spot, xenomorph.getUUID());
    }

    private static void claimSpot(Xenomorph xenomorph, BlockPos spot) {
        if (xenomorph.level() instanceof ServerLevel serverLevel) {
            EggSpotClaims.claim(serverLevel, spot, xenomorph.getUUID());
        }
    }

    private static boolean isSpotTaken(Xenomorph xenomorph, Vec3 center) {
        var box = new AABB(center.x - 0.6, center.y - 0.5, center.z - 0.6, center.x + 0.6, center.y + 1.5, center.z + 0.6);
        return !xenomorph.level()
            .getEntitiesOfClass(
                Ovomorph.class,
                box,
                e -> e.isAlive() && e.getVehicle() != xenomorph
            )
            .isEmpty();
    }

    private static void placeEggs(Xenomorph xenomorph, Vec3 center) {
        getPassengerOvomorphs(xenomorph).forEach(ovomorph -> {
            xenomorph.level()
                .playSound(null, ovomorph, AlienSoundEvents.ENTITY_OVOMORPH_ROOT.get(), SoundSource.HOSTILE, 1.0F, 1.0F);
            ovomorph.setHostDropTarget(null); // no longer in transit, wherever it landed
            ovomorph.stopRiding();
            ovomorph.setPos(center.x, center.y, center.z);

            // Only root an egg with a floor under it: a climbing drone out of options can be on a wall or ceiling.
            // Without
            // support the egg is left loose to fall and can be hauled again.
            var restingOn = BlockPos.containing(center).below();
            var supported = ovomorph.level()
                .getBlockState(restingOn)
                .entityCanStandOn(ovomorph.level(), restingOn, ovomorph);

            ovomorph.isRooted.set(supported);

            // As on the lay path, an egg takes the vein's cell rather than sitting inside it.
            var veinCell = BlockPos.containing(center);

            if (ovomorph.level().getBlockState(veinCell).is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)) {
                ovomorph.level()
                    .setBlock(
                        veinCell,
                        net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),
                        net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                    );
            }

            var randomYaw = xenomorph.getRandom().nextFloat() * 360.0F;

            ovomorph.setYRot(randomYaw);
            ovomorph.setYHeadRot(randomYaw);
            ovomorph.yBodyRot = randomYaw;
            ovomorph.yRotO = randomYaw;
            ovomorph.yHeadRotO = randomYaw;
            ovomorph.yBodyRotO = randomYaw;
        });
    }

    /**
     * Hard ceiling on a hive's banked eggs of one type. Above it an egg handed in is accepted and destroyed, so a
     * hauler is never stuck holding it. Laying stops at EggLayingSensors.RESERVE_EGG_CAP (100); the gap covers eggs in
     * transit.
     */
    public static final int EGG_BANK_KILL_CAP = 150;

    /**
     * Banks a held egg the nursery has no bed for, ignoring {@code RESERVE_EGG_CAP} (that cap only stops laying). The
     * carried ovomorphs are discarded, not dropped, since they become a reserve entry. Returns false for an end-style
     * hive or a variant mismatch, and the caller shelves instead.
     */
    private static boolean bankOverflowEgg(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return false;
        }

        var location = resolveLocation(serverLevel, xenomorph);

        if (location == null || location.isEndStyleHive()) {
            return false;
        }

        var carried = xenomorph.getPassengers()
            .stream()
            .filter(passenger -> passenger instanceof Ovomorph)
            .map(passenger -> (Ovomorph) passenger)
            .toList();

        if (carried.isEmpty()) {
            return false;
        }

        var banked = 0;

        for (var ovomorph : carried) {
            // The kill cap: the bank never refuses a carried egg, or the hauler would hold it forever. Past the cap the
            // egg is
            // taken but not stored, and a warning is logged, since reaching it means something is producing eggs in a
            // loop.
            if (location.localReserves().getCount(ovomorph.getType()) >= EGG_BANK_KILL_CAP) {
                com.alien.Alien.LOGGER.warn(
                    "Hive {}: egg bank is at or past the kill cap of {} - discarding a carried {} instead of banking"
                        + " it. Laying should have stopped at {}, so something is producing eggs in a loop.",
                    location.id(),
                    EGG_BANK_KILL_CAP,
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(ovomorph.getType()),
                    com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayingSensors.RESERVE_EGG_CAP
                );

                ovomorph.stopRiding();
                ovomorph.discard();
                banked++;
                continue;
            }

            if (!location.localReserves().tryAdd(ovomorph.getType(), 1)) {
                continue;
            }

            ovomorph.stopRiding();
            ovomorph.discard();
            banked++;
        }

        if (banked <= 0) {
            return false;
        }

        com.alien.Alien.LOGGER.info(
            "Egg haul BANKED at {}: nursery full, {} egg(s) added to the reserve (over cap is allowed) - hauler released.",
            xenomorph.blockPosition(),
            banked
        );
        return true;
    }

    /**
     * Where to root an egg the hive has no home for: the hauler's feet if free, otherwise the first free horizontal
     * neighbour with solid footing. Falls back to the feet even when crowded rather than freezing the hauler.
     */
    private static Vec3 findShelfSpot(Xenomorph xenomorph) {
        var feet = xenomorph.blockPosition();
        var level = xenomorph.level();
        var candidates = new BlockPos[] {
            feet,
            feet.north(),
            feet.south(),
            feet.east(),
            feet.west(),
            feet.north().east(),
            feet.north().west(),
            feet.south().east(),
            feet.south().west()
        };
        for (var candidate : candidates) {
            if (!level.getBlockState(candidate.below()).isSolid()) {
                continue;
            }
            if (!level.getBlockState(candidate).getCollisionShape(level, candidate).isEmpty()) {
                continue;
            }
            var center = Vec3.atBottomCenterOf(candidate);
            if (!isSpotTaken(xenomorph, center)) {
                return center;
            }
        }
        return Vec3.atBottomCenterOf(feet);
    }

    private static boolean isCarryingOvomorph(Xenomorph xenomorph) {
        return !getPassengerOvomorphs(xenomorph).isEmpty();
    }

    private static List<Ovomorph> getPassengerOvomorphs(Xenomorph xenomorph) {
        return xenomorph.getPassengers()
            .stream()
            .filter(passenger -> passenger instanceof Ovomorph)
            .map(passenger -> (Ovomorph) passenger)
            .toList();
    }

    private static Set<BlockPos> getFailedVents(Blackboard blackboard) {
        var failed = blackboard.getOrDefault(KEY_FAILED_VENTS, (Set<BlockPos>) null);
        return failed == null ? new HashSet<>() : new HashSet<>(failed);
    }

    private static void setFailedVents(Blackboard blackboard, Set<BlockPos> failedVents) {
        blackboard.set(KEY_FAILED_VENTS, failedVents);
    }

    /**
     * Plans the duct leg via the shared planner. Once a walk to the bed has failed, {@code ignoreProximity} is set so
     * the worthwhile-distance test can't veto the only route left.
     */
    private static void planVentLeg(Xenomorph xenomorph, BlockPos bed, Blackboard blackboard) {
        var walkFailed = blackboard.getOrDefault(KEY_WALK_FAILED, false);

        HiveVents.planInteriorLeg(xenomorph, bed, walkFailed).ifPresent(leg -> {
            blackboard.set(KEY_VENT_ENTRY, leg.entry());
            blackboard.set(KEY_VENT_EXIT, leg.exit());
        });
    }

    /**
     * The royal eggs go around: the hive's founding queen, or the empress sitting in it when there is none. An empress
     * lays like a queen, so her eggs ring her too.
     */
    private static @org.jetbrains.annotations.Nullable net.minecraft.world.entity.LivingEntity eggRoyal(
        ServerLevel serverLevel,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        var founderId = location.founderId();

        if (founderId != null && serverLevel.getEntity(founderId) instanceof Queen queen && queen.isAlive()) {
            return queen;
        }

        var empressId = location.sittingEmpressId();

        if (
            empressId != null
                && serverLevel.getEntity(
                    empressId
                ) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
                && empress.isAlive()
        ) {
            return empress;
        }

        return null;
    }

    /** A free cell in the queen's clutch zone (bounded patch in front of her), nearest to her first. */
    private static Optional<BlockPos> findQueenZoneSpot(Xenomorph xenomorph, Set<BlockPos> failedSpots) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return Optional.empty();
        }
        var location = resolveLocation(serverLevel, xenomorph);
        if (location == null) {
            return Optional.empty();
        }
        var queen = eggRoyal(serverLevel, location);
        if (queen == null) {
            return Optional.empty();
        }
        for (var pos : QueenEggZone.candidates(serverLevel, queen)) {
            // Claim check inside the loop, as in the bed search: one claimed cell must not hide the others.
            if (failedSpots.contains(pos) || isClaimedByOther(xenomorph, pos)) {
                continue;
            }
            return Optional.of(pos);
        }
        return Optional.empty();
    }

    /** Blackboard key: last tick we logged a "nowhere to put this egg" diagnostic (rate limit). */
    private static final StateKey<Integer> KEY_LAST_NO_DEST_LOG = StateKey.sensed("egg_no_destination_log_tick");

    private static final int NO_DEST_LOG_INTERVAL_TICKS = 200; // at most once per 10 s per hauler

    /**
     * Explains why a hauler holding an egg has nowhere to put it: which of the three destinations (host drop, nursery
     * bed, queen clutch zone) refused, and the counts behind each.
     */
    private static void logNoEggDestination(Xenomorph xenomorph, Blackboard blackboard) {
        int now = xenomorph.tickCount;
        int last = blackboard.getOrDefault(KEY_LAST_NO_DEST_LOG, -NO_DEST_LOG_INTERVAL_TICKS - 1);
        // Don't default to Integer.MIN_VALUE: (now - MIN_VALUE) overflows negative and would suppress the log forever.
        if (last <= now && now - last < NO_DEST_LOG_INTERVAL_TICKS) {
            return;
        }
        blackboard.set(KEY_LAST_NO_DEST_LOG, now);

        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        var location = resolveLocation(serverLevel, xenomorph);
        if (location == null) {
            com.alien.Alien.LOGGER.info(
                "Egg haul STUCK: {} at {} is holding an egg but belongs to NO hive location.",
                xenomorph.getType().getDescriptionId(),
                xenomorph.blockPosition()
            );
            return;
        }

        int eggChambers = 0;
        int freeBeds = 0;
        int occupiedBeds = 0;
        int unloadedChambers = 0;
        for (var chamber : eggDestinationChunks(serverLevel, location, xenomorph.chunkPosition())) {
            eggChambers++;
            if (!serverLevel.isLoaded(chamber.getWorldPosition())) {
                unloadedChambers++;
                continue;
            }
            for (var bed : HiveChamberSlots.eggBedSlots(serverLevel, location, chamber)) {
                if (isBedOccupied(serverLevel, bed)) {
                    occupiedBeds++;
                } else {
                    freeBeds++;
                }
            }
        }

        var failedSpots = getFailedSpots(blackboard);
        var queen = eggRoyal(serverLevel, location);
        int queenZoneFree = queen == null ? -1 : QueenEggZone.candidates(serverLevel, queen).size();

        com.alien.Alien.LOGGER.info(
            "Egg haul STUCK at {}: hive {} has {} egg chamber(s) ({} unloaded), {} free bed(s), {} occupied; "
                + "queen clutch zone has {} free cell(s) (queen {}); {} spot(s) on this hauler's failed list. "
                + "No destination accepted the egg.",
            xenomorph.blockPosition(),
            location.id(),
            eggChambers,
            unloadedChambers,
            freeBeds,
            occupiedBeds,
            queenZoneFree,
            queen == null ? "MISSING" : "alive",
            failedSpots.size()
        );
    }

    /**
     * The hive this hauler belongs to. getByChunk only resolves claimed chunks, so a hauler just outside the claim
     * falls back to the nearest hive in this dimension.
     */
    private static com.alien.common.gameplay.hive.location.HiveLocation resolveLocation(
        ServerLevel serverLevel,
        Xenomorph xenomorph
    ) {
        var byChunk = HiveLocationRegistry.INSTANCE.getByChunk(
            serverLevel.dimension(),
            xenomorph.chunkPosition()
        );
        if (byChunk != null) {
            return byChunk;
        }
        return HiveLocationRegistry.INSTANCE.findNearestInDim(
            serverLevel.dimension(),
            xenomorph.blockPosition()
        );
    }

    /**
     * The nearest free egg-chamber bed in the drone's hive: chambers by distance, beds from the tendril-floor slots,
     * free when no rooted ovomorph sits on it. Empty means the nursery is full or absent and the caller uses the
     * queen's zone.
     */
    private static Optional<BlockPos> findChamberBedSpot(Xenomorph xenomorph, Set<BlockPos> failedSpots) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return Optional.empty();
        }
        var location = resolveLocation(serverLevel, xenomorph);
        if (location == null) {
            return Optional.empty();
        }
        var here = xenomorph.chunkPosition();
        var chambers = eggDestinationChunks(serverLevel, location, here);
        if (chambers.isEmpty()) {
            return Optional.empty();
        }

        for (var chamber : chambers) {
            if (!serverLevel.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var bed : HiveChamberSlots.eggBedSlots(serverLevel, location, chamber)) {
                // The claim check must be inside this loop: filtering the nearest bed afterwards collapsed the whole
                // search to
                // empty whenever that one bed was claimed, and haulers converging on one nursery livelocked.
                if (failedSpots.contains(bed) || isBedOccupied(serverLevel, bed) || isClaimedByOther(xenomorph, bed)) {
                    continue;
                }
                // No path pre-check: the navigator's follow range makes distant beds look unreachable even though the
                // walk or
                // duct handles them. Real navigation failures still reach failedSpots via NO_PATH.
                return Optional.of(bed);
            }
        }
        return Optional.empty();
    }

    /**
     * Where eggs go: egg chambers normally, the cluster chunks in build-free mode. Both the action and the diagnostic
     * must use this so they agree on which chunks are nurseries. Clusters are stamped here on demand (idempotent), so
     * there is no "built yet" flag to drift.
     */
    private static List<ChunkPos> eggDestinationChunks(
        ServerLevel serverLevel,
        com.alien.common.gameplay.hive.location.HiveLocation location,
        ChunkPos from
    ) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            var clusters = com.alien.common.gameplay.hive.config.BuildFreeClusters
                .eggClusterChunks(location, from);
            for (var cluster : clusters) {
                if (serverLevel.isLoaded(cluster.getWorldPosition())) {
                    com.alien.common.gameplay.hive.config.BuildFreeClusters
                        .stampCluster(serverLevel, location, cluster);
                }
            }
            return clusters;
        }

        var chambers = new ArrayList<ChunkPos>();
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (entry.getValue().contains("chamber_egg")) {
                chambers.add(entry.getKey());
            }
        }
        chambers.sort(Comparator.comparingInt(c -> Math.max(Math.abs(c.x - from.x), Math.abs(c.z - from.z))));
        return chambers;
    }

    /** A bed is occupied while a rooted ovomorph sits within a block of it. */
    private static boolean isBedOccupied(ServerLevel level, BlockPos bed) {
        var center = bed.getCenter();
        var box = new AABB(center.x - 1.0, bed.getY() - 1.0, center.z - 1.0, center.x + 1.0, bed.getY() + 2.0, center.z + 1.0);
        return !level.getEntitiesOfClass(
            Ovomorph.class,
            box,
            entity -> entity.getType().is(AlienEntityTypeTags.OVOMORPHS) && entity.isRooted.get()
        ).isEmpty();
    }

    private static Optional<BlockPos> findFreeEggSpot(
        Xenomorph xenomorph,
        Level level,
        BlockPos center,
        Predicate<BlockPos> isWalkable,
        Set<BlockPos> failedSpots
    ) {
        var gridAlignedCenter = alignToEggGrid(center);

        var viable = new ArrayList<BlockPos>();

        for (var offset : EGG_GRID_POS_OFFSETS) {
            var pos = gridAlignedCenter.offset(offset);

            var verticalSearchRange = 4;

            for (var dy = -verticalSearchRange; dy <= verticalSearchRange; dy++) {
                var adjustedPos = pos.above(dy);

                if (failedSpots.contains(adjustedPos)) {
                    continue;
                }

                var below = adjustedPos.below();

                if (!isWalkable.test(below)) {
                    continue;
                }

                var state = level.getBlockState(adjustedPos);
                var aboveState = level.getBlockState(adjustedPos.above());

                if (
                    (state.isAir() || state.canBeReplaced())
                        && (aboveState.isAir() || aboveState.canBeReplaced())
                        && level.getEntities(null, new AABB(adjustedPos)).isEmpty()
                        && hasOvomorphSpacing(level, adjustedPos)
                ) {
                    viable.add(adjustedPos.immutable());
                }
            }
        }

        viable.sort(Comparator.comparingDouble(pos -> pos.distSqr(gridAlignedCenter)));

        for (var i = 0; i < Math.min(viable.size(), MAX_PATH_VALIDATION_ATTEMPTS); i++) {
            var pos = viable.get(i);
            // A bed reachable through a duct is as good as one reachable on foot; the drop-off plans the duct leg once
            // the bed
            // is chosen.
            if (com.alien.common.gameplay.hive.vent.DuctRouting.canReach(xenomorph, pos, true)) {
                return Optional.of(pos);
            } else {
                failedSpots.add(pos);
            }
        }

        return Optional.empty();
    }

    private static BlockPos alignToEggGrid(BlockPos center) {
        var baseX = Math.floorDiv(center.getX(), EGG_GRID_SPACING_BLOCKS) * EGG_GRID_SPACING_BLOCKS;
        var baseZ = Math.floorDiv(center.getZ(), EGG_GRID_SPACING_BLOCKS) * EGG_GRID_SPACING_BLOCKS;
        return new BlockPos(baseX, center.getY(), baseZ);
    }

    private static boolean hasOvomorphSpacing(Level level, BlockPos pos) {
        var center = pos.getCenter();
        var halfSize = MIN_HORIZONTAL_OVOMORPH_SPACING_BLOCKS;
        var searchBox = new AABB(
            center.x - halfSize,
            pos.getY() - level.dimensionType().height(),
            center.z - halfSize,
            center.x + halfSize,
            pos.getY() + 5,
            center.z + halfSize
        );

        return level.getEntitiesOfClass(
            Ovomorph.class,
            searchBox,
            entity -> entity.getType().is(AlienEntityTypeTags.OVOMORPHS) && entity.isRooted.get()
        ).isEmpty();
    }

    private static Set<BlockPos> getFailedSpots(Blackboard blackboard) {
        return new HashSet<>(blackboard.getOrDefault(KEY_FAILED_SPOTS, List.<BlockPos>of()));
    }

    private static void rememberFailedSpot(Blackboard blackboard, BlockPos blockPos) {
        var failedSpots = getFailedSpots(blackboard);
        failedSpots.add(blockPos.immutable());
        setFailedSpots(blackboard, failedSpots);
    }

    private static void setFailedSpots(Blackboard blackboard, Set<BlockPos> failedSpots) {
        blackboard.set(
            KEY_FAILED_SPOTS,
            failedSpots.stream()
                .limit(MAX_REMEMBERED_FAILED_SPOTS)
                .toList()
        );
    }

    private static void scheduleSearchRetry(Blackboard blackboard, int currentTick) {
        blackboard.set(KEY_HAS_SEARCHED, false);
        blackboard.set(KEY_NEXT_SEARCH_TICK, currentTick + SEARCH_RETRY_DELAY_TICKS);
    }

    private static List<BlockPos> generateSpiralOffsets(int maxDist) {
        var step = EGG_GRID_SPACING_BLOCKS;
        var offsets = new ArrayList<BlockPos>();

        for (var dist = 0; dist <= maxDist; dist += step) {
            for (var dx = -dist; dx <= dist; dx += step) {
                var dz = dist - Math.abs(dx);

                offsets.add(new BlockPos(dx, 0, dz));

                if (dz != 0) {
                    offsets.add(new BlockPos(dx, 0, -dz));
                }
            }
        }

        return offsets;
    }

    private DropOffEggAction() {
        throw new UnsupportedOperationException();
    }
}
