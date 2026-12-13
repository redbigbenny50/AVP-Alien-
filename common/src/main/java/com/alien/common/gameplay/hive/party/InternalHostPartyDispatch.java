package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Sends a small internal host party when a hostable, low-threat mob wanders into the hive (e.g. a summoned villager).
 * Not a targeting change: tier-1 mobs stay unhunted by combat AI; this is a separate capture path using the same host
 * tags as facehuggers. Reuses {@link HiveParty.HostHunt} because only dispatch differs: no cooldown, a fixed size of
 * one drone, and it emerges from an interior (structure) vent near the mob, so it stands inside the hive and works as
 * an interior sweeper ({@code InteriorSweepDuty}). Its drone is withdrawn from reserves and banked back when the party
 * resolves, so nothing is consumed. It does not hold the surface host hunt's one-at-a-time slot (see
 * {@link #isInternal}).
 */
public final class InternalHostPartyDispatch {

    /**
     * Parties sent by this class, so the surface host hunt can tell them apart. Weak: a resolved party drops out on its
     * own. Not saved: after a restart an open internal party blocks the surface hunt only until it resolves.
     */
    private static final java.util.Set<HiveParty.HostHunt> INTERNAL_PARTIES = java.util.Collections.synchronizedSet(
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>())
    );

    /** Whether this host hunt is an internal one (sent here), not the surface hunt. */
    public static boolean isInternal(HiveParty party) {
        return party instanceof HiveParty.HostHunt hostHunt && INTERNAL_PARTIES.contains(hostHunt);
    }

    /** How many interior vents nearest the mob are tried for a free spot to emerge. */
    private static final int MAX_VENTS_TRIED = 8;

    /**
     * How far from a hive vent an intruder counts as inside. Generous: it may be a corridor or two from the nearest
     * vent.
     */
    private static final double INTRUDER_SEARCH_RADIUS_BLOCKS = 48.0D;

    /** A single drone answers a single wanderer. */
    private static final int PARTY_SIZE = 1;

    private InternalHostPartyDispatch() {}

    public static void tryRun(MinecraftServer server, HiveLocation location, HiveConfig config) {
        var level = server.getLevel(location.dimension());
        if (level == null) {
            return;
        }

        // One host operation at a time per hive - the surface hunt and this share HiveParty.HostHunt, and two crews
        // fighting over one host chamber spot is worse than waiting a cycle.
        for (var party : location.parties()) {
            if (party instanceof HiveParty.HostHunt) {
                return;
            }
        }

        // Nowhere to put it, no point fetching it. Same gate as the surface hunt (HostLarder: a free spot no carrier is
        // already bringing a host to).
        if (!HostLarder.hasRoomFor(level, location, null)) {
            return;
        }

        // Interior ducts only: a party door (surface, frontier) opens outside the hive, where the drone would be
        // neither a sweeper nor a hunter and fetch nothing.
        var vents = new ArrayList<>(location.ventManager().ventsOfKind(com.alien.common.gameplay.hive.vent.VentKind.STRUCTURE));
        if (vents.isEmpty()) {
            return;
        }

        var intruder = findHostableIntruder(level, location, vents);
        if (intruder == null) {
            return;
        }

        // The drone emerges in front of the interior vent closest to the intruder rather than walking to it.
        var spawnPos = interiorEmergeSpot(level, location, vents, intruder.blockPosition());
        if (spawnPos == null) {
            return; // no free interior spot; resident sweepers still collect it
        }

        var composition = drainDrones(location);
        if (composition.getCount() <= 0) {
            return;
        }

        var party = new HiveParty.HostHunt(
            HivePartyId.fresh(),
            location.id(),
            location.dimension(),
            composition,
            level.getGameTime()
        );

        var spawned = materialize(level, party, spawnPos);
        if (spawned <= 0) {
            refund(location, composition);
            return;
        }

        INTERNAL_PARTIES.add(party);
        location.parties().add(party);

        Alien.LOGGER.info(
            "Hive: dispatched internal host party for location {} — {} member(s) from vent at {} for {} at {}",
            location.id(),
            spawned,
            spawnPos,
            intruder.getType().getDescriptionId(),
            intruder.blockPosition()
        );
    }

    /**
     * The nearest hostable, low-threat mob standing in the hive's own structure. The tags decide
     * ({@code #avp_alien:hosts} includes {@code #avp_alien:runner_hosts} and cross-mod entries). The threat gate is
     * inverted from elsewhere: tier 2 and 3 are fights for the combat system, not a capture crew.
     */
    private static @Nullable LivingEntity findHostableIntruder(
        ServerLevel level,
        HiveLocation location,
        java.util.List<BlockPos> vents
    ) {
        var anchor = location.centerPos();
        var box = new AABB(anchor).inflate(INTRUDER_SEARCH_RADIUS_BLOCKS);

        LivingEntity best = null;
        var bestDistance = Double.MAX_VALUE;

        for (var candidate : level.getEntitiesOfClass(LivingEntity.class, box, InternalHostPartyDispatch::isHostable)) {
            // Inside the built hive, not merely the claim. Build-free has no built hive, so there the interior is the
            // claim
            // within the band (as InteriorSweepDuty.isInsideHive), and the withinSlab check below still runs.
            var candidateChunk = new ChunkPos(candidate.blockPosition());
            var inside = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()
                ? location.claimedChunks().contains(candidateChunk)
                : location.structurePieceByChunk().containsKey(candidateChunk);
            if (!inside) {
                continue;
            }
            if (!location.withinSlab(candidate.blockPosition().getY())) {
                continue;
            }

            var distance = candidate.distanceToSqr(anchor.getX() + 0.5D, anchor.getY() + 0.5D, anchor.getZ() + 0.5D);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }

        return best;
    }

    private static boolean isHostable(LivingEntity candidate) {
        if (!candidate.isAlive() || candidate.isPassenger()) {
            return false; // already carried - somebody got there first
        }
        // Already webbed in the hive, already carrying an embryo, or a baby: nothing for a party to collect. Counting
        // them re-sent the internal party forever, and while it was out the surface host hunt never ran.
        if (
            com.alien.common.gameplay.hive.structure.HostParking.isParked(candidate)
                || com.alien.common.util.AlienPredicates.hasEmbryo(candidate)
                || candidate.isBaby()
        ) {
            return false;
        }
        if (!candidate.getType().is(AlienEntityTypeTags.HOSTS)) {
            return false;
        }
        // Tier 2 and 3 are threats the hive fights on its own terms; only the harmless get collected.
        return !candidate.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_2_LOW_DANGER)
            && !candidate.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_3_HIGH_DANGER);
    }

    /**
     * A standable spot in front of one of the interior vents nearest {@code target} that is itself inside the hive
     * (built chunk, or the claim in build-free, within the slab), as {@code InteriorSweepDuty.isInsideHive} requires.
     * Never the vent block itself: it is solid resin. Null when none of the nearest few has one.
     */
    private static @Nullable BlockPos interiorEmergeSpot(
        ServerLevel level,
        HiveLocation location,
        java.util.List<BlockPos> vents,
        BlockPos target
    ) {
        vents.sort(java.util.Comparator.comparingDouble(vent -> vent.distSqr(target)));
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive();
        var tried = 0;

        for (var vent : vents) {
            if (tried++ >= MAX_VENTS_TRIED) {
                break;
            }
            var spot = com.alien.common.gameplay.hive.vent.HiveVents.emergencePosNear(level, vent);
            if (spot == null) {
                continue;
            }
            var chunk = new ChunkPos(spot);
            var inside = buildFree
                ? location.claimedChunks().contains(chunk)
                : location.structurePieceByChunk().containsKey(chunk);
            if (inside && location.withinSlab(spot.getY())) {
                return spot;
            }
        }

        return null;
    }

    /** Drones only, exactly like the surface host hunt: they carry hosts, they do not fight for sport. */
    private static EntityReserves drainDrones(HiveLocation location) {
        var reserves = location.localReserves();
        var composition = new EntityReserves();

        for (var type : new ArrayList<>(reserves.getAvailableEntityTypes())) {
            if (!type.is(AlienEntityTypeTags.DRONES)) {
                continue;
            }
            if (reserves.trySpawn(type)) {
                composition.add(type, 1);
                if (composition.getCount() >= PARTY_SIZE) {
                    break;
                }
            }
        }

        return composition;
    }

    private static void refund(HiveLocation location, EntityReserves composition) {
        for (var type : new ArrayList<>(composition.getAvailableEntityTypes())) {
            var count = composition.getCount(type);
            if (count <= 0) {
                continue;
            }
            location.localReserves().addReturningMember(type, count);
            composition.add(type, -count);
        }
    }

    private static int materialize(ServerLevel level, HiveParty.HostHunt party, BlockPos spawnPos) {
        var spawned = 0;

        // Never emerge from a vent whose chunk is not loaded; the caller refunds the party on zero.
        if (!level.hasChunkAt(spawnPos)) {
            return 0;
        }

        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var spawnedOfType = 0;

            for (var i = 0; i < party.composition().getCount(type); i++) {
                var entity = type.create(level);
                if (!(entity instanceof net.minecraft.world.entity.Mob mob)) {
                    continue;
                }

                // Emerge in front of the interior vent: it is indoors, so there is no need to find sky.
                mob.moveTo(spawnPos.getX() + 0.5D, spawnPos.getY(), spawnPos.getZ() + 0.5D, level.random.nextFloat() * 360F, 0F);
                com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                    .finalizePrepaidSpawn(level, mob, spawnPos);

                if (!level.addFreshEntity(mob)) {
                    continue;
                }

                party.trackMaterializedMember(mob.getUUID(), type);
                spawned++;
                spawnedOfType++;
            }

            // Take the spawned drones off the composition, or the party banks both the live drone and its entry on
            // resolve.
            // Done once after the loop so the loop bound (read from the composition) isn't disturbed.
            if (spawnedOfType > 0) {
                party.composition().add(type, -spawnedOfType);
            }
        }

        return spawned;
    }
}
