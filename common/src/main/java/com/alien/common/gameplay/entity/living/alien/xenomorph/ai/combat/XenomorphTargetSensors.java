package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class XenomorphTargetSensors {

    /**
     * How many attackable candidates the nearest-first scan collects before it stops: enough that the filters below
     * rarely empty the list, few enough that raycast cost does not scale with nearby animal count.
     */
    private static final int MAX_SCANNED_TARGETS = 4;

    /**
     * A remembered nearest-first scan, so the raycasts are not repeated on every condition check. Kept on the xeno
     * itself: a shared map would keep xenos that appear in each other's scans alive forever.
     */
    public record TargetScan(
        int tick,
        List<LivingEntity> found
    ) {}

    /** How long a scan stays good. Vanilla's own target goal re-scans every 10 ticks. */
    private static final int TARGET_SCAN_CACHE_TICKS = 4;

    public static final Sensor.Mono<Xenomorph, List<LivingEntity>> NEARBY_ATTACKABLE_TARGETS = Sensors.map(
        GOAPSensors.NEARBY_ATTACKABLE_TARGETS_KEY,
        xenomorph -> {
            var targets = new ArrayList<LivingEntity>();
            var currentTarget = xenomorph.getTarget();

            // Nearest-first and stop early: canAcquireTarget ends in a raycast, so scanning every sensed entity near a
            // herd was the mod's biggest tick cost. Keep a few, since the filters below only remove. Only this scan is
            // cached (just-goap re-checks conditions every tick); the filters below re-run on live state every call.
            var scan = xenomorph.getTargetScan();

            if (
                scan == null
                    || scan.tick() > xenomorph.tickCount
                    || xenomorph.tickCount - scan.tick() >= TARGET_SCAN_CACHE_TICKS
            ) {
                var candidates = new ArrayList<>(xenomorph.getEntitySenseCache().getByClass(LivingEntity.class));

                candidates.sort(
                    java.util.Comparator.comparingDouble(candidate -> xenomorph.distanceToSqr((LivingEntity) candidate))
                );

                var found = new ArrayList<LivingEntity>();

                for (var livingEntity : candidates) {
                    if (found.size() >= MAX_SCANNED_TARGETS) {
                        break;
                    }

                    if (
                        canKeepCurrentTarget(xenomorph, currentTarget, livingEntity)
                            // Boilers are blind: they take targets by sound (InvestigateVibrationAction) and from what
                            // hits them, never by sight, so they skip this sight-based pick.
                            || !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.boiler.Boiler)
                                && AlienPredicates.canAcquireTarget(xenomorph, livingEntity)
                    ) {
                        found.add(livingEntity);
                    }
                }

                scan = new TargetScan(xenomorph.tickCount, found);
                xenomorph.setTargetScan(scan);
            }

            for (var livingEntity : scan.found()) {
                if (livingEntity.isAlive()) {
                    targets.add(livingEntity);
                }
            }

            if (
                currentTarget != null
                    && !targets.contains(currentTarget)
                    && AlienPredicates.canContinueTargeting(xenomorph, currentTarget)
            ) {
                targets.add(currentTarget);
            }

            // Self-defence first: whatever hurt it in the last 10 s (25 s from above), or hurt it and is still close by
            // (the grudge leash keeps the stamp fresh), is added even without line of sight, since the nearest-first
            // scan could leave it off the list. If it survives the filters it becomes
            // the only target (see below). Ally rules still apply, and disarming duties run first and still win.
            var attacker = xenomorph.getLastHurtByMob();
            if (
                attacker == null
                    || !attacker.isAlive()
                    || !AlienPredicates.isRecentAttacker(xenomorph, attacker)
                    || !AlienPredicates.canTarget(xenomorph, attacker)
                    || com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isGivenUp(xenomorph, attacker)
            ) {
                attacker = null;
            } else if (!targets.contains(attacker)) {
                targets.add(attacker);
            }

            var hiveIntruderTarget = xenomorph.getHiveIntruderTargetOrNull();

            if (
                hiveIntruderTarget != null
                    && !targets.contains(hiveIntruderTarget)
                    && (hiveIntruderTarget == currentTarget || AlienPredicates.canAcquireTarget(xenomorph, hiveIntruderTarget))
            ) {
                targets.add(hiveIntruderTarget);
            }

            // Leashes and duty filters: a founding queen stays inside her claim, hive workers stay near the built hive,
            // and busy workers keep their jobs. Each is a no-op for xenos it does not apply to.
            applyFoundingLeash(xenomorph, targets);
            applyHiveWorkerLeash(xenomorph, targets);
            applyWorkerDutyDisarm(xenomorph, targets);
            applyTargetGiveUp(xenomorph, targets);
            applyEggDutyDisarm(xenomorph, targets);
            applyHostHuntSwitch(xenomorph, targets);

            // Self-defence priority (see above): an attacker that survived every filter is the target.
            var priority = attacker;
            if (priority != null && targets.contains(priority) && targets.size() > 1) {
                targets.removeIf(candidate -> candidate != priority);
            }

            return targets;
        }
    );

    /**
     * Removes any target outside the founding queen's claimed chunks. Only acts when {@code xenomorph} is a queen whose
     * current location is founded but not yet reproductive.
     */
    private static void applyFoundingLeash(Xenomorph xenomorph, List<LivingEntity> targets) {
        if (!(xenomorph instanceof Queen)) {
            return;
        }
        var location = foundingLocationOrNull(xenomorph);
        if (location == null) {
            return;
        }
        targets.removeIf(target -> !location.claimedChunks().contains(new ChunkPos(target.blockPosition())));
    }

    /** Matches AlienPredicates' RETALIATION_GRUDGE_TICKS: one definition of "just hurt me". */
    private static final int LEASH_RETALIATION_TICKS = 200;

    /**
     * A xenomorph already doing hive work (egg duty, a party, carrying, repair crew, returning to reserve) does not
     * drop it to fight, unless the hive has too few free defenders. Otherwise idle zombies in a cave hive stalled all
     * building. Self-defence is never disarmed: something already fighting it, or a rival alien, stays targetable.
     */
    private static void applyWorkerDutyDisarm(Xenomorph xenomorph, List<LivingEntity> targets) {
        if (targets.isEmpty() || !com.alien.common.gameplay.hive.structure.carve.CarveWorkers.isOnHiveDuty(xenomorph)) {
            return;
        }

        // Must match VentDefenseTask.MIN_DEFENDERS_BEFORE_CONSCRIPTION, or a worker withdrawn by that task would turn
        // and fight anyway.
        if (countLiveDefenders(xenomorph) < com.alien.common.gameplay.hive.defense.VentDefenseTask.MIN_DEFENDERS_BEFORE_CONSCRIPTION) {
            return; // The hive is down to its workers - everyone fights.
        }

        targets.removeIf(target -> {
            if (target.getLastHurtMob() == xenomorph || xenomorph.getLastHurtByMob() == target) {
                return false; // Already in a fight with us.
            }

            return !(target instanceof Alien rival && AlienPredicates.areAliensEnemies(xenomorph, rival));
        });
    }

    /**
     * How many loaded xenos in this hive are not committed to a job. Walks the location roster, not the world, so no
     * entity query is needed.
     */
    private static int countLiveDefenders(Xenomorph xenomorph) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            new ChunkPos(xenomorph.blockPosition())
        );

        if (
            location == null
                || !location.isAlive()
                || !(xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)
        ) {
            return 0;
        }

        var count = 0;

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!com.alien.common.gameplay.hive.defense.VentDefenseTask.isDefenderCasteType(entry.getKey())) {
                continue;
            }

            for (var uuid : entry.getValue()) {
                if (serverLevel.getEntity(uuid) instanceof Xenomorph member && member.isAlive()) {
                    count++;
                }
            }
        }

        return count;
    }

    private static void applyHiveWorkerLeash(Xenomorph xenomorph, List<LivingEntity> targets) {
        // Leash for hive workers: a non-royal in a live hive defends the built structure but does not chase prey
        // outside the chunks holding structure pieces (a claim is far larger). Party members are exempt; xenos outside
        // any live territory act wild. Royals are matched by the QUEENS tag, which includes empresses (Empress does not
        // extend Queen).
        if (xenomorph.getType().is(AlienEntityTypeTags.QUEENS)) {
            return;
        }
        if (xenomorph.partyMembership() != null) {
            return; // out on a surface/attack party - allowed to engage outside the hive
        }
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            new ChunkPos(xenomorph.blockPosition())
        );
        if (location == null || !location.isAlive()) {
            return;
        }
        var structureChunks = location.structurePieceByChunk();

        // The leash is about prey, not defence: rival aliens (strain battles happen out on claimed ground) and anything
        // that just hurt this xeno always stay targetable, so a worker is never pacified mid-fight.
        targets.removeIf(target -> {
            if (target instanceof Alien rival && AlienPredicates.areAliensEnemies(xenomorph, rival)) {
                return false;
            }
            if (
                xenomorph.getLastHurtByMob() == target
                    && xenomorph.tickCount - xenomorph.getLastHurtByMobTimestamp() < LEASH_RETALIATION_TICKS
            ) {
                return false;
            }
            // Build-free mode stamps no structure pieces, so the slab stands in for "inside the hive": without this the
            // leash would strip every target from every worker. The slab is still narrower than the claim.
            if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
                return !location.withinSlab(target.blockPosition().getY())
                    || !location.claimedChunks().contains(new ChunkPos(target.blockPosition()));
            }
            return !structureChunks.containsKey(new ChunkPos(target.blockPosition()));
        });
    }

    // ---- Target give-up ----
    // A xeno drops a target it is far from and has made no progress towards for a while (a wall in the way, or being
    // kited). A close, visible target is never dropped. Uses distance and the existing LOS check only; no pathfinding.

    /** Close AND visible = actively fighting; never give up inside this range. */
    private static final double ENGAGE_RANGE_SQUARED = 4.0 * 4.0;

    /** Must close by ~1 block to count as progress (ignore jitter). */
    private static final double PROGRESS_EPSILON_SQUARED = 1.0;

    /** ~6 s of no progress toward a far target before dropping it. */
    private static final int GIVE_UP_TICKS = 120;

    /** Transient per-xeno progress for the current target; not saved, as targets don't persist across reload. */
    private static final Map<Alien, TargetProgress> TARGET_PROGRESS = new WeakHashMap<>();

    private static final class TargetProgress {

        private int targetId = Integer.MIN_VALUE;

        private int lastProgressTick;

        private double bestDistanceSquared = Double.MAX_VALUE;
    }

    /**
     * A host-hunt drone is hunting, not brawling; both rules are needed because CAPTURE_HOST requires
     * {@code HAS_ATTACK_TARGET == false}. A capturable target is never attacked (players become capturable when worn
     * down), and while a host is in reach anything not hurting the drone is ignored.
     */
    private static void applyHostHuntSwitch(Xenomorph xenomorph, List<LivingEntity> targets) {
        // (0) Never target our own passengers, above all a carried host: neither filter below strips it, so the carrier
        // would target and chase its own rider. Runs for every carrier, not just host-hunters, since hunt state can end
        // mid-haul.
        if (!xenomorph.getPassengers().isEmpty()) {
            targets.removeIf(candidate -> candidate.getVehicle() == xenomorph);
            var riding = xenomorph.getTarget();
            if (riding != null && riding.getVehicle() == xenomorph) {
                xenomorph.setTarget(null);
            }
        }

        if (!com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostHuntDuty.isOnHostHunt(xenomorph)) {
            return;
        }

        // (1) never attack something we mean to carry off
        targets.removeIf(
            candidate -> com.alien.common.gameplay.hive.party.HostCaptureRules.isCapturable(xenomorph, candidate)
        );

        // (2) with a host in reach, ignore everything that is not actively hurting us. The memoised quarry, not a
        // fresh scan: this runs every tick for every hunting drone (the plan re-checks HAS_ATTACK_TARGET each tick).
        var quarry = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostSensors
            .cachedCaptureTarget(xenomorph);
        if (quarry != null) {
            var aggressor = xenomorph.getLastHurtByMob();
            targets.removeIf(candidate -> candidate != aggressor);
        }

        var current = xenomorph.getTarget();
        if (current != null && !targets.contains(current)) {
            xenomorph.setTarget(null);
        }
    }

    private static void applyEggDutyDisarm(Xenomorph xenomorph, List<LivingEntity> targets) {
        if (!com.alien.common.gameplay.hive.party.EggDutyGuard.isOnEggDuty(xenomorph)) {
            return;
        }
        targets.clear();
        if (xenomorph.getTarget() != null) {
            xenomorph.setTarget(null);
        }
        // A hauler on egg duty drops every target: DROP_OFF_EGG requires HAS_ATTACK_TARGET false, so any target would
        // freeze the delivery forever.
    }

    private static void applyTargetGiveUp(Xenomorph xenomorph, List<LivingEntity> targets) {
        var current = xenomorph.getTarget();
        // Never while engaged (hitting, being hit, in reach), as with the failed-search give-up: an attacker on a ledge
        // is answered, not dropped.
        if (current != null && !ChaseGiveUp.isEngaged(xenomorph, current) && shouldGiveUpOnTarget(xenomorph, current)) {
            targets.remove(current);
            // Clear the target too, or it still reads as "chasing" outside the plan. Recording the give-up
            // (ChaseGiveUp, 10 s) stops the next scan from picking the same target straight back up.
            ChaseGiveUp.giveUp(xenomorph, current);
            TARGET_PROGRESS.remove(xenomorph);
            xenomorph.setTarget(null);
        }
    }

    private static boolean shouldGiveUpOnTarget(Xenomorph xenomorph, LivingEntity target) {
        int now = xenomorph.tickCount;
        var progress = TARGET_PROGRESS.computeIfAbsent(xenomorph, key -> new TargetProgress());
        double distanceSquared = xenomorph.distanceToSqr(target);

        // New target: start fresh, keep it.
        if (progress.targetId != target.getId()) {
            progress.targetId = target.getId();
            progress.lastProgressTick = now;
            progress.bestDistanceSquared = distanceSquared;
            return false;
        }

        // Close AND visible = actively engaged. Never give up; hold the timer fresh.
        if (distanceSquared <= ENGAGE_RANGE_SQUARED && xenomorph.getSensing().hasLineOfSight(target)) {
            progress.lastProgressTick = now;
            progress.bestDistanceSquared = Math.min(progress.bestDistanceSquared, distanceSquared);
            return false;
        }

        // Got meaningfully closer than ever before -> real progress, reset the give-up timer.
        if (distanceSquared < progress.bestDistanceSquared - PROGRESS_EPSILON_SQUARED) {
            progress.bestDistanceSquared = distanceSquared;
            progress.lastProgressTick = now;
        }

        // A route still advancing counts as progress: a climb often moves away from or under the target before closing
        // the straight-line distance. Re-planning or just hanging on a wall does not count.
        if (isRouteAdvancing(xenomorph)) {
            progress.lastProgressTick = now;
        }

        // Far, and no progress for too long: it can't be reached, so drop it. A target above gets ChaseGiveUp's longer
        // 25 s.
        var limit = ChaseGiveUp.isElevated(xenomorph, target) ? ChaseGiveUp.ELEVATED_PERSIST_TICKS : GIVE_UP_TICKS;
        return now - progress.lastProgressTick > limit;
    }

    /** How recently the route must have advanced to count as moving, in navigator ticks. */
    private static final int ROUTE_PROGRESS_TICKS = 40;

    /**
     * {@return whether the xenomorph is following a route and still moving along it} Re-planning or holding a wall does
     * not count, so a stuck chaser can still give up.
     */
    private static boolean isRouteAdvancing(Xenomorph xenomorph) {
        var state = xenomorph.getPathNavigator().getState();

        return state.isNavigating() && state.getTickCount() - state.getLastProgressTick() < ROUTE_PROGRESS_TICKS;
    }

    /** The xenomorph's current location if it is founding (founder set, not yet reproductive), else null. */
    private static HiveLocation foundingLocationOrNull(Xenomorph xenomorph) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            new ChunkPos(xenomorph.blockPosition())
        );
        if (location != null && location.founderId() != null && !location.reproductiveEstablished()) {
            return location;
        }
        return null;
    }

    private static boolean canKeepCurrentTarget(
        Xenomorph xenomorph,
        LivingEntity currentTarget,
        LivingEntity potentialTarget
    ) {
        return potentialTarget == currentTarget && AlienPredicates.canContinueTargeting(xenomorph, potentialTarget);
    }

    private XenomorphTargetSensors() {
        throw new UnsupportedOperationException();
    }
}
