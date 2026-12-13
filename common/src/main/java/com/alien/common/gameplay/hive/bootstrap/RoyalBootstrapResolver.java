package com.alien.common.gameplay.hive.bootstrap;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.lifecycle.HiveLocationFoundingService;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneResult;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.RoyalBootstrapLeakData;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

public final class RoyalBootstrapResolver {

    private static final int TICK_INTERVAL = 20 * 30;

    private static final int ATTEMPTS_PER_VARIANT = 24;

    private static final int MIN_PLAYER_DISTANCE_CHUNKS = 8;

    private static final int MAX_PLAYER_DISTANCE_CHUNKS = 24;

    /** Picks per pass that may load a chunk, only when the view distance leaves no loaded chunk far enough out. */
    private static final int UNLOADED_PICKS_WHEN_VIEW_IS_SHORT = 2;

    /**
     * Ceiling of the overworld search, in blocks above the terrain floor (HiveWorldHeight) - y -24 in a vanilla world.
     * Relative, so a dimension whose floor sits elsewhere (e.g. under a height mod) is searched where its ground is.
     */
    private static final int OVERWORLD_MAX_ABOVE_TERRAIN_BOTTOM = 40;

    private static final int REQUIRED_AIR_HEIGHT = 6;

    private static final int REQUIRED_AIR_RADIUS = 2;

    private static final String MESSAGE = "A distant screech echoes from below. Something has taken root...";

    private RoyalBootstrapResolver() {}

    public static void tick(MinecraftServer server) {
        if (server.overworld().getGameTime() % TICK_INTERVAL != 0) {
            return;
        }

        for (var level : server.getAllLevels()) {
            RoyalBootstrapLeakData.getOrCreate(level)
                .ifSome(data -> resolveLevel(level, data));
        }
    }

    private static void resolveLevel(ServerLevel level, RoyalBootstrapLeakData data) {
        var variants = new ArrayList<>(data.getPendingVariants());

        for (var variant : variants) {
            if (data.getCount(variant) <= 0) {
                continue;
            }

            tryResolveVariant(level, data, variant);
        }
    }

    private static void tryResolveVariant(ServerLevel level, RoyalBootstrapLeakData data, AlienVariant variant) {
        var players = level.players()
            .stream()
            .filter(player -> !player.isSpectator())
            .toList();

        if (players.isEmpty()) {
            return;
        }

        // Picks land inside the loaded area round each player (view distance, up to 24 chunks), so reading the ground
        // never loads or generates a chunk on the server thread. With a view distance of 8 chunks or less no loaded
        // chunk is far enough out, so a couple of picks per pass may load one, as every pick used to.
        var reach = Math.min(MAX_PLAYER_DISTANCE_CHUNKS, level.getServer().getPlayerList().getViewDistance());
        var loadsLeft = reach > MIN_PLAYER_DISTANCE_CHUNKS ? 0 : UNLOADED_PICKS_WHEN_VIEW_IS_SHORT;
        reach = Math.max(reach, MIN_PLAYER_DISTANCE_CHUNKS + 1);

        for (var attempt = 0; attempt < ATTEMPTS_PER_VARIANT; attempt++) {
            var player = players.get(level.random.nextInt(players.size()));
            var candidateChunk = randomChunkNear(level, player, reach);

            if (!level.getChunkSource().hasChunk(candidateChunk.x, candidateChunk.z)) {
                if (loadsLeft <= 0) {
                    continue;
                }
                loadsLeft--;
            }

            var position = findUndergroundPosition(level, candidateChunk);

            if (position == null) {
                continue;
            }

            if (spawnFounderGroup(level, data, variant, position)) {
                return;
            }
        }
    }

    /**
     * A chunk on the ring between {@link #MIN_PLAYER_DISTANCE_CHUNKS} and {@code reach} chunks from the player (the
     * farther of the two axes in that range, the other anywhere up to it).
     */
    private static ChunkPos randomChunkNear(ServerLevel level, ServerPlayer player, int reach) {
        var playerChunk = player.chunkPosition();
        var far = level.random.nextIntBetweenInclusive(MIN_PLAYER_DISTANCE_CHUNKS, reach);
        var other = level.random.nextIntBetweenInclusive(-reach, reach);
        var farSign = level.random.nextBoolean() ? far : -far;
        return level.random.nextBoolean()
            ? new ChunkPos(playerChunk.x + farSign, playerChunk.z + other)
            : new ChunkPos(playerChunk.x + other, playerChunk.z + farSign);
    }

    private static BlockPos findUndergroundPosition(ServerLevel level, ChunkPos chunk) {
        var x = chunk.getMinBlockX() + 8;
        var z = chunk.getMinBlockZ() + 8;
        // The terrain floor, not the build floor: under a height mod the build floor is far below the bedrock.
        var minY = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 2;
        var maxY = maxSearchY(level);

        for (var y = maxY; y >= minY; y--) {
            var pos = new BlockPos(x, y, z);
            if (isSpawnSpace(level, pos)) {
                return pos;
            }
        }

        return null;
    }

