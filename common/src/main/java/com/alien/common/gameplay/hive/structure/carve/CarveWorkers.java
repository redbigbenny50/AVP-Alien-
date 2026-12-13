package com.alien.common.gameplay.hive.structure.carve;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.EggDutyGuard;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

/**
 * The carve crew: sources, steers and releases the drones and runners that visibly dig and resin a {@link CarveSite}.
 * Presentation and pacing only; {@link CarveSiteWork} changes the world whenever the site is staffed, so one stuck
 * drone can't wedge a build. Idle loaded workers are borrowed first, the shortfall spawned from reserves. Construction
 * is the lowest-priority job: a borrowed worker that gets a real task is released, a spawned one that is only defending
 * itself pauses. No free workers and nothing in reserve means no progress.
 */
public final class CarveWorkers {

    /** What a crew member does. Diggers clear clumps (dig pace); placers trail resin (fill pace). */
    public enum Role {
        DIGGER,
        PLACER
    }

    /** The staffing snapshot for one tick: how many active (not paused, not fighting) workers each track has. */
    public record Crew(
        int diggers,
        int placers
    ) {

        public boolean unstaffed() {
            return diggers == 0 && placers == 0;
        }
    }

    /** Up to 3 diggers and 2 placers. */
    static final int MAX_DIGGERS = 3;

    static final int MAX_PLACERS = 2;

    /** Crew maintenance cadence: top-up, release checks, steering nudges, animation re-dispatch. 3 seconds. */
    private static final int CREW_INTERVAL_TICKS = 60;

    /** Placers play {@code walk dig} at 50%, slower than the diggers' 70%. */
    private static final float PLACER_DIG_ANIMATION_SPEED = 0.5F;

    /** Steering speed for the navigation nudge (as in BroodBankTask: GOAP may fight it, but it converges). */
    private static final double STEER_SPEED = 1.0;

    private CarveWorkers() {}

    /**
     * One crew pass: validate the roster, top up from loaded workers then reserves, nudge everyone toward their front
     * and keep the dig gait playing. Returns the active staffing for pacing. Between maintenance beats it only resolves
     * and counts the (at most 5) rostered workers.
     */
    static Crew tick(
        ServerLevel level,
        HiveLocation location,
        CarveSite site,
        java.util.List<BlockPos> digFronts,
        @Nullable BlockPos fillFront
    ) {
        long now = level.getGameTime();
        var maintenance = now >= site.nextCrewTick;
        if (maintenance) {
            site.nextCrewTick = now + CREW_INTERVAL_TICKS;
        }

        var activeDiggers = 0;
        var activePlacers = 0;

        // Roster pass: resolve each rostered UUID, drop or pause per the release rules, steer and count the rest.
        for (var iterator = site.workers.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var worker = level.getEntity(entry.getKey());
            if (!(worker instanceof Xenomorph drone) || !(drone instanceof CarveWorker) || !drone.isAlive()) {
                // Dead, despawned or out of loaded range: off the roster (a dead spawned worker is not refunded). Clear
                // the
                // synced gait here too, or the client keeps playing the dig animation on a xenomorph no longer on any
                // roster.
                if (worker instanceof CarveWorker leaving && leaving.carveDigMode().get() != 0) {
                    leaving.carveDigMode().set(0);
                }

                iterator.remove();
                site.materializedWorkers.remove(entry.getKey());
                continue;
            }

            var materialized = site.materializedWorkers.contains(entry.getKey());
            if (drone.getTarget() != null) {
                if (materialized) {
                    // Paused while defending itself: keeps its slot, doesn't count toward pace, and drops the dig gait
                    // meanwhile.
                    if (((CarveWorker) drone).carveDigMode().get() != 0) {
                        ((CarveWorker) drone).carveDigMode().set(0);
                    }
                    continue;
                }
                release(drone, site, iterator);
                continue;
            }
            if (hasRealTask(drone)) {
                // A party, egg duty or a passenger outranks construction. A drafted spawned worker becomes a normal
                // member.
                release(drone, site, iterator);
                continue;
            }

            // Index before incrementing so each digger keeps a stable front across passes (site.workers is
            // insertion-ordered).
            var digIndex = activeDiggers;
            if (entry.getValue() == Role.DIGGER) {
                activeDiggers++;
            } else {
                activePlacers++;
            }

            if (maintenance) {
                var front = entry.getValue() == Role.DIGGER
                    ? (digFronts.isEmpty() ? null : digFronts.get(digIndex % digFronts.size()))
                    : fillFront;
                if (front != null && drone.getNavigation().isDone()) {
                    drone.getNavigation().moveTo(front.getX() + 0.5, front.getY(), front.getZ() + 0.5, STEER_SPEED);
                }
            }
            // The gait rides a synced mode flag; animation commands are client-side only. Each animator reads the mode.
            var mode = entry.getValue() == Role.DIGGER ? 1 : 2;
            if (((CarveWorker) drone).carveDigMode().get() != mode) {
                ((CarveWorker) drone).carveDigMode().set(mode);
            }
        }

        if (maintenance) {
            // The founding core gets diggers too, working alongside the queen on their own fronts; she stays digger of
            // record and the core's cadence divides by the whole crew (CarveSiteWork.coreDigIntervalTicks).
            var neededDiggers = MAX_DIGGERS - countRole(site, Role.DIGGER);
            var neededPlacers = MAX_PLACERS - countRole(site, Role.PLACER);
            if (neededDiggers > 0 || neededPlacers > 0) {
                var borrowed = borrowLoadedWorkers(level, location, site, neededDiggers, neededPlacers);
                neededDiggers -= borrowed[0];
                neededPlacers -= borrowed[1];
                var shortfall = neededDiggers + neededPlacers;
                if (shortfall > 0) {
                    materializeFromReserves(level, location, site, neededDiggers, neededPlacers);
                }
            }
        }

        return new Crew(activeDiggers, activePlacers);
    }

