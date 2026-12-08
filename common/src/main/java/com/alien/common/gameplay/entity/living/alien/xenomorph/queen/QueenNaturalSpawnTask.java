package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.Alien;
import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.QueenSpawnChunkData;
import com.alien.common.gameplay.level.saveddata.StrainLeakData;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;

/**
 * Exploration-driven wild queen spawning. Each chunk gets one roll ever ({@link QueenSpawnChunkData} keeps the
 * blacklist). A roll needs: a strain allowed in this dimension (normal in the overworld, nether in the Nether, others
 * where their leak was recorded, see {@link StrainLeakData}); no hive within {@link #MIN_DISTANCE_FROM_HIVES_CHUNKS}
 * chunks, no wild queen within {@link #MIN_DISTANCE_BETWEEN_WILD_QUEENS_CHUNKS}, no player within
 * {@link #MIN_PLAYER_DISTANCE_BLOCKS} blocks; and a spot in the dimension profile's depth band that passes
 * {@link QueenSpawning#checkWildSpawnRules}. The first queen founds at once; later ones take root asleep.
 */
public class QueenNaturalSpawnTask {

    private static final int RUN_INTERVAL_TICKS = 100;

    private static final int CHUNK_SAMPLES_PER_RUN = 8;

    /** One-in-N chance that a fresh chunk's single lifetime roll even attempts a queen. */
    private static final int SPAWN_ROLL_ONE_IN = 100;

    /** Sub-roll for ambient normal-strain eligibility, on top of the chunk roll; leak-gated strains skip it. */
    private static final int AMBIENT_NORMAL_ONE_IN = 2;

    private static final int MIN_DISTANCE_FROM_HIVES_CHUNKS = 32;

    private static final int MIN_DISTANCE_BETWEEN_WILD_QUEENS_CHUNKS = 64;

    private static final double MIN_PLAYER_DISTANCE_BLOCKS = 48.0;

    // Depth comes from DimensionHiveProfiles.get(level); the overworld profile is -50..45.

    private static final int POSITION_SAMPLES_PER_CHUNK = 32;

    /** First-queen guarantee: if no wild queen exists this long after the dimension's clock arms, force one. */
    private static final long FIRST_QUEEN_DEADLINE_TICKS = 5L * 60L * 20L;

    /** The forced first queen lands outside this ring around the chosen player... */
    private static final int FORCED_SPAWN_MIN_CHUNKS = 6;

    /** ...but no further out than this. */
    private static final int FORCED_SPAWN_MAX_CHUNKS = 12;

    private static final int FORCED_SPAWN_CHUNK_TRIES = 24;

    /** Diagnostic heartbeat: while the first-queen guarantee is armed and unfulfilled, log a summary this often. */
    private static final int DIAGNOSTIC_LOG_INTERVAL_TICKS = 600;

    // Diagnostic counters (reset each heartbeat). Server thread only.
    private static int diagChunkTries;

    private static int diagNoChunk;

    private static int diagTypeNull;

    private static int diagNoValidPosition;

    private static int diagPlayerTooClose;

    private static int diagSpawnRulesFailed;

    private static long diagLastLogGameTime = -1L;

    private static boolean diagPeacefulWarned;

