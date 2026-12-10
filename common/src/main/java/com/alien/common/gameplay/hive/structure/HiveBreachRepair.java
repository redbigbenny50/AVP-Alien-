package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.structure.carve.CarveWorker;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Drones repair breaches instead of the world healing itself. Upkeep files a job here instead of re-stamping; the job
 * recruits up to {@link #CREW_SIZE} free drones/runners, steers them to the damage and holds them in the dig gait, and
 * only after {@link #REPAIR_WORK_TICKS} of work does the piece re-stamp via {@link HiveStructureUpkeep#restamp}. With
 * no free workers the wound stays open. Jobs are transient: after a reload upkeep re-detects the damage.
 */
public final class HiveBreachRepair {

    private HiveBreachRepair() {}

    /** Repair crews are small - a wound is not a construction site. */
    private static final int CREW_SIZE = 2;

    /** Most workers the whole hive may have out of the bank for breach repair at once. */
    private static final int RESERVE_CALLED_CAP = 6;

    /** Workers each hive has called up from its bank for repairs, until they die or leave the world. */
    private static final Map<HiveLocation, java.util.Set<UUID>> RESERVE_CALLED =
        java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** Visible work before the piece re-stamps: about 10 seconds of digging at the wound. */
    private static final int REPAIR_WORK_TICKS = 200;

    /** A drone or runner within 4 blocks of a damaged cell is working (and wears the dig gait). */
    private static final double WORK_RANGE_SQUARED = 4.0 * 4.0;

    private static final double STEER_SPEED = 1.0;

    /** Beat driven from the location tick. */
    public static final int TICK_INTERVAL = 20;

    /** A job dropped this many beats in a row (piece unresolvable / chunks unloaded) is quietly forgotten. */
    private static final int MAX_DEAD_BEATS = 15;

    /** One reserve call per breach per 15s, so a breach can't drain the bank. */
    private static final long RESERVE_CALL_COOLDOWN_TICKS = 300L;

    private static final int RESERVE_VENT_SEARCH_CHUNKS = 2;

    /** A chunk's width plus a margin, squared - "still in that chunk" without a hard edge to stand behind. */
    private static final double PLAYER_HOLD_RANGE_SQUARED = 20.0 * 20.0;

    /** How recently a player must have hit a mob to count as fighting (10 seconds). */
    private static final int RECENT_FIGHT_TICKS = 200;

    /**
     * How long a piece is left alone after a successful re-stamp: 2 minutes. A room that keeps re-breaking (built into
     * an aquifer or lava) could otherwise hold the whole shared repair/construction workforce (see
     * {@link #isOnRepairCrew}). A rate limit, not self-heal. Raise it if leaky hives spend all their labour on one
     * room; lower it if players can breach, wait and walk in before a crew arrives.
     */
    private static final long REPAIR_COOLDOWN_TICKS = 2400L;

    /** Retired cells per piece, bounded so a pathological piece cannot grow this without limit. */
    private static final int MAX_RETIRED_CELLS_PER_PIECE = 64;

    private static final class RepairJob {

        final List<BlockPos> breachCells;

        final List<UUID> workers = new ArrayList<>();

        int workTicksDone;

        int deadBeats;

        /** Workers already given their one duct ride to this breach - a shortcut, not a teleport loop. */
        final java.util.Set<UUID> ducted = new java.util.HashSet<>();

        /** Game time the reserves were last tapped for this breach, so a hole cannot drain the bank. */
        // Halved so now - lastReserveCallAt cannot overflow: at MIN_VALUE the cooldown read as never over, and the
        // first reserve call never happened.
        long lastReserveCallAt = Long.MIN_VALUE / 2;

        RepairJob(List<BlockPos> breachCells) {
            this.breachCells = breachCells;
        }
    }

    /** Active jobs per location, keyed by piece origin. Weakly held - a dead location takes its jobs with it. */
    private static final Map<HiveLocation, Map<ChunkPos, RepairJob>> JOBS = new WeakHashMap<>();

    /**
     * Corridor and wall cells broken outside any piece are jobs too, grouped like the timers (same chunk or within 8
     * blocks), keyed by a running number.
     */
    private static final Map<HiveLocation, Map<Integer, RepairJob>> LOOSE_JOBS = new WeakHashMap<>();

    private static int nextLooseJob;

    /** Game time each piece was last successfully re-stamped, so a wound cannot be re-taken the moment it heals. */
    private static final Map<HiveLocation, Map<ChunkPos, Long>> LAST_REPAIRED = new WeakHashMap<>();

    /** Cells a re-stamp has proven it cannot fix - see {@code HiveStructureUpkeep.markUnfixableCells}. */
    private static final Map<HiveLocation, Map<ChunkPos, java.util.Set<BlockPos>>> RETIRED_CELLS = new WeakHashMap<>();

    /** True while this piece is in its post-repair cooldown. Checked before the detector scans, so it costs nothing. */
    public static boolean isCoolingDown(ServerLevel level, HiveLocation location, ChunkPos originChunk) {
        var byChunk = LAST_REPAIRED.get(location);
        if (byChunk == null) {
            return false;
        }
        var last = byChunk.get(originChunk);
        return last != null && level.getGameTime() - last < REPAIR_COOLDOWN_TICKS;
    }

    /** The cells this piece has given up on, as a live view for the detector. Empty for almost every piece. */
    public static java.util.Set<BlockPos> retiredCells(HiveLocation location, ChunkPos originChunk) {
        var byChunk = RETIRED_CELLS.get(location);
        if (byChunk == null) {
            return java.util.Set.of();
        }
        var cells = byChunk.get(originChunk);
        return cells == null ? java.util.Set.of() : cells;
    }

    /**
     * Records cells still damaged after a re-stamp, so the detector stops reporting them. Transient on purpose: a
     * reload costs one re-learning repair, and a template later fixed gets repaired again without migration.
     */
    public static void retireUnfixableCells(HiveLocation location, ChunkPos originChunk, List<BlockPos> cells) {
        var byChunk = RETIRED_CELLS.computeIfAbsent(location, key -> new HashMap<>());
        var retired = byChunk.computeIfAbsent(originChunk, key -> new java.util.HashSet<>());
        for (var cell : cells) {
            if (retired.size() >= MAX_RETIRED_CELLS_PER_PIECE) {
                return;
            }
            retired.add(cell.immutable());
        }
    }

    /** Files (or refreshes) a repair job for a breached piece. Called by upkeep instead of re-stamping. */
    public static void noteBreach(HiveLocation location, ChunkPos originChunk, List<BlockPos> breachCells) {
        var jobs = JOBS.computeIfAbsent(location, key -> new HashMap<>());
        var existing = jobs.get(originChunk);
        if (existing != null) {
            // Keep the crew and the progress; just point them at the freshest picture of the damage.
            existing.breachCells.clear();
            existing.breachCells.addAll(breachCells);
            return;
        }
        jobs.put(originChunk, new RepairJob(new ArrayList<>(breachCells)));
    }

    /** True when this piece already has a crew on the way - upkeep skips filing duplicates. */
    public static boolean hasJob(HiveLocation location, ChunkPos originChunk) {
        var jobs = JOBS.get(location);
        return jobs != null && jobs.containsKey(originChunk);
    }

    /** Drives every open piece job for this location: recruit, steer, animate, and re-stamp on completion. */
    public static void tick(ServerLevel level, HiveLocation location) {
        // hiveRepair (or maintenance) off: no crew works, and any crew already out goes back to its jobs.
        if (HiveRepairRules.repairsOff(level)) {
            standDown(level, location);
            return;
        }
        tickJobs(level, location, JOBS.get(location), false, Integer.MAX_VALUE);
    }

    /** Drops every repair job this hive has, releasing its drones. Cheap when there are none. */
    public static void standDown(ServerLevel level, HiveLocation location) {
        for (var jobs : java.util.List.of(JOBS, LOOSE_JOBS)) {
            var byKey = jobs.remove(location);
            if (byKey == null) {
                continue;
            }
            for (var job : byKey.values()) {
                releaseAll(level, job);
            }
        }
    }

    /** Drives the loose (corridor / wall) jobs; {@code budget} caps the cells a finished crew restores per beat. */
    public static void tickLoose(ServerLevel level, HiveLocation location, int budget) {
        if (HiveRepairRules.repairsOff(level)) {
            standDown(level, location);
            return;
        }
        tickJobs(level, location, LOOSE_JOBS.get(location), true, budget);
    }

    /** Files broken loose cells into jobs: a cell joins a job in the same chunk or within 8 blocks, else starts one. */
    public static void noteLooseCells(HiveLocation location, java.util.Collection<BlockPos> flagged) {
        var jobs = LOOSE_JOBS.computeIfAbsent(location, key -> new HashMap<>());
        var assigned = new java.util.HashSet<BlockPos>();
        for (var job : jobs.values()) {
            assigned.addAll(job.breachCells);
        }
        for (var cell : flagged) {
            if (assigned.contains(cell)) {
                continue;
            }
            RepairJob home = null;
            for (var job : jobs.values()) {
                for (var other : job.breachCells) {
                    if (
                        ChunkPos.asLong(other) == ChunkPos.asLong(cell) || other.distSqr(cell) <= HiveRepairRules.GROUP_RANGE
                            * HiveRepairRules.GROUP_RANGE
                    ) {
                        home = job;
                        break;
                    }
                }
                if (home != null) {
                    break;
                }
            }
            if (home == null) {
                home = new RepairJob(new ArrayList<>());
                jobs.put(nextLooseJob++, home);
            }
            home.breachCells.add(cell.immutable());
            assigned.add(cell);
        }
    }

    private static <K> void tickJobs(ServerLevel level, HiveLocation location, Map<K, RepairJob> jobs, boolean loose, int budget) {
        if (jobs == null || jobs.isEmpty()) {
            return;
        }
        var now = level.getGameTime();
        for (var iterator = jobs.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var job = entry.getValue();
            ChunkPos origin = null;
            HiveLocation.BuiltPlacement placement = null;
            if (!loose) {
                origin = (ChunkPos) entry.getKey();
                placement = location.builtPlacements().get(origin);
                if (placement == null || job.breachCells.isEmpty()) {
                    releaseAll(level, job);
                    iterator.remove(); // piece gone from the record - nothing to repair
                    continue;
                }
            } else if (job.breachCells.isEmpty()) {
                releaseAll(level, job);
                iterator.remove();
                continue;
            }
            var loaded = loose ? level.isLoaded(job.breachCells.get(0)) : chunksLoaded(level, origin);
            if (!loaded) {
                if (++job.deadBeats >= MAX_DEAD_BEATS) {
                    releaseAll(level, job);
                    iterator.remove(); // wandered out of the loaded world; re-detected / re-filed on return
                }
                continue;
            }
            job.deadBeats = 0;

            // When the hive comes back from unloaded, damage from before that is restored on the spot (the player had
            // left).
            // Blocks broken since then wait for the timer and a drone.
            if (HiveRepairRules.isInstant(location, job.breachCells, now)) {
                releaseAll(level, job);
                if (complete(level, location, job, loose, origin, placement, budget)) {
                    iterator.remove();
                }
                continue;
            }

            // A 5-minute wait first, one timer per group of nearby breaks, from the first break.
            if (!HiveRepairRules.timerDone(location, job.breachCells, now)) {
                releaseAll(level, job);
                continue;
            }

            // Don't send a crew while a player is in the hole's chunk or farming the breach from close by; the job
            // stays and
            // the repair is postponed.
            if (HiveRepairRules.playerInChunkOf(level, job.breachCells) || playerHolding(level, job)) {
                releaseAll(level, job);
                continue;
            }

            recruit(level, location, job);

            var working = 0;
            for (var workerIterator = job.workers.iterator(); workerIterator.hasNext();) {
                var id = workerIterator.next();
                if (
                    !(level.getEntity(id) instanceof Xenomorph drone)
                        || !(drone instanceof CarveWorker worker)
                        || !drone.isAlive()
                        || drone.getTarget() != null
                ) {
                    workerIterator.remove(); // died, unloaded, or found a fight - replaced next beat
                    continue;
                }
                var cell = nearestCell(job.breachCells, drone.blockPosition());
                if (drone.distanceToSqr(cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5) <= WORK_RANGE_SQUARED) {
                    // At the wound: wear the dig gait (the synced accessor each caste's animator reads) and count as
                    // working.
                    if (worker.carveDigMode().get() != 1) {
                        worker.carveDigMode().set(1);
                    }
                    drone.getLookControl().setLookAt(cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5);
                    working++;
                } else {
                    if (worker.carveDigMode().get() != 0) {
                        worker.carveDigMode().set(0);
                    }
                    if (drone.getNavigation().isDone()) {
                        // Take a duct first if one shortens the trip - one ride per worker per breach.
                        if (!job.ducted.contains(id)) {
                            job.ducted.add(id);
                            var leg = HiveVents.planInteriorLeg(drone, cell, false);
                            if (leg.isPresent() && HiveVents.ductTravel(drone, leg.get().entry(), leg.get().exit())) {
                                continue; // emerged elsewhere - steer from the new spot next beat
                            }
                        }
                        drone.getNavigation().moveTo(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5, STEER_SPEED);
                    }
                }
            }

            if (working > 0) {
                job.workTicksDone += TICK_INTERVAL;
            }
            if (job.workTicksDone >= REPAIR_WORK_TICKS) {
                releaseAll(level, job);
                if (complete(level, location, job, loose, origin, placement, budget)) {
                    iterator.remove();
                }
            }
        }
    }

    /**
     * Puts the job's damage back. True when the job is finished (a loose job may need more beats to restore every
     * cell).
     */
    private static boolean complete(
        ServerLevel level,
        HiveLocation location,
        RepairJob job,
        boolean loose,
        ChunkPos origin,
        HiveLocation.BuiltPlacement placement,
        int budget
    ) {
        if (loose) {
            var done = HiveStructureUpkeep.restoreCells(level, location, new ArrayList<>(job.breachCells), budget);
            job.breachCells.removeAll(done);
            HiveRepairRules.forget(location, done);
            return job.breachCells.isEmpty();
        }
        var cells = new ArrayList<>(job.breachCells);
        if (HiveStructureUpkeep.restamp(level, location, origin, placement)) {
            // Stamp the cooldown only on a re-stamp that actually landed; a bailed re-stamp repaired nothing.
            LAST_REPAIRED
                .computeIfAbsent(location, key -> new HashMap<>())
                .put(origin, level.getGameTime());
            HiveRepairRules.forget(location, cells);
            com.alien.Alien.LOGGER.info("Hive: breach at {} repaired for location {}", origin, location.id());
        }
        return true;
    }

    /** Tops the crew up to size from free drones/runners - the carve crews' freedom rules, minus the site coupling. */
    /**
     * True when this drone is on a repair crew anywhere. {@code CarveWorkers.hasRealTask} consults this, so a carve
     * site won't recruit a repairing drone and releases one drafted onto a repair crew. The recruiter makes no
     * reciprocal check, which gives repair first claim. Fast-pathed on the empty map.
     */
    public static boolean isOnRepairCrew(UUID droneId) {
        if (JOBS.isEmpty() && LOOSE_JOBS.isEmpty()) {
            return false;
        }

        for (var byChunk : JOBS.values()) {
            for (var job : byChunk.values()) {
                if (job.workers.contains(droneId)) {
                    return true;
                }
            }
        }
        for (var byId : LOOSE_JOBS.values()) {
            for (var job : byId.values()) {
                if (job.workers.contains(droneId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void recruit(ServerLevel level, HiveLocation location, RepairJob job) {
        if (job.workers.size() >= CREW_SIZE) {
            return;
        }
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.DRONES) && !entry.getKey().is(AlienEntityTypeTags.RUNNERS)) {
                continue;
            }
            for (UUID id : new ArrayList<>(entry.getValue())) {
                if (job.workers.size() >= CREW_SIZE) {
                    return;
                }
                if (job.workers.contains(id)) {
                    continue;
                }
                if (!(level.getEntity(id) instanceof Xenomorph drone) || !(drone instanceof CarveWorker) || !drone.isAlive()) {
                    continue;
                }
                if (drone.getTarget() != null || hasRealTask(drone)) {
                    continue;
                }
                job.workers.add(id);
            }
        }

        callUpReserves(level, location, job);
    }

    /**
     * Pulls a worker from the hive's reserves at a vent near the breach when nobody loaded is free (unloaded xenomorphs
     * can only be reached through the reserves, as in {@code VentDefenseTask}). Limited to one call per
     * {@link #RESERVE_CALL_COOLDOWN_TICKS} per breach and only up to {@code CREW_SIZE}, so a breach can't empty the
     * bank.
     */
    private static void callUpReserves(ServerLevel level, HiveLocation location, RepairJob job) {
        if (job.workers.size() >= CREW_SIZE || job.breachCells.isEmpty()) {
            return;
        }

        // Hive-wide ceiling on workers called up from the bank: a worker dropped from its crew for a fight stays alive,
        // so
        // harassing the crew could otherwise pull a fresh one every beat. Called-up workers count until they die or
        // leave.
        var called = RESERVE_CALLED.computeIfAbsent(location, $ -> java.util.Collections.synchronizedSet(new java.util.HashSet<>()));
        called.removeIf(id -> !(level.getEntity(id) instanceof Xenomorph alive) || !alive.isAlive());
        if (called.size() >= RESERVE_CALLED_CAP) {
            return;
        }

        var now = level.getGameTime();
        if (now - job.lastReserveCallAt < RESERVE_CALL_COOLDOWN_TICKS) {
            return;
        }

        var breach = job.breachCells.get(0);
        var vents = HiveVents.ventsNear(location.ventManager(), breach, RESERVE_VENT_SEARCH_CHUNKS, null);
        if (vents.isEmpty()) {
            return; // nowhere for them to come out - the hive has no vent near this wound
        }

        for (var vent : vents) {
            if (job.workers.size() >= CREW_SIZE || called.size() >= RESERVE_CALLED_CAP) {
                return;
            }

            var emergence = HiveVents.emergencePosNear(level, vent);
            if (emergence == null) {
                continue; // that mouth is blocked
            }

            var type = pickReserveWorkerType(location);
            if (type == null) {
                return; // the bank holds no drones or runners
            }

            var worker = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, emergence);
            if (worker == null) {
                continue;
            }

            job.lastReserveCallAt = now;
            job.workers.add(worker.getUUID());
            called.add(worker.getUUID());
            com.alien.Alien.LOGGER.info(
                "Hive at {}: called a worker up from reserves at {} to repair a breach.",
                location.centerPos(),
                emergence
            );
        }
    }

    /** A reserve caste that can actually carve - only Drone and Runner implement CarveWorker. */
    private static @org.jetbrains.annotations.Nullable EntityType<?> pickReserveWorkerType(HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }

        // Drones first, runners second, resolved for this strain (same CasteResolver route VentDefenseTask uses).
        for (var caste : java.util.List.of(AlienEntityTypeTags.DRONES, AlienEntityTypeTags.RUNNERS)) {
            var type = com.alien.common.gameplay.hive.economy.CasteResolver.entityTypeForCaste(variant, caste);

            // getReliableCount, not getCount: getCount is the abstract bank only and misses the identity list.
            if (type != null && location.localReserves().getReliableCount(type) > 0) {
                return type;
            }
        }
        return null;
    }

    /** Mirror of the carve crews' "is it actually free" test. */
    private static boolean hasRealTask(Xenomorph drone) {
        return com.alien.common.gameplay.hive.party.EggDutyGuard.isOnEggDuty(drone)
            || drone.partyMembership() != null
            || drone.isVehicle()
            || drone.isMarkedForReserveReturn();
    }

    /**
     * Whether a player is close enough to the breach to be farming it: in its chunk plus a small margin. A player being
     * fought doesn't count - the defence handles them and repair resumes behind.
     */
    private static boolean playerHolding(ServerLevel level, RepairJob job) {
        for (var cell : job.breachCells) {
            for (var player : level.players()) {
                // Creative and spectator players don't hold the breach: they can't farm the crew, and a builder would
                // stall it.
                if (player.isSpectator() || player.isCreative() || !player.isAlive()) {
                    continue;
                }

                // Already engaged: the garrison has them, so the crew can work behind the fight.
                // By time, not by reference: the last mob a player hit stays set until it dies, so one old hit on a
                // fleeing mob meant the player never held a breach again.
                if (
                    player.getLastHurtByMob() != null
                        || (player.getLastHurtMob() != null && player.tickCount - player.getLastHurtMobTimestamp() < RECENT_FIGHT_TICKS)
                ) {
                    continue;
                }

                if (player.distanceToSqr(cell.getX() + 0.5, cell.getY() + 0.5, cell.getZ() + 0.5) <= PLAYER_HOLD_RANGE_SQUARED) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void releaseAll(ServerLevel level, RepairJob job) {
        for (UUID id : job.workers) {
            if (level.getEntity(id) instanceof CarveWorker worker && worker.carveDigMode().get() != 0) {
                worker.carveDigMode().set(0);
            }
        }
        job.workers.clear();
    }

    private static boolean chunksLoaded(ServerLevel level, ChunkPos origin) {
        return level.isLoaded(origin.getWorldPosition());
    }

    private static BlockPos nearestCell(List<BlockPos> cells, BlockPos from) {
        BlockPos best = cells.get(0);
        var bestDist = Double.MAX_VALUE;
        for (BlockPos cell : cells) {
            var dist = cell.distSqr(from);
            if (dist < bestDist) {
                bestDist = dist;
                best = cell;
            }
        }
        return best;
    }
}