    /**
     * How long a marked worker gets to reach a vent before its departure is written off. Longer than BroodBankTask's
     * two-minute absorb grace, so a drone that can reach a vent is banked normally.
     */
    private static final long RESERVE_RETURN_GIVE_UP_TICKS = 3L * 60L * 20L;

    /**
     * Whether a marked worker's departure has plainly failed, so the mark is dropped and it can work again. Without
     * this the mark is permanent for a drone that wandered out of the slab (BroodBankTask's scan stops at the slab),
     * and the hive runs out of workers. Released rather than banked in place, so drones don't blink out in the open.
     */
    private static boolean releaseStaleReserveMark(Xenomorph drone) {
        if (!drone.isMarkedForReserveReturn()) {
            return false;
        }

        var elapsed = drone.level().getGameTime() - drone.reserveReturnMarkedAtTick();
        if (elapsed < RESERVE_RETURN_GIVE_UP_TICKS) {
            return false;
        }

        drone.clearReserveReturnMark();
        Alien.LOGGER.info(
            "Hive: carve worker {} never reached a vent after {}t - dropping its reserve-return mark so it can work again.",
            drone.getUUID(),
            elapsed
        );
        return true;
    }

    /**
     * Whether this xenomorph is already committed to hive work. Public so combat targeting asks the same question (see
     * XenomorphTargetSensors.applyWorkerDutyDisarm).
     */
    public static boolean isOnHiveDuty(Xenomorph drone) {
        return hasRealTask(drone);
    }

    /**
     * The free-of-a-task test minus the attack-target clause (handled separately so spawned workers can pause): egg
     * duty, a party, a passenger, a pending reserve return or a repair crew all count as busy.
     */
    private static boolean hasRealTask(Xenomorph drone) {
        // A worker marked for reserve return is leaving for a vent; re-drafting it would strand it marked and busy.
        return EggDutyGuard.isOnEggDuty(drone)
            || drone.partyMembership() != null
            || drone.isVehicle()
            || drone.isMarkedForReserveReturn()
            // A hole in the wall outranks a new corridor: repair and construction share the free-drone pool.
            || com.alien.common.gameplay.hive.structure.HiveBreachRepair.isOnRepairCrew(drone.getUUID());
    }

    private static void release(Xenomorph drone, CarveSite site, java.util.Iterator<Map.Entry<UUID, Role>> iterator) {
        iterator.remove();
        site.materializedWorkers.remove(drone.getUUID());
        // Lower the synced gait mode; the client animator returns to normal locomotion.
        if (((CarveWorker) drone).carveDigMode().get() != 0) {
            ((CarveWorker) drone).carveDigMode().set(0);
        }
    }

    private static int countRole(CarveSite site, Role role) {
        var count = 0;
        for (Role r : site.workers.values()) {
            if (r == role) {
                count++;
            }
        }
        return count;
    }

