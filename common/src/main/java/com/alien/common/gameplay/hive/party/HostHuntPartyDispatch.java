package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

import java.util.ArrayList;
import java.util.List;

/**
 * Dispatch for {@link HiveParty.HostHunt}. Needs a surface vent to launch from; if the hive has none, dispatch fails
 * and retries next cycle. Runs on the same 20-tick cadence as the other party dispatchers.
 */
public final class HostHuntPartyDispatch {

    private HostHuntPartyDispatch() {}

    public static void tryRun(MinecraftServer server, HiveLocation location, HiveConfig config) {
        // Build-free toggle: host hunts leave by the surface door, which a prebuilt interior doesn't have. Gated at
        // entry so a switched-off party costs nothing.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !config.buildFreeHostSurfacePartiesEnabled()) {
            return;
        }
        // Three-day cooldown (PARTY_COOLDOWN_TICKS): a party is an event, not a conveyor belt that drains the reserves.
        var world = server.getLevel(location.dimension());
        if (world == null) {
            return;
        }
        if (HiveLocation.onPartyCooldown(location.lastHostHuntPartyTick(), world.getGameTime())) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        for (var party : location.parties()) {
            // One at a time per hive. An internal party (one drone fetching a mob already inside) doesn't count: it
            // never leaves the hive, and holding this slot starved the surface hunt.
            if (party instanceof HiveParty.HostHunt && !InternalHostPartyDispatch.isInternal(party)) {
                return;
            }
        }

        // Only hunt with a free host-chamber spot that no carrier is already bringing a host to (see HostLarder).
        if (!HostLarder.hasRoomFor(serverLevel, location, null)) {
            return;
        }

        // Surface vents only: a captive is carried back through here, and a cave frontier vent isn't reachable with
        // one.
        var surfaceVents = PartyVentUtil.findSurfaceVents(serverLevel, location);
        // Loaded vents only, as surface parties do: an unloaded one either loaded its chunk on the server thread (the
        // Nether shelf scan) or found no spot and retried every second.
        surfaceVents.removeIf(ventPos -> !serverLevel.hasChunk(ventPos.getX() >> 4, ventPos.getZ() >> 4));
        if (surfaceVents.isEmpty()) {
            return;
        }
        // Launch from the vent nearest the loaded hosts; if every vent is a tier away (Nether shelves), plant a surface
        // vent on the hosts' shelf. The party is drawn before any vent is dug, so an empty reserve leaves no stray
        // vent.
        var hostCap = com.alien.common.gameplay.hive.empress.EmpressCaps.partyCap(
            location,
            config.hostHuntPartyMaxSize(),
            config.hostHuntPartyMaxSizeEmpress()
        );
        var desiredSize = Math.min(
            hostCap,
            Math.max(
                1,
                Math.round(
                    config.hostHuntPartyBaseSize()
                        + config.hostHuntPartySizePerClaimedChunk() * location.claimedChunks().size()
                )
            )
        );

        var composition = drainComposition(location, (int) desiredSize, 0);
        if (composition.getCount() <= 0) {
            return;
        }