    public static void tick(ServerLevel serverLevel) {
        if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel)) {
            return; // wild queens never take root in End-style dimensions: hives are brought, not born
        }
        if (serverLevel.getGameTime() % RUN_INTERVAL_TICKS != 0 || serverLevel.players().isEmpty()) {
            return;
        }
        // blockNaturalQueenSpawns (off by default) returns before the guarantee and before any chunk is consumed.
        if (serverLevel.getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.BLOCK_NATURAL_QUEEN_SPAWNS)) {
            return;
        }

        var data = QueenSpawnChunkData.getOrCreate(serverLevel).unwrap();

        handleFirstQueenGuarantee(serverLevel, data);

        if (data.getSpawnCooldown().isActive()) {
            return;
        }

        for (var i = 0; i < CHUNK_SAMPLES_PER_RUN; i++) {
            if (tryConsumeChunk(serverLevel, data)) {
                return; // one spawn per run at most; cooldown is stamped anyway
            }
        }
    }

    /** Picks a loaded chunk near a random player; if it has never been rolled, spends its single lifetime roll. */
    private static boolean tryConsumeChunk(ServerLevel serverLevel, QueenSpawnChunkData data) {
        var players = serverLevel.players();
        var player = players.get(serverLevel.random.nextInt(players.size()));
        var playerChunk = player.chunkPosition();
        var chunkPos = new ChunkPos(
            playerChunk.x + serverLevel.random.nextInt(15) - 7,
            playerChunk.z + serverLevel.random.nextInt(15) - 7
        );

        if (!serverLevel.hasChunk(chunkPos.x, chunkPos.z) || data.isChunkBlacklisted(chunkPos)) {
            return false;
        }

        // Evaluate before blacklisting (the placement rules read the blacklist), then consume the chunk either way.
        var spawned = attemptSpawn(serverLevel, data, chunkPos);
        data.addChunkToBlacklist(chunkPos);
        return spawned;
    }

    private static boolean attemptSpawn(ServerLevel serverLevel, QueenSpawnChunkData data, ChunkPos chunkPos) {
        if (serverLevel.random.nextInt(SPAWN_ROLL_ONE_IN) != 0) {
            return false;
        }

        if (!data.isFarFromWildQueenChunks(chunkPos, MIN_DISTANCE_BETWEEN_WILD_QUEENS_CHUNKS)) {
            return false;
        }

        if (!isFarFromHiveLocations(serverLevel, chunkPos)) {
            return false;
        }

        var variant = chooseVariant(serverLevel);
        if (variant == null) {
            return false;
        }

        return spawnQueenInChunk(serverLevel, data, chunkPos, variant);
    }

    /** Finds a legal spot in the chunk (in the depth band, unclaimed, clear of players) and spawns a queen there. */
    private static boolean spawnQueenInChunk(
        ServerLevel serverLevel,
        QueenSpawnChunkData data,
        ChunkPos chunkPos,
        AlienVariant variant
    ) {
        // Direct strain-to-queen mapping, not CasteResolver: the QUEENS tag lists #empresses first, so tag lookup
        // returned the empress type, which is not a Queen.
        var entityType = queenTypeFor(variant);
        if (entityType == null) {
            diagTypeNull++;
            return false;
        }

        // Depth band from the dimension profile (overworld -50..45; ceiled and modded dimensions use their own shape).
        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
        var maxY = profile.depthMaxY();
        // The terrain floor (HiveWorldHeight), not the build floor; the same without a height mod.
        var minY = Math.max(
            com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(serverLevel) + 5,
            profile.depthMinY()
        );
        var lavaSafety = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.needsLavaSafety(profile, variant);

        // A flat world has no underground, so there the queen takes root on the surface, where the flat rules found her
        // hive.
        var flat = com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(serverLevel);
        if (!flat && maxY <= minY) {
            return false;
        }

        for (var i = 0; i < POSITION_SAMPLES_PER_CHUNK; i++) {
            var x = chunkPos.getMinBlockX() + serverLevel.random.nextInt(16);
            var z = chunkPos.getMinBlockZ() + serverLevel.random.nextInt(16);
            var y = flat
                ? serverLevel.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x, z)
                : minY + serverLevel.random.nextInt(maxY - minY);
            var pos = new BlockPos(x, y, z);

            if (
                !serverLevel.getBlockState(pos).isAir()
                    || !serverLevel.getBlockState(pos.above()).isAir()
                    || !serverLevel.getBlockState(pos.below()).isFaceSturdy(serverLevel, pos.below(), Direction.UP)
            ) {
                diagNoValidPosition++;
                continue;
            }

            if (serverLevel.hasNearbyAlivePlayer(x + 0.5, y, z + 0.5, MIN_PLAYER_DISTANCE_BLOCKS)) {
                diagPlayerTooClose++;
                continue;
            }

            // Underground, not merely low: in sky dimensions a spot open to the sky is not a den; in ceiled dimensions
            // everything under the roof qualifies.
            if (
                !flat
                    && profile.surfaceMode() == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.SurfaceMode.SKY_SURFACE
                    && serverLevel.canSeeSky(pos)
            ) {
                diagNoValidPosition++;
                continue;
            }

            // Lava safety: a non-fireproof strain's queen never takes root beside lava.
            if (lavaSafety && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(serverLevel, pos, 2)) {
                diagNoValidPosition++;
                continue;
            }

            // Unclaimed ground and non-peaceful, with no darkness gate: lava-lit caves are good dens. The leak gate was
            // applied in chooseVariant, where ambient normal queens are exempt.
            if (!QueenSpawning.checkWildSpawnRules(serverLevel, pos)) {
                diagSpawnRulesFailed++;
                continue;
            }

            var entity = entityType.create(serverLevel);
            if (!(entity instanceof Queen queen)) {
                return false;
            }

            queen.moveTo(x + 0.5, y, z + 0.5, serverLevel.random.nextFloat() * 360.0F, 0.0F);
            queen.finalizeSpawn(serverLevel, serverLevel.getCurrentDifficultyAt(pos), MobSpawnType.NATURAL, null);
            queen.setPersistenceRequired();
            serverLevel.addFreshEntityWithPassengers(queen);

            // The first queen of an overworld-type dimension or the Nether founds right away and announces herself;
            // later wild queens take root asleep and are discovered.
            var isFirstQueen = (com.alien.common.gameplay.hive.dimension.HiveWorldHeight.isOverworldLike(serverLevel)
                || serverLevel.dimension() == Level.NETHER) && !data.isFirstQueenSpawned();
            if (isFirstQueen) {
                queen.getLifecyclePhaseManager().beginWildImmediateFounding();
            } else {
                queen.getLifecyclePhaseManager().beginWildHibernation();
            }

            data.addWildQueenChunk(chunkPos);
            data.getSpawnCooldown().reset();
            if (isFirstQueen) {
                data.markFirstQueenSpawned();
            }

            Alien.LOGGER.info(
                "Queen spawning: wild {} queen took root at {} in {} — {}",
                variant,
                pos,
                serverLevel.dimension().location(),
                isFirstQueen
                    ? "the FIRST queen: founding immediately and announcing"
                    : "sleeping until disturbed, adopted, or worn awake"
            );
            return true;
        }

        return false;
    }

    /**
     * First-queen guarantee per overworld-type dimension and the Nether: if the clock expires with no wild queen, force
     * one into a chunk between {@link #FORCED_SPAWN_MIN_CHUNKS} and {@link #FORCED_SPAWN_MAX_CHUNKS} chunks from a
     * player. It skips the lifetime roll and spacing but still needs a legal spot, so it retries until the terrain
     * allows one.
     */
    private static void handleFirstQueenGuarantee(ServerLevel serverLevel, QueenSpawnChunkData data) {
        // Every overworld-type dimension and the Nether gets its own guarantee; QueenSpawnChunkData is per-level, so
        // isFirstQueenSpawned is tracked per dimension.
        var isGuaranteeDimension = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.isOverworldLike(serverLevel)
            || serverLevel.dimension() == Level.NETHER;
        if (!isGuaranteeDimension || data.isFirstQueenSpawned()) {
            return;
        }

        if (data.getFirstQueenDeadlineGameTime() < 0L) {
            // The Nether's clock arms when someone earns the fortress advancement, not at first Nether tick, so players
            // get a head start before the first nether queen is forced.
            if (serverLevel.dimension() == Level.NETHER && !fortressAdvancementEarned(serverLevel)) {
                return;
            }
            data.setFirstQueenDeadlineGameTime(serverLevel.getGameTime() + FIRST_QUEEN_DEADLINE_TICKS);
            Alien.LOGGER.info(
                "Queen spawning: first-queen clock ARMED — forced spawn begins in {} ticks (difficulty={})",
                FIRST_QUEEN_DEADLINE_TICKS,
                serverLevel.getDifficulty()
            );
            return;
        }

        if (serverLevel.getGameTime() < data.getFirstQueenDeadlineGameTime()) {
            return;
        }

        if (serverLevel.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) {
            if (!diagPeacefulWarned) {
                diagPeacefulWarned = true;
                Alien.LOGGER.warn(
                    "Queen spawning: difficulty is PEACEFUL — queens are monsters and CANNOT spawn (guarantee and natural spawning both blocked by vanilla monster rules)."
                );
            }
            return;
        }

        // Nether queens are leak-driven and fortress-gated; the forced spawn waits for both rather than bypassing them.
        if (
            serverLevel.dimension() == Level.NETHER
                && (!netherStrainLeakRecorded(serverLevel) || !fortressAdvancementEarned(serverLevel))
        ) {
            return;
        }

        maybeLogDiagnostics(serverLevel);

        var players = serverLevel.players();
        var player = players.get(serverLevel.random.nextInt(players.size()));
        var playerChunk = player.chunkPosition();

        for (var i = 0; i < FORCED_SPAWN_CHUNK_TRIES; i++) {
            var dx = serverLevel.random.nextInt(FORCED_SPAWN_MAX_CHUNKS * 2 + 1) - FORCED_SPAWN_MAX_CHUNKS;
            var dz = serverLevel.random.nextInt(FORCED_SPAWN_MAX_CHUNKS * 2 + 1) - FORCED_SPAWN_MAX_CHUNKS;
            var distance = Math.max(Math.abs(dx), Math.abs(dz));
            if (distance <= FORCED_SPAWN_MIN_CHUNKS || distance > FORCED_SPAWN_MAX_CHUNKS) {
                continue;
            }

            var chunkPos = new ChunkPos(playerChunk.x + dx, playerChunk.z + dz);
            diagChunkTries++;
            if (!serverLevel.hasChunk(chunkPos.x, chunkPos.z)) {
                diagNoChunk++;
                continue;
            }

            if (spawnQueenInChunk(serverLevel, data, chunkPos, forcedVariantFor(serverLevel))) {
                data.addChunkToBlacklist(chunkPos);
                Alien.LOGGER.info(
                    "Queen spawning: first-queen guarantee forced a wild queen near player {} in chunk {}",
                    player.getName().getString(),
                    chunkPos
                );
                return;
            }
        }
    }

    /** While the guarantee is overdue, log one summary line per interval naming which stage eats the attempts. */
    private static void maybeLogDiagnostics(ServerLevel serverLevel) {
        var now = serverLevel.getGameTime();
        if (diagLastLogGameTime >= 0L && now - diagLastLogGameTime < DIAGNOSTIC_LOG_INTERVAL_TICKS) {
            return;
        }
        if (diagLastLogGameTime >= 0L) {
            // Debug, not info: this repeats for as long as the guarantee stays unfulfilled.
            Alien.LOGGER.debug(
                "Queen spawning: first-queen guarantee still unfulfilled — last {}t: chunkTries={} (unloaded={}), samples failed: noFloor/sky={}, playerNear={}, rules(claimed/peaceful)={}, typeNull={} (difficulty={})",
                now - diagLastLogGameTime,
                diagChunkTries,
                diagNoChunk,
                diagNoValidPosition,
                diagPlayerTooClose,
                diagSpawnRulesFailed,
                diagTypeNull,
                serverLevel.getDifficulty()
            );
        }
        diagLastLogGameTime = now;
        diagChunkTries = 0;
        diagNoChunk = 0;
        diagTypeNull = 0;
        diagNoValidPosition = 0;
        diagPlayerTooClose = 0;
        diagSpawnRulesFailed = 0;
    }

    private static boolean isFarFromHiveLocations(ServerLevel serverLevel, ChunkPos chunkPos) {
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.dimension().equals(serverLevel.dimension())) {
                continue;
            }
            for (var chunk : location.claimedChunks()) {
                if (
                    Math.max(Math.abs(chunk.x - chunkPos.x), Math.abs(chunk.z - chunkPos.z)) <= MIN_DISTANCE_FROM_HIVES_CHUNKS
                ) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Leaked strains eligible for this dimension, plus the rare ambient normal queen in the overworld. Normal only in
     * the overworld, nether only in the Nether, others wherever their leak was recorded.
     */
    private static AlienVariant chooseVariant(ServerLevel serverLevel) {
        var candidates = new ArrayList<AlienVariant>();
        var isOverworld = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.isOverworldLike(serverLevel);
        var isNether = serverLevel.dimension() == Level.NETHER;

        var strainLeakDataOption = StrainLeakData.getOrCreate(serverLevel);
        if (strainLeakDataOption.isSome()) {
            for (var variant : strainLeakDataOption.unwrap().getVariants()) {
                var type = AlienVariantTypes.getFor(variant);
                var isNormal = type == AlienVariantTypes.NORMAL;
                var isNetherStrain = type == AlienVariantTypes.NETHER;
                if (isNormal && !isOverworld) {
                    continue;
                }
                if (isNetherStrain && !isNether) {
                    continue;
                }
                // Natural nether queens wait until any player on the server has earned the fortress advancement.
                if (isNetherStrain && !fortressAdvancementEarned(serverLevel)) {
                    continue;
                }
                candidates.add(variant);
            }
        }

        if (
            isOverworld
                && !candidates.contains(AlienVariantTypes.NORMAL.variant())
                && serverLevel.random.nextInt(AMBIENT_NORMAL_ONE_IN) == 0
        ) {
            candidates.add(AlienVariantTypes.NORMAL.variant());
        }

        return candidates.isEmpty() ? null : candidates.get(serverLevel.random.nextInt(candidates.size()));
    }

    /** The strain a dimension's forced first queen wears: the overworld's opener is normal, the nether's is nether. */
    private static AlienVariant forcedVariantFor(ServerLevel serverLevel) {
        return serverLevel.dimension() == Level.NETHER
            ? AlienVariantTypes.NETHER.variant()
            : AlienVariantTypes.NORMAL.variant();
    }

    /** Natural nether queens are leak-driven; the forced first queen honors the same requirement. */
    private static boolean netherStrainLeakRecorded(ServerLevel serverLevel) {
        var strainLeakDataOption = StrainLeakData.getOrCreate(serverLevel);
        if (!strainLeakDataOption.isSome()) {
            return false;
        }
        for (var variant : strainLeakDataOption.unwrap().getVariants()) {
            if (AlienVariantTypes.getFor(variant) == AlienVariantTypes.NETHER) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any online player has earned minecraft:nether/find_fortress. A datapack that removes the advancement
     * opens the gate rather than deadlocking the strain. Offline progress isn't cheaply queryable, so only online
     * players count.
     */
    private static boolean fortressAdvancementEarned(ServerLevel serverLevel) {
        var holder = serverLevel.getServer()
            .getAdvancements()
            .get(net.minecraft.resources.ResourceLocation.withDefaultNamespace("nether/find_fortress"));
        if (holder == null) {
            return true;
        }
        for (var player : serverLevel.getServer().getPlayerList().getPlayers()) {
            if (player.getAdvancements().getOrStartProgress(holder).isDone()) {
                return true;
            }
        }
        return false;
    }

    /** The strain's queen entity type, direct rather than through tags. */
    private static net.minecraft.world.entity.EntityType<?> queenTypeFor(AlienVariant variant) {
        var type = AlienVariantTypes.getFor(variant);
        if (type == AlienVariantTypes.NORMAL) {
            return com.alien.common.registry.init.AlienEntityTypes.QUEEN.get();
        }
        if (type == AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.AlienEntityTypes.NETHER_QUEEN.get();
        }
        if (type == AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.AlienEntityTypes.ABERRANT_QUEEN.get();
        }
        if (type == AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.AlienEntityTypes.IRRADIATED_QUEEN.get();
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static net.minecraft.world.entity.EntityType<Queen> cast(net.minecraft.world.entity.EntityType<?> type) {
        return (net.minecraft.world.entity.EntityType<Queen>) type;
    }
}