    /**
     * Borrows idle loaded workers (drones or runners) that pass the free test. Returns {diggersAdded, placersAdded}.
     */
    private static int[] borrowLoadedWorkers(
        ServerLevel level,
        HiveLocation location,
        CarveSite site,
        int neededDiggers,
        int neededPlacers
    ) {
        var added = new int[] { 0, 0 };
        for (var entry : location.loadedMembersByType().entrySet()) {
            // Both worker castes crew a site.
            if (!entry.getKey().is(AlienEntityTypeTags.DRONES) && !entry.getKey().is(AlienEntityTypeTags.RUNNERS)) {
                continue;
            }
            for (UUID id : new ArrayList<>(entry.getValue())) {
                if (added[0] >= neededDiggers && added[1] >= neededPlacers) {
                    return added;
                }
                if (site.workers.containsKey(id)) {
                    continue; // already on this site
                }
                if (!(level.getEntity(id) instanceof Xenomorph drone) || !(drone instanceof CarveWorker) || !drone.isAlive()) {
                    continue;
                }
                // Ask before the busy test: a stale mark reads as busy and would skip this drone forever.
                releaseStaleReserveMark(drone);

                if (drone.getTarget() != null || hasRealTask(drone)) {
                    continue;
                }
                assign(site, drone.getUUID(), added, neededDiggers, neededPlacers, false);
            }
        }
        return added;
    }

    /**
     * Spawns the shortfall from reserves just inside the connected (already built) piece, so workers walk in through
     * the doorway.
     */
    private static void materializeFromReserves(
        ServerLevel level,
        HiveLocation location,
        CarveSite site,
        int neededDiggers,
        int neededPlacers
    ) {
        var reserves = location.localReserves();
        // Either worker caste can be spawned for a crew. Banked identity members count too: disband folds the crew
        // back as identity entries, so leaving them out would drain the abstract bank build after build.
        var workerTypes = new ArrayList<EntityType<?>>();
        for (var type : reserves.getReliableAvailableEntityTypes()) {
            if (type.is(AlienEntityTypeTags.DRONES) || type.is(AlienEntityTypeTags.RUNNERS)) {
                workerTypes.add(type);
            }
        }
        if (workerTypes.isEmpty()) {
            return;
        }

        BlockPos spawnPos;
        var socket = site.connectedTo();
        if (socket != null) {
            var facing = socket.facing();
            var refX = socket.chunk().getMinBlockX() + 8 + facing.getStepX() * 8;
            var refZ = socket.chunk().getMinBlockZ() + 8 + facing.getStepZ() * 8;
            spawnPos = new BlockPos(refX - facing.getStepX() * 3, site.floorY() + 1, refZ - facing.getStepZ() * 3);
        } else {
            // Founding core: no doorway yet, so the first workers hatch beside the queen in the chamber she has dug
            // (fill only
            // starts once a quarter of the volume is open).
            spawnPos = new BlockPos(location.centerPos().getX(), site.floorY() + 1, location.centerPos().getZ());
        }

        var added = new int[] { 0, 0 };
        var progressed = true;
        while (progressed && (added[0] < neededDiggers || added[1] < neededPlacers)) {
            progressed = false;
            for (var type : workerTypes) {
                if (added[0] >= neededDiggers && added[1] >= neededPlacers) {
                    return;
                }
                // A banked identity member first (whole saved entity, its own genes and data), then the bank.
                var jitteredPos = BlockPos.containing(
                    spawnPos.getX() + (level.random.nextDouble() - 0.5) * 2.0,
                    spawnPos.getY(),
                    spawnPos.getZ() + (level.random.nextDouble() - 0.5) * 2.0
                );
                var restored = com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner
                    .trySpawnIdentityReserve(level, location, type, jitteredPos);
                if (restored != null) {
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil.markSpawnedFromReserves(restored);
                    if (restored instanceof Mob mob) {
                        mob.setPersistenceRequired();
                    }
                    assign(site, restored.getUUID(), added, neededDiggers, neededPlacers, true);
                    progressed = true;
                    continue;
                }
                if (!reserves.trySpawn(type)) {
                    continue;
                }
                var entity = type.create(level);
                if (entity == null) {
                    reserves.addBrood(type, 1); // refund the unit taken above
                    continue;
                }
                var jitterX = spawnPos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                var jitterZ = spawnPos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                entity.moveTo(jitterX, spawnPos.getY(), jitterZ, level.random.nextFloat() * 360.0F, 0.0F);
                if (entity instanceof Mob mob) {
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                        .finalizePrepaidSpawn(level, mob, spawnPos);
                    mob.setPersistenceRequired();
                }
                level.addFreshEntityWithPassengers(entity);
                if (level.getEntity(entity.getUUID()) != entity) {
                    reserves.addBrood(type, 1); // another mod cancelled the join: refund, don't assign a ghost
                    continue;
                }
                assign(site, entity.getUUID(), added, neededDiggers, neededPlacers, true);
                progressed = true;
            }
        }
    }

