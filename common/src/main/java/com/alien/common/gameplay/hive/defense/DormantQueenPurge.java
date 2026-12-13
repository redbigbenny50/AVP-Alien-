package com.alien.common.gameplay.hive.defense;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.EggDutyGuard;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Kills a sleeping rival-strain queen found in this hive's claim. A small squad is teleported ("by duct") into her
 * sealed pocket, since there is no path to walk, and survivors are sent home after. Same-strain sleepers are never
 * touched; {@code QueenLifecyclePhaseManager} adopts or relocates those.
 */
public final class DormantQueenPurge {

    /** Check cadence while the hive ticks: 30 seconds, since the scan is the expensive part and she isn't moving. */
    private static final long INTERVAL_TICKS = 600L;

    /**
     * How far above and below the hive floor the sweep looks. Both hives dig in the same band, so a window around our
     * floor covers realistic cases without scanning full world height over the whole claim.
     */
    private static final int SWEEP_HALF_HEIGHT = 96;

    /** How many killers go. She is asleep and alone; this is an execution, not a siege. */
    private static final int SQUAD_SIZE = 3;

    /** A job this old is abandoned; the squad goes home and the claim re-senses her next cycle. */
    private static final long JOB_TIMEOUT_TICKS = 2400L;

    /** Ring radius around her for arrival spots, in blocks. */
    private static final double ARRIVAL_SPREAD = 2.0;

