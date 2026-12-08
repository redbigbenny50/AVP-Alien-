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
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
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
            var graceExpired = alien.isMarkedForReserveReturn()
                ? level.getGameTime() - alien.reserveReturnMarkedAtTick() >= ABSORB_GRACE_TICKS
                : alien.tickCount >= ABSORB_AGE_TICKS + ABSORB_GRACE_TICKS;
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
        return underAttack(level, location) && hasSoldiersLeft(location);
    }

    /**
     * Whether a player is attacking the hive right now, so workers go to ground. Not {@code isAtWar()}: hive-vs-hive
     * war already stands the whole task down in {@code run}.
     */
    private static boolean underAttack(ServerLevel level, HiveLocation location) {
        return com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()
            && !com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask
                .intrudersInTerritory(level, location)
                .isEmpty();
    }

    /**
     * Whether this hive still has soldiers, on the field or in the bank. Workers only come back out as a last stand
     * once none are left.
     */
    private static boolean hasSoldiersLeft(HiveLocation location) {
        // Banked soldiers, then soldiers still standing. Either means the workers stay down.
        if (location.localReserves().getReliableCountMatching(type -> !isWorkerType(type)) > 0) {
            return true;
        }
        var total = CastePopulation.totalReliableXenomorphPopulation(location);
        var workers = location.localReserves().getReliableCountMatching(BroodBankTask::isWorkerType);
        return total > workers;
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
        return alien.isAlive()
            && !alien.hasCustomName()
            && !alien.isPoisoned() // a contained specimen is not the hive's to move
            && alien.convoyMembership() == null
            && type.is(AlienEntityTypeTags.XENOMORPHS)
            && !type.is(AlienEntityTypeTags.CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            && !type.is(AlienEntityTypeTags.BURSTERS)
            && !type.is(AlienEntityTypeTags.CHRYSALISES);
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