    private static void assign(
        CarveSite site,
        UUID id,
        int[] added,
        int neededDiggers,
        int neededPlacers,
        boolean materialized
    ) {
        // Diggers first: excavation leads and the fill can't outrun it anyway.
        if (added[0] < neededDiggers) {
            site.workers.put(id, Role.DIGGER);
            added[0]++;
        } else if (added[1] < neededPlacers) {
            site.workers.put(id, Role.PLACER);
            added[1]++;
        } else {
            return;
        }
        if (materialized) {
            site.materializedWorkers.add(id);
        }
    }

    /** Close enough to a vent to fold into it right at disband; the same reach the brood bank uses. */
    private static final double DISBAND_VENT_RANGE_SQUARED = 4.0 * 4.0;

    /**
     * Clears a dig gait left on a loaded xenomorph that is on no carve site, e.g. one whose site ended while the roster
     * could not resolve it. The flag is synced but not saved, so a reload already resets it. Cheap: one map lookup,
     * only when the flag is set.
     */
    public static void clearStaleDigGait(Xenomorph xenomorph) {
        if (!(xenomorph instanceof CarveWorker worker) || worker.carveDigMode().get() == 0) {
            return;
        }

        var location = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver
            .reserveReturnLocation(xenomorph);

        if (location != null) {
            var site = location.activeCarveSite();
            if (site != null && site.workers.containsKey(xenomorph.getUUID())) {
                return; // genuinely on the crew
            }
        }

        worker.carveDigMode().set(0);
    }

    /**
     * Completion (or never-wedge fallback): spawned workers already at a vent fold back into reserves identity-intact;
     * the rest are marked and handed to BroodBankTask to walk to a vent first, so the crew doesn't vanish mid-air. A
     * hive with no vents absorbs them at once. Borrowed workers just get their gait back.
     */
    static void disband(ServerLevel level, HiveLocation location, CarveSite site) {
        for (UUID id : new ArrayList<>(site.workers.keySet())) {
            if (!(level.getEntity(id) instanceof Xenomorph drone) || !(drone instanceof CarveWorker) || !drone.isAlive()) {
                continue;
            }
            if (site.materializedWorkers.contains(id)) {
                var vent = com.alien.common.gameplay.hive.economy.BroodBankTask.nearestVent(location, drone.blockPosition());

                if (
                    vent == null
                        || drone.distanceToSqr(vent.getX() + 0.5, vent.getY() + 0.5, vent.getZ() + 0.5) <= DISBAND_VENT_RANGE_SQUARED
                ) {
                    // At a vent already (or the hive has none): fold in now.
                    if (
                        !com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(drone) && location.localReserves()
                            .addReturningIdentityMember(drone)
                    ) {
                        level.playSound(
                            null,
                            drone.getX(),
                            drone.getY(),
                            drone.getZ(),
                            SoundEvents.BEEHIVE_ENTER,
                            SoundSource.HOSTILE,
                            0.6F,
                            0.9F
                        );
                        drone.discard();
                        continue;
                    }
                    // Variant mismatch (shouldn't happen for the hive's own reserves): leave it in the world as a
                    // member.
                    Alien.LOGGER.warn(
                        "Hive at {}: could not fold carve worker {} back into reserves - leaving it as a member.",
                        location.centerPos(),
                        id
                    );
                } else {
                    // Not at a vent yet: mark it and start it walking; BroodBankTask takes over on the hive's loaded
                    // cadence.
                    drone.markForReserveReturn(level.getGameTime());
                    drone.getNavigation().moveTo(vent.getX() + 0.5, vent.getY(), vent.getZ() + 0.5, 1.0);
                }
            }
            if (((CarveWorker) drone).carveDigMode().get() != 0) {
                ((CarveWorker) drone).carveDigMode().set(0);
            }
        }
        site.workers.clear();
        site.materializedWorkers.clear();
    }
}
