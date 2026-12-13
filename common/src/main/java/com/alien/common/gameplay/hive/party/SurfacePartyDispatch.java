package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

import java.util.ArrayList;

/**
 * Dispatch for {@link HiveParty.SurfaceSpawn}, the vent-seeding surface party. Runs on
 * {@link com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask}'s once-per-second cadence; self-limiting, with
 * one party per location at a time (see {@link SurfacePartyLifecycleTask}).
 */
public final class SurfacePartyDispatch {

    private static final int SPAWN_SEARCH_RADIUS_CHUNKS = 3;

    private SurfacePartyDispatch() {}

    public static void tryRun(MinecraftServer server, HiveLocation location, HiveConfig config) {
        // Build-free toggle: a prebuilt interior has no real surface (the heightmap reports the roof). Gated at entry
        // so a switched-off party costs nothing.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !config.buildFreeSurfacePartiesEnabled()) {
            return;
        }
        // Three-day cooldown (PARTY_COOLDOWN_TICKS): a party is an event, not a conveyor belt that drains the reserves.
        var world = server.getLevel(location.dimension());
        if (world == null) {
            return;
        }
        if (HiveLocation.onPartyCooldown(location.lastSurfacePartyTick(), world.getGameTime())) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null || com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isHiveDay(serverLevel)) {
            return;
        }

        for (var party : location.parties()) {
            if (party instanceof HiveParty.SurfaceSpawn) {
                // Already has one out tonight: one at a time per hive.
                return;
            }
        }

        // Size scales with claims but is capped.
        var surfaceCap = com.alien.common.gameplay.hive.empress.EmpressCaps.partyCap(
            location,
            config.surfacePartyMaxSize(),
            config.surfacePartyMaxSizeEmpress()
        );
        var desiredSize = Math.min(
            surfaceCap,
            Math.max(
                1,
                Math.round(config.surfacePartyBaseSize() + config.surfacePartySizePerClaimedChunk() * location.claimedChunks().size())
            )
        );

        var composition = drainRunners(location, (int) desiredSize);
        if (composition.getCount() <= 0) {
            // Not enough reserves tonight; try again next night.
            return;
        }

        var spawnPos = findSurfaceSpawnPos(serverLevel, location, config);
        if (spawnPos == null) {
            refund(location, composition);
            return;
        }

        var currentTick = serverLevel.getGameTime();
        var party = new HiveParty.SurfaceSpawn(HivePartyId.fresh(), location.id(), location.dimension(), composition, currentTick);

        var spawnedCount = materialize(serverLevel, party, spawnPos);
        if (spawnedCount <= 0) {
            refund(location, composition);
            return;
        }

        location.parties().add(party);
        location.setLastSurfacePartyTick(world.getGameTime());

        Alien.LOGGER.info(
            "Hive: dispatched surface spawn party for location {} — {} runners at {}",
            location.id(),
            spawnedCount,
            spawnPos
        );
    }

    private static EntityReserves drainRunners(HiveLocation location, int desiredCount) {
        var reserves = location.localReserves();
        var composition = new EntityReserves();
        var runnerTypes = new ArrayList<EntityType<?>>();
        for (var type : reserves.getAvailableEntityTypes()) {
            if (type.is(AlienEntityTypeTags.RUNNERS)) {
                runnerTypes.add(type);
            }
        }
        if (runnerTypes.isEmpty()) {
            return composition;
        }

        var drained = 0;
        while (drained < desiredCount) {
            var progressedThisPass = false;
            for (var type : runnerTypes) {
                if (drained >= desiredCount) {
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

    private static BlockPos findSurfaceSpawnPos(ServerLevel level, HiveLocation location, HiveConfig config) {
        // Only loaded ground: sampling unloaded chunks loaded (or generated) them synchronously on the server thread.
        // The party emerges from already-loaded ground or waits for another night.
        var claimed = new ArrayList<>(location.claimedChunks());
        claimed.removeIf(chunk -> !level.hasChunk(chunk.x, chunk.z));
        if (claimed.isEmpty()) {
            return null;
        }
        var origin = claimed.get(level.random.nextInt(claimed.size()));
        var originBlock = origin.getMiddleBlockPosition(0);

        // Sky worlds use the heightmap; ceiled worlds treat any open shelf near the hive's level as surface. Host-rich
        // biomes are preferred, never required.
        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(level);
        var nearY = location.centerPos().getY();
        // In a ceiled dimension a third of dispatches search from a random tier of the hive's column, so surface
        // parties spread across stacked shelves.
        if (
            profile.surfaceMode() == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.SurfaceMode.OPEN_SHELF
                && level.random.nextInt(3) == 0
        ) {
            var tiers = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.shelfTiers(
                level,
                profile,
                originBlock.getX(),
                originBlock.getZ()
            );
            if (!tiers.isEmpty()) {
                nearY = tiers.get(level.random.nextInt(tiers.size()));
            }
        }
        BlockPos fallback = null;

        for (var radius = 0; radius <= SPAWN_SEARCH_RADIUS_CHUNKS; radius++) {
            for (var dx = -radius; dx <= radius; dx++) {
                for (var dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    var x = originBlock.getX() + dx * 16 + level.random.nextInt(16);
                    var z = originBlock.getZ() + dz * 16 + level.random.nextInt(16);
                    if (!level.hasChunk(x >> 4, z >> 4)) {
                        continue; // never sample a chunk that is not loaded
                    }
                    var surfaceY = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(level, profile, x, z, nearY);
                    if (surfaceY == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                        continue;
                    }
                    var pos = new BlockPos(x, surfaceY, z);
                    if (!isValidSurfaceSpawnPos(level, profile, location, pos)) {
                        continue;
                    }
                    if (com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isHostRichPreferred(level, profile, pos)) {
                        return pos;
                    }
                    if (fallback == null) {
                        fallback = pos;
                    }
                }
            }
        }
        return fallback;
    }

    private static boolean isValidSurfaceSpawnPos(
        ServerLevel level,
        com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.Profile profile,
        HiveLocation location,
        BlockPos pos
    ) {
        if (!level.getWorldBorder().isWithinBounds(pos)) {
            return false;
        }
        var groundPos = pos.below();
        if (!level.getBlockState(groundPos).isFaceSturdy(level, groundPos, Direction.UP)) {
            return false;
        }
        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()) {
            return false;
        }
        // Base protection (as for vent planting, see SurfacePartyLifecycleTask.MAX_VENT_BLOCK_LIGHT): never on block
        // light 8+ or within 32 blocks of a player.
        if (
            level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos) > SurfacePartyLifecycleTask.MAX_VENT_BLOCK_LIGHT
        ) {
            return false;
        }
        // AlienPredicates.hasNearbyRealPlayer, not level.hasNearbyAlivePlayer: vanilla's counts creative players.
        if (
            com.alien.common.util.AlienPredicates.hasNearbyRealPlayer(
                level,
                pos.getX() + 0.5,
                pos.getY(),
                pos.getZ() + 0.5,
                SurfacePartyLifecycleTask.VENT_PROTECTED_PLAYER_RADIUS
            )
        ) {
            return false;
        }
        // Lava safety: non-fireproof strains never surface next to lava.
        if (
            com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.needsLavaSafety(profile, location.lineageVariantOrNull())
                && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(level, pos, 2)
        ) {
            return false;
        }
        return com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isOpenToWorld(level, profile, pos);
    }

    private static int materialize(ServerLevel level, HiveParty.SurfaceSpawn party, BlockPos spawnPos) {
        var spawnedCount = 0;
        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var count = party.composition().getCount(type);
            for (var i = 0; i < count; i++) {
                var entity = type.create(level);
                if (entity == null) {
                    continue;
                }
                var jitterX = spawnPos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 4.0;
                var jitterZ = spawnPos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 4.0;
                entity.moveTo(jitterX, spawnPos.getY(), jitterZ, level.random.nextFloat() * 360.0F, 0.0F);
                if (entity instanceof Mob mob) {
                    // Paid for by its own hive: landing in a rival's claim must not join it.
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                        .finalizePrepaidSpawn(
                            level,
                            mob,
                            spawnPos,
                            com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.get(party.sourceLocationId())
                        );
                    mob.setPersistenceRequired();
                }
                level.addFreshEntityWithPassengers(entity);
                if (level.getEntity(entity.getUUID()) != entity) {
                    continue; // another mod cancelled the join: the member stays in the composition, refunded later
                }
                party.trackMaterializedMember(entity.getUUID(), type);
                party.composition().add(type, -1);
                spawnedCount++;
            }
        }
        return spawnedCount;
    }
}