    /** Who the hive sends, heaviest first. The queen's guard leads, uncapped here. */
    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> DRAW_ORDER = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.DRONES
    );

    /** Live jobs, one per hive. Transient: after a reload she is re-sensed and a fresh squad sent. */
    private static final Map<HiveLocation, Job> JOBS = Collections.synchronizedMap(new WeakHashMap<>());

    private DormantQueenPurge() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAlive()) {
            JOBS.remove(location);
            return;
        }

        var job = JOBS.get(location);
        if (job != null) {
            tickJob(level, location, job);
            return;
        }

        var quarry = findDormantRivalQueen(level, location);
        if (quarry == null) {
            return;
        }

        var squad = musterSquad(level, location, quarry);
        if (squad.isEmpty()) {
            return; // nobody free and nothing in the bank; look again next cycle
        }

        JOBS.put(location, new Job(quarry.getUUID(), squad, level.getGameTime()));
        Alien.LOGGER.info(
            "Hive at {}: sensed a dormant {} queen in its territory at {} — sending {} to kill her.",
            location.centerPos(),
            quarry.getVariant(),
            quarry.blockPosition(),
            squad.size()
        );
    }

    /** Drives a running job: keep the squad on her, then send the survivors home when she is dead or time is up. */
    private static void tickJob(ServerLevel level, HiveLocation location, Job job) {
        var quarry = level.getEntity(job.quarryId) instanceof Queen queen && queen.isAlive() ? queen : null;
        boolean expired = level.getGameTime() - job.startedTick > JOB_TIMEOUT_TICKS;

        if (quarry == null || expired) {
            for (var memberId : job.squad) {
                if (level.getEntity(memberId) instanceof Mob member && member.isAlive()) {
                    member.setTarget(null);
                    ductHome(level, location, member);
                }
            }
            JOBS.remove(location);
            Alien.LOGGER.info(
                "Hive at {}: dormant-queen purge {} — squad returning to the hive.",
                location.centerPos(),
                quarry == null ? "complete" : "abandoned (she outlasted them)"
            );
            return;
        }

        // Re-assert the target every cycle; a killer that lost aggro while she slept would otherwise stand idle.
        for (var memberId : job.squad) {
            if (level.getEntity(memberId) instanceof Mob member && member.isAlive() && member.getTarget() != quarry) {
                member.setTarget(quarry);
            }
        }
    }

    /**
     * A living, dormant queen of another strain in a chunk this hive claims. Scans the box around the claim, then
     * re-checks the claim per candidate so a queen just outside the border is left alone.
     */
    @Nullable
    private static Queen findDormantRivalQueen(ServerLevel level, HiveLocation location) {
        var ourVariant = location.lineageVariantOrNull();
        if (ourVariant == null || location.claimedChunks().isEmpty()) {
            return null;
        }

        int reach = 0;
        var centre = new ChunkPos(location.centerPos());
        for (var chunk : location.claimedChunks()) {
            reach = Math.max(reach, Math.max(Math.abs(chunk.x - centre.x), Math.abs(chunk.z - centre.z)));
        }

        double span = (reach + 1) * 16.0;
        var box = new AABB(
            centre.getMiddleBlockX() - span,
            Math.max(level.getMinBuildHeight(), location.hiveFloorY() - SWEEP_HALF_HEIGHT),
            centre.getMiddleBlockZ() - span,
            centre.getMiddleBlockX() + span,
            Math.min(level.getMaxBuildHeight(), location.hiveFloorY() + SWEEP_HALF_HEIGHT),
            centre.getMiddleBlockZ() + span
        );

        for (var candidate : level.getEntitiesOfClass(Queen.class, box)) {
            if (!candidate.isAlive() || !Boolean.TRUE.equals(candidate.isHibernating.get())) {
                continue;
            }
            // Legacy sleepers are skipped: old-world queens stay asleep unless woken by command or hit, and only then
            // count.
            if (candidate.isLegacyDormant()) {
                continue;
            }
            if (java.util.Objects.equals(candidate.getVariant(), ourVariant)) {
                continue; // her own strain adopts or relocates her, never this
            }
            if (!location.claimedChunks().contains(candidate.chunkPosition())) {
                continue; // sleeping near the border is not sleeping in our ground
            }
            return candidate;
        }

        return null;
    }

    /**
     * Assembles the killers: free loaded members first, topped up from the reserve bank. All are teleported into her
     * chamber.
     */
    private static List<UUID> musterSquad(ServerLevel level, HiveLocation location, Queen quarry) {
        var squad = new ArrayList<UUID>(SQUAD_SIZE);

        for (var entry : location.loadedMembersByType().entrySet()) {
            // Fighters only: never royalty (her own queen off her sack was sent to fight the rival) or a harbinger.
            if (
                squad.size() >= SQUAD_SIZE || !entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)
                    || entry.getKey().is(AlienEntityTypeTags.QUEENS)
                    || entry.getKey().is(AlienEntityTypeTags.EMPRESSES)
                    || entry.getKey().is(AlienEntityTypeTags.HARBINGERS)
            ) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (squad.size() >= SQUAD_SIZE) {
                    break;
                }
                if (level.getEntity(uuid) instanceof Mob member && isFree(member)) {
                    deploy(level, member, quarry, squad.size());
                    squad.add(uuid);
                }
            }
        }

        while (squad.size() < SQUAD_SIZE) {
            var type = pickReserveType(location);
            if (type == null) {
                break; // the bank has nothing left that can fight
            }
            var arrival = arrivalPos(level, quarry, squad.size());
            var killer = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, arrival);
            if (!(killer instanceof Mob mob)) {
                break;
            }
            mob.setTarget(quarry);
            squad.add(mob.getUUID());
        }

        if (!squad.isEmpty()) {
            level.playSound(
                null,
                quarry.blockPosition(),
                AlienSoundEvents.BLOCK_RESIN_SPREAD.get(),
                SoundSource.HOSTILE,
                1.0F,
                0.7F
            );
        }
        return squad;
    }

    /**
     * Free = not fighting, not hauling an egg or a host, not riding or carrying anything, not someone's captive
     * (leashed, netted, frozen, chained), not out on a party or a convoy, and not a player's own (named,
     * growth-suppressed or caged).
     */
    private static boolean isFree(Mob member) {
        return member.isAlive()
            && !com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(member)
            && !(member instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
                && (alien.partyMembership() != null || alien.convoyMembership() != null || alien.isPoisoned()))
            && !member.hasCustomName()
            && member.getTarget() == null
            && !member.isPassenger()
            && member.getPassengers().isEmpty()
            && !EggDutyGuard.isOnEggDuty(member)
            // The cage test is the costly one, so it goes last.
            && !(member.level() instanceof net.minecraft.server.level.ServerLevel containmentLevel
                && com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(containmentLevel, member));
    }

    /** Puts a loaded member in her chamber and sets her as its target. */
    private static void deploy(ServerLevel level, Mob member, Queen quarry, int index) {
        var arrival = arrivalPos(level, quarry, index);
        member.teleportTo(arrival.getX() + 0.5, arrival.getY(), arrival.getZ() + 0.5);
        member.setTarget(quarry);
    }

    /** A spot beside her, spread around the ring so the killers don't stack in one block. */
    private static BlockPos arrivalPos(ServerLevel level, Queen quarry, int index) {
        double angle = (Math.PI * 2.0 / SQUAD_SIZE) * index;
        var spot = BlockPos.containing(
            quarry.getX() + Math.cos(angle) * ARRIVAL_SPREAD,
            quarry.getY(),
            quarry.getZ() + Math.sin(angle) * ARRIVAL_SPREAD
        );
        // If the ring spot lacks room for the whole body (feet and head), arrive on top of her instead.
        return level.getBlockState(spot).isAir() && level.getBlockState(spot.above()).isAir() ? spot : quarry.blockPosition();
    }

    /** The return leg: back to the hive floor at its centre. */
    private static void ductHome(ServerLevel level, HiveLocation location, LivingEntity member) {
        var home = location.centerPos();
        member.teleportTo(home.getX() + 0.5, location.throneFloorY(level) + 1, home.getZ() + 0.5); // throne floor, not
                                                                                                   // hiveFloorY, which
                                                                                                   // is rock in
                                                                                                   // build-free
        level.playSound(null, home, AlienSoundEvents.BLOCK_RESIN_SPREAD.get(), SoundSource.HOSTILE, 0.8F, 0.9F);
    }

    /** The heaviest combat-capable caste the bank can still field. */
    @Nullable
    private static EntityType<?> pickReserveType(HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        for (var caste : DRAW_ORDER) {
            var type = CasteResolver.entityTypeForCaste(variant, caste);
            // getReliableCount, not getCount: getCount is only the abstract bank and misses the identity list.
            if (type != null && location.localReserves().getReliableCount(type) > 0) {
                return type;
            }
        }
        return null;
    }

    /** One hive's running execution: who they are after, who went, and when they left. */
    private record Job(
        UUID quarryId,
        List<UUID> squad,
        long startedTick
    ) {}
}