        var spawnPos = surfaceVents.get(serverLevel.random.nextInt(surfaceVents.size()));
        var hostAnchor = nearestLoadedHost(serverLevel, location);
        if (hostAnchor != null) {
            BlockPos best = null;
            var bestDist = Double.MAX_VALUE;
            for (var vent : surfaceVents) {
                var dist = vent.distSqr(hostAnchor);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = vent;
                }
            }
            if (best != null) {
                spawnPos = best;
            }
            if (best == null || Math.abs(best.getY() - hostAnchor.getY()) > TIER_GAP_BLOCKS) {
                var planted = plantVentOnHostTier(serverLevel, location, hostAnchor);
                if (planted != null) {
                    spawnPos = planted;
                }
            }
        }

        // Size scales with claims but is capped (bonus spitters ride on top).
        var currentTick = serverLevel.getGameTime();
        var party = new HiveParty.HostHunt(
            HivePartyId.fresh(),
            location.id(),
            location.dimension(),
            composition,
            currentTick
        );

        var spawnedCount = materialize(serverLevel, location, party, spawnPos);
        if (spawnedCount <= 0) {
            refund(location, composition);
            return;
        }

        location.parties().add(party);
        location.setLastHostHuntPartyTick(world.getGameTime());

        Alien.LOGGER.info(
            "Hive: dispatched host hunt party for location {} — {} members from vent at {}",
            location.id(),
            spawnedCount,
            spawnPos
        );
    }

    /** Host parties are drones: they carry hosts, they don't fight for sport. */
    private static EntityReserves drainComposition(HiveLocation location, int desiredCount, int bonusSpitterCount) {
        var reserves = location.localReserves();
        var composition = new EntityReserves();

        var droneTypes = new ArrayList<EntityType<?>>();
        for (var type : reserves.getAvailableEntityTypes()) {
            if (type.is(AlienEntityTypeTags.DRONES)) {
                droneTypes.add(type);
            }
        }
        drainUpTo(reserves, composition, droneTypes, desiredCount);

        return composition;
    }

    private static void drainUpTo(
        com.alien.common.gameplay.hive.location.HiveLocationReserves reserves,
        EntityReserves composition,
        List<EntityType<?>> candidateTypes,
        int count
    ) {
        if (candidateTypes.isEmpty()) {
            return;
        }
        var drained = 0;
        while (drained < count) {
            var progressedThisPass = false;
            for (var type : candidateTypes) {
                if (drained >= count) {
                    break;
                }
                if (reserves.trySpawn(type)) {
                    composition.add(type, 1);
                    drained++;
                    progressedThisPass = true;
                }
            }
            if (!progressedThisPass) {
                break;
            }
        }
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

    private static int materialize(ServerLevel level, HiveLocation location, HiveParty.HostHunt party, BlockPos spawnPos) {
        var spawnedCount = 0;
        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var count = party.composition().getCount(type);
            for (var i = 0; i < count; i++) {
                var entity = type.create(level);
                if (entity == null) {
                    continue;
                }
                // The vent marks its chunk, not a doorway: surface anywhere standable in that chunk, since vents are
                // often buried.
                var emergePos = PartyVentUtil.surfaceEmergeSpot(level, spawnPos);
                if (emergePos == null) {
                    // Nowhere dry to surface (an ocean vent). Don't fall back to the vent block; skip, and the member
                    // is refunded.
                    entity.discard();
                    continue;
                }
                var jitterX = emergePos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                var jitterZ = emergePos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                entity.moveTo(jitterX, emergePos.getY(), jitterZ, level.random.nextFloat() * 360.0F, 0.0F);
                if (entity instanceof Mob mob) {
                    // Paid for by its own hive: landing in a rival's claim must not join it.
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                        .finalizePrepaidSpawn(level, mob, spawnPos, location);
                    mob.setPersistenceRequired();
                }
                level.addFreshEntityWithPassengers(entity);
                if (level.getEntity(entity.getUUID()) != entity) {
                    continue; // another mod cancelled the join: the member stays in the composition, refunded later
                }
                if (entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien) {
                    alien.setPartyMembership(new PartyMembership(party.sourceLocationId(), party.id()));
                }
                party.trackMaterializedMember(entity.getUUID(), type);
                party.composition().add(type, -1);
                spawnedCount++;
            }
        }
        return spawnedCount;
    }

    /** Vents this far above or below the prey are on a different shelf: the party can see it but not reach it. */
    private static final int TIER_GAP_BLOCKS = 10;

    /** How far around the hive centre the dispatcher looks for loaded prey (full column height - tiers matter). */
    private static final double HOST_SCAN_RADIUS = 96.0D;

    /**
     * The loaded host a party could actually take that is nearest the hive centre, any tier - or null when none are
     * loaded. Captives already webbed in the hive, implanted hosts and creative players don't count.
     */
    private static net.minecraft.core.BlockPos nearestLoadedHost(
        net.minecraft.server.level.ServerLevel serverLevel,
        HiveLocation location
    ) {
        var center = location.centerPos();
        var box = new net.minecraft.world.phys.AABB(
            center.getX() - HOST_SCAN_RADIUS,
            serverLevel.getMinBuildHeight(),
            center.getZ() - HOST_SCAN_RADIUS,
            center.getX() + HOST_SCAN_RADIUS,
            serverLevel.getMaxBuildHeight(),
            center.getZ() + HOST_SCAN_RADIUS
        );
        net.minecraft.core.BlockPos best = null;
        var bestDist = Double.MAX_VALUE;
        for (var candidate : serverLevel.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box)) {
            if (!HostCaptureRules.isHuntable(candidate)) {
                continue; // see HostCaptureRules (runner hosts are part of the hosts tag)
            }
            var dist = candidate.distanceToSqr(center.getX() + 0.5, center.getY(), center.getZ() + 0.5);
            if (dist < bestDist) {
                bestDist = dist;
                best = candidate.blockPosition();
            }
        }
        return best;
    }

    /** Digs the party's own front door on the prey's shelf. Null when no valid vent spot exists there. */
    private static net.minecraft.core.BlockPos plantVentOnHostTier(
        net.minecraft.server.level.ServerLevel serverLevel,
        HiveLocation location,
        net.minecraft.core.BlockPos hostAnchor
    ) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        var ventPos = SurfacePartyLifecycleTask.findSurfaceVentSpot(
            serverLevel,
            new net.minecraft.world.level.ChunkPos(hostAnchor),
            hostAnchor,
            variant
        );
        if (ventPos == null) {
            return null;
        }
        com.alien.common.gameplay.hive.vent.VentPlacement.place(
            serverLevel,
            ventPos,
            com.alien.common.data.AlienVariantTypes.getFor(variant),
            com.alien.common.gameplay.hive.vent.VentKind.SURFACE,
            location
        );
        Alien.LOGGER.info(
            "Hive: host hunt party dug its own vent at {} on the prey's tier (hosts near {}) for {}",
            ventPos,
            hostAnchor,
            location.id()
        );
        return ventPos;
    }
}
