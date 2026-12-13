package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.InteriorSweepDuty;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.EggDutyGuard;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * Banks idle host-born adults into the hive's brood bank so AFK host farms don't pile up ticking adults. An adult alive
 * for {@link #ABSORB_AGE_TICKS}, free of any task and inside the built structure walks to the nearest vent and folds
 * into the {@code brood} bank, which is drawn on first for future spawns. If it can't reach a vent within a grace
 * window it banks in place. Reserve-materialized members and juveniles are never banked.
 */
public final class BroodBankTask {

    private BroodBankTask() {}

    /** How old (in ticks) a host-born adult must be before it is banked: 5 minutes. */
    private static final int ABSORB_AGE_TICKS = 5 * 60 * 20;

    /** Past eligibility, how long it may spend failing to reach a vent before it absorbs in place: 2 minutes. */
    private static final int ABSORB_GRACE_TICKS = 2 * 60 * 20;

    /** Close enough to a vent to slip into it (checked on every axis, as vents are used elsewhere). */
    private static final double VENT_ABSORB_RANGE_SQUARED = 4.0 * 4.0;

    /** Runs on the hive's 200-tick loaded cadence. */
    public static void run(ServerLevel level, HiveLocation location) {
        // A hive at war keeps every body in the field until the war is over, so the whole task stands down.
        if (location.isAtWar()) {
            return;
        }
        // End-style has no structure: banking is vent-only across the whole claim at full height, and never in place,
        // so
        // a hive with no vents banks nothing.
        var endStyle = com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level);
        // Build-free scans the claim too: structurePieceByChunk is empty in this mode.
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
        var chunks = endStyle || buildFree
            ? location.claimedChunks()
            : location.structurePieceByChunk().keySet();
        if (chunks.isEmpty()) {
            return;
        }

        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var chunk : chunks) {
            minX = Math.min(minX, chunk.getMinBlockX());
            minZ = Math.min(minZ, chunk.getMinBlockZ());
            maxX = Math.max(maxX, chunk.getMaxBlockX());
            maxZ = Math.max(maxZ, chunk.getMaxBlockZ());
        }
        var box = endStyle
            ? new AABB(minX, level.getMinBuildHeight(), minZ, maxX + 1, level.getMaxBuildHeight(), maxZ + 1)
            : new AABB(minX, location.hiveFloorY(), minZ, maxX + 1, location.hiveCeilingY() + 1, maxZ + 1);

        // Worker retreat: while a player is in the territory and soldiers remain, drones and runners go to ground. They
        // still prefer a vent and only bank in place after the grace or when unwatched, so it doesn't look like a
        // despawn.
        var retreating = isSuppressingWorkers(level, location);
        var now = level.getGameTime();
        // When this retreat began, so a worker that can't reach a vent banks in place about 120 s after the retreat
        // started (not after its own age, which resets on every chunk load).
        long retreatStart;
        if (retreating) {
            retreatStart = RETREAT_STARTED.computeIfAbsent(location, key -> now);
        } else {
            RETREAT_STARTED.remove(location);
            retreatStart = now;
        }

        for (
            var alien : level.getEntitiesOfClass(
                Alien.class,
                box,
                candidate -> isAbsorbable(location, candidate)
                    || (retreating && isWorkerType(candidate.getType()) && isRetreatable(candidate))
            )
        ) {
            var vent = nearestVent(location, alien.blockPosition());

            if (vent != null && alien.distanceToSqr(vent.getX() + 0.5, vent.getY() + 0.5, vent.getZ() + 0.5) <= VENT_ABSORB_RANGE_SQUARED) {
                absorb(level, location, alien, vent);
                continue;
            }

            // Past the grace window and not at a vent: bank in place. Marked returners (disbanded carve crews) time
            // their grace
            // from the mark, not their age, or they would vanish instantly.
            if (endStyle) {
                continue; // end-style: vent-only, never in place
            }
            boolean graceExpired;
            if (retreating && isWorkerType(alien.getType()) && isRetreatable(alien) && !isAbsorbable(location, alien)) {
                // A retreating worker: banks in place once the retreat is ~120 s old, or at once if no player can see
                // it (so it never blinks out in front of someone).
                graceExpired = now - retreatStart >= ABSORB_GRACE_TICKS || !isWatched(level, alien);
            } else {
                graceExpired = alien.isMarkedForReserveReturn()
                    ? now - alien.reserveReturnMarkedAtTick() >= ABSORB_GRACE_TICKS
                    : alien.tickCount >= ABSORB_AGE_TICKS + ABSORB_GRACE_TICKS;
            }
            if (graceExpired) {
                absorb(level, location, alien, alien.blockPosition());
                continue;
            }

            // Nudge it toward the vent; between the nudge and its own wandering it converges.
            if (vent != null && alien.getNavigation().isDone()) {
                alien.getNavigation().moveTo(vent.getX() + 0.5, vent.getY(), vent.getZ() + 0.5, 1.0);
            }
        }
    }

    /**
     * Whether workers should be kept in the bank right now. Shared with the ambient spawner so it doesn't un-bank them.
     */
    public static boolean isSuppressingWorkers(ServerLevel level, HiveLocation location) {
        // Cached for the tick: the ambient spawner asks for each reserve type on each of its attempts, and the
        // intruder check scans the whole territory.
        var now = level.getGameTime();
        var cached = SUPPRESSING_CACHE.get(location);
        if (cached != null && cached[0] == now) {
            return cached[1] != 0L;
        }
        var result = hasSoldiersLeft(location) && underAttack(level, location);
        SUPPRESSING_CACHE.put(location, new long[] { now, result ? 1L : 0L });
        return result;
    }

    /** Per-hive result of {@link #isSuppressingWorkers} for one game tick. Weak, so a removed hive is dropped. */
    private static final java.util.Map<HiveLocation, long[]> SUPPRESSING_CACHE = new java.util.WeakHashMap<>();

    /** Game tick each hive's current worker retreat began. Weak, so a removed hive is dropped. */
    private static final java.util.Map<HiveLocation, Long> RETREAT_STARTED = new java.util.WeakHashMap<>();

    /** How far a player can be and still count as watching a worker bank in place. */
    private static final double WATCH_RANGE = 48.0;

    /** Whether a survival or creative player within {@link #WATCH_RANGE} has a clear line of sight to this alien. */
    private static boolean isWatched(ServerLevel level, Alien alien) {
        for (var player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            if (player.distanceToSqr(alien) > WATCH_RANGE * WATCH_RANGE) {
                continue;
            }
            if (player.hasLineOfSight(alien)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a player is attacking the hive right now, so workers go to ground. Not {@code isAtWar()}: hive-vs-hive
     * war already stands the whole task down in {@code run}.
     */
    private static boolean underAttack(ServerLevel level, HiveLocation location) {
        return com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            && !com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask
                .intrudersInTerritory(level, location)
                .isEmpty();
    }

    /**
     * Whether this hive still has soldiers, on the field or in the bank. Workers only come back out as a last stand
     * once none are left.
     */
    private static boolean hasSoldiersLeft(HiveLocation location) {
        // Banked soldiers, then soldiers still standing. Either means the workers stay down. The queen, the empress and
        // the young are not soldiers: counting them kept workers banked for as long as the queen lived.
        if (location.localReserves().getReliableCountMatching(BroodBankTask::isSoldierType) > 0) {
            return true;
        }
        var captured = com.alien.common.gameplay.hive.location.HiveCaptives.capturedOf(location);
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!isSoldierType(entry.getKey())) {
                continue;
            }
            for (var id : entry.getValue()) {
                if (!captured.contains(id)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A fighting caste: any xenomorph that is not a worker, a royal, or still growing up. */
    private static boolean isSoldierType(net.minecraft.world.entity.EntityType<?> type) {
        return type.is(AlienEntityTypeTags.XENOMORPHS)
            && !isWorkerType(type)
            && !type.is(AlienEntityTypeTags.QUEENS)
            && !type.is(AlienEntityTypeTags.EMPRESSES)
            && !type.is(AlienEntityTypeTags.CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.ADOLESCENTS)
            && !type.is(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)
            && !type.is(AlienEntityTypeTags.CHRYSALISES);
    }

    /** Drones and runners: the everyday workers. */
    private static boolean isWorkerType(net.minecraft.world.entity.EntityType<?> type) {
        return type.is(AlienEntityTypeTags.DRONES) || type.is(AlienEntityTypeTags.RUNNERS);
    }

    /**
     * A worker eligible to go to ground. Skips the age gates but keeps the exclusions: name-tagged pets and growing
     * juveniles (bursters, chrysalises, adolescents) are never banked.
     */
    private static boolean isRetreatable(Alien alien) {
        var type = alien.getType();
        // The same "busy or someone's" exclusions as isAbsorbable: a captive (leashed, netted, frozen, corded,
        // carried), a party member, or one carrying a host or an egg is never banked by a retreat.
        return alien.isAlive()
            && !com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)
            && alien.partyMembership() == null
            && !alien.isVehicle()
            && !alien.isPassenger()
            && !EggDutyGuard.isOnEggDuty(alien)
            && !alien.hasCustomName()
            && !alien.isPoisoned() // a contained specimen is not the hive's to move
            && alien.convoyMembership() == null
            && type.is(AlienEntityTypeTags.XENOMORPHS)
            && !type.is(AlienEntityTypeTags.CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.BURSTERS)
            && !type.is(AlienEntityTypeTags.CHRYSALISES)
            // A caged exhibit is a player's own too. The costly test goes last.
            && !(alien.level() instanceof ServerLevel containmentLevel
                && com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(containmentLevel, alien));
    }

    private static boolean isAbsorbable(HiveLocation location, Alien alien) {
        if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)) {
            return false; // frozen, netted or captured: never absorbed
        }

        // Royalty (queens and empresses) is never banked by either path: a host-born praetorian promoted to daughter
        // queen
        // keeps hostBorn and would otherwise be absorbed mid-founding.
        if (alien.getType().is(AlienEntityTypeTags.QUEENS)) {
            return false;
        }
        // End-style: summoned and spawn-egged xenomorphs bank too, so the host-born gate is waived there. Marked
        // returners
        // (disbanded carve crews sent here by CarveWorkers.disband) bypass every gate but life: they are
        // reserve-spawned and
        // young, so the mark is their eligibility.
        if (alien.isMarkedForReserveReturn()) {
            // Only life, combat or a higher-priority job (a party, cargo) defers a marked returner.
            return alien.isAlive()
                && alien.getTarget() == null
                && alien.partyMembership() == null
                && !alien.isVehicle()
                && !alien.isPassenger();
        }
        var endStyle = alien.level() instanceof ServerLevel serverLevel
            && com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel);
        // Name-tagged or growth-suppressed xenomorphs are a player's own (pets, a zoo), never hive members to bank.
        if (alien.hasCustomName() || alien.isPoisoned()) {
            return false;
        }
        // Still for minutes and somewhere a player keeps returning to is an exhibit; only still and abandoned is stuck.
        if (
            alien.level() instanceof ServerLevel containmentLevel
                && com.alien.common.gameplay.hive.containment.ContainmentDetector
                    .isContained(containmentLevel, alien)
        ) {
            return false;
        }
        if ((!alien.isHostBorn() && !endStyle) || !alien.isAlive() || alien.tickCount < ABSORB_AGE_TICKS) {
            return false;
        }
        var type = alien.getType();
        // Adults only: never freeze a growth ladder into the bank.
        if (
            !type.is(AlienEntityTypeTags.XENOMORPHS)
                || type.is(AlienEntityTypeTags.CHESTBURSTERS)
                || type.is(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
                || type.is(AlienEntityTypeTags.BURSTERS)
                || type.is(AlienEntityTypeTags.CHRYSALISES)
                || type.is(AlienEntityTypeTags.ADOLESCENTS)
                || type.is(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)
        ) {
            return false;
        }
        // Free of a task: a busy worker is never yanked.
        if (
            EggDutyGuard.isOnEggDuty(alien)
                || alien.partyMembership() != null
                || alien.getTarget() != null
                || alien.isVehicle()
                || alien.isPassenger()
        ) {
            return false;
        }
        // End-style has no structure interior; the claimed-territory scan box is the boundary.
        return endStyle || InteriorSweepDuty.isInsideHive(location, alien);
    }

    private static void absorb(ServerLevel level, HiveLocation location, Alien alien, BlockPos at) {
        // Marked returners fold back identity-intact (falling back to the brood bank if the identity bank refuses);
        // end-style banks everything identity-intact into its one capless store. Everything else banks as brood.
        var endStyleAbsorb = level != null
            && com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level);
        var returned = endStyleAbsorb
            ? location.localReserves().addReturningIdentityMember(alien)
            : alien.isMarkedForReserveReturn()
                ? location.localReserves().addReturningIdentityMember(alien)
                    || location.localReserves().addBrood(alien.getType(), 1)
                // A host-born adult keeps its own genes: banked whole, as the unload handler does, not as a count.
                : alien.isHostBorn() || alien.isPersistenceRequired()
                    ? location.localReserves().addReturningIdentityMember(alien)
                        || location.localReserves().addBrood(alien.getType(), 1)
                    : location.localReserves().addBrood(alien.getType(), 1);
        if (!returned) {
            return; // variant mismatch (logged by the bank): leave it be rather than delete it
        }
        level.playSound(
            null,
            at.getX() + 0.5,
            at.getY() + 0.5,
            at.getZ() + 0.5,
            SoundEvents.BEEHIVE_ENTER,
            SoundSource.HOSTILE,
            0.6F,
            0.9F
        );
        // Off any party roster, or the party banks it again when it resolves.
        com.alien.common.gameplay.hive.party.PartyMemberDeath.untrack(alien);
        alien.discard();
    }

    /** Public so CarveWorkers.disband can aim its disbanding crew at the same vents this task uses. */
    public static @Nullable BlockPos nearestVent(HiveLocation location, BlockPos from) {
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (var vent : location.ventManager().allVents()) {
            double dist = vent.distSqr(from);
            if (dist < bestDist) {
                bestDist = dist;
                best = vent;
            }
        }
        return best;
    }
}