    private static int maxSearchY(ServerLevel level) {
        var terrainTop = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainTop(level);
        if (com.alien.common.gameplay.hive.dimension.HiveWorldHeight.isOverworldLike(level)) {
            return Math.min(
                com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + OVERWORLD_MAX_ABOVE_TERRAIN_BOTTOM,
                terrainTop - REQUIRED_AIR_HEIGHT - 1
            );
        }
        if (level.dimension() == Level.NETHER) {
            // Start under the nether roof (logical height), not at the build top, or the first "floor with room above"
            // found is
            // the roof's own top surface.
            var roof = Math.min(level.getMinBuildHeight() + level.dimensionType().logicalHeight(), terrainTop);
            return roof - REQUIRED_AIR_HEIGHT - 8;
        }
        return Math.min(48, terrainTop - REQUIRED_AIR_HEIGHT - 1);
    }

    private static boolean isSpawnSpace(ServerLevel level, BlockPos pos) {
        var below = pos.below();
        var belowState = level.getBlockState(below);

        if (!belowState.isSolidRender(level, below) || !level.getFluidState(below).isEmpty()) {
            return false;
        }

        for (var dx = -REQUIRED_AIR_RADIUS; dx <= REQUIRED_AIR_RADIUS; dx++) {
            for (var dz = -REQUIRED_AIR_RADIUS; dz <= REQUIRED_AIR_RADIUS; dz++) {
                for (var dy = 0; dy < REQUIRED_AIR_HEIGHT; dy++) {
                    var checkPos = pos.offset(dx, dy, dz);
                    if (!level.isEmptyBlock(checkPos) || !level.getFluidState(checkPos).isEmpty()) {
                        return false;
                    }
                }
            }
        }

        return true;
    }

    private static boolean spawnFounderGroup(ServerLevel level, RoyalBootstrapLeakData data, AlienVariant variant, BlockPos position) {
        // The lineage-spacing refusal needs no queen, so it is asked before one (and her drones) is spawned and thrown
        // away again.
        if (HiveLocationFoundingService.isTooCloseToAnotherLineage(level, position)) {
            return false;
        }

        var queenType = Queen.getType(variant);
        var queen = queenType.spawn(level, position, MobSpawnType.MOB_SUMMONED);

        if (!(queen instanceof Queen spawnedQueen)) {
            return false;
        }

        var spreadResult = SpreadZoneCheck.evaluate(spawnedQueen, position);
        if (!(spreadResult instanceof SpreadZoneResult.NewLineage)) {
            // A bootstrap that silently discards its queen looks like broken world generation, so name the refusal.
            com.alien.Alien.LOGGER.debug(
                "Royal bootstrap: refused a natural hive at {} - {}",
                position,
                spreadResult instanceof SpreadZoneResult.Blocked blocked ? blocked.reason() : spreadResult
            );
            spawnedQueen.discard();
            return false;
        }

        var drones = spawnDrones(level, variant, position);
        if (drones.size() != 2) {
            spawnedQueen.discard();
            drones.forEach(Alien::discard);
            return false;
        }

        var locationId = HiveLocationFoundingService.foundNewLineage(spawnedQueen, position);
        var location = locationId == null ? null : HiveLocationRegistry.INSTANCE.get(locationId);
        if (location == null) {
            spawnedQueen.discard();
            drones.forEach(Alien::discard);
            return false;
        }

        spawnedQueen.setPersistenceRequired();
        drones.forEach(drone -> {
            drone.setPersistenceRequired();
            LocationMembership.join(location, drone);
        });

        data.consumeOne(variant);

        notifyPlayers(level, spawnedQueen);
        return true;
    }

    private static List<Alien> spawnDrones(ServerLevel level, AlienVariant variant, BlockPos position) {
        var droneType = Drone.getType(variant);
        var drones = new ArrayList<Alien>();

        for (var i = 0; i < 2; i++) {
            var offset = position.offset(i == 0 ? 2 : -2, 0, i == 0 ? 2 : -2);

            if (!isDroneSpawnSpace(level, offset)) {
                break;
            }

            var drone = droneType.spawn(level, offset, MobSpawnType.MOB_SUMMONED);

            if (drone != null) {
                drones.add(drone);
            }
        }

        return drones;
    }

    private static boolean isDroneSpawnSpace(ServerLevel level, BlockPos pos) {
        var below = pos.below();
        var belowState = level.getBlockState(below);

        return belowState.isSolidRender(level, below)
            && level.getFluidState(below).isEmpty()
            && level.isEmptyBlock(pos)
            && level.getFluidState(pos).isEmpty()
            && level.isEmptyBlock(pos.above())
            && level.getFluidState(pos.above()).isEmpty();
    }

    private static void notifyPlayers(ServerLevel level, Queen queen) {
        for (var player : level.players()) {
            if (player.distanceToSqr(queen) > 256.0D * 256.0D) {
                continue;
            }

            player.playNotifySound(AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(), SoundSource.MASTER, 1.0F, 1.0F);
            player.sendSystemMessage(
                Component.literal(MESSAGE)
                    .withStyle(AlienVariantTypes.getFor(queen).chatColor(), ChatFormatting.ITALIC)
            );
        }
    }
}
