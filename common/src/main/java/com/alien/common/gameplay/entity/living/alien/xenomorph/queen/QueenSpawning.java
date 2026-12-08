package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.QueenSpawnChunkData;
import com.alien.common.gameplay.level.saveddata.StrainLeakData;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;

public class QueenSpawning {

    private static final int MAX_OVERWORLD_Y_LEVEL = -24;

    /**
     * {@link #MAX_OVERWORLD_Y_LEVEL} relative to the terrain floor in overworld-type dimensions: 40 above the floor,
     * which is y -24 when the floor is -64.
     */
    private static final int MAX_OVERWORLD_ABOVE_TERRAIN_BOTTOM = MAX_OVERWORLD_Y_LEVEL - (-64);

    public static final SpawnPlacements.SpawnPredicate<Queen> PREDICATE = (
        entityType,
        serverLevelAccessor,
        mobSpawnType,
        blockPos,
        randomSource
    ) -> {
        var serverLevel = serverLevelAccessor.getLevel();

        if (
            QueenSpawnChunkData.getOrCreate(serverLevel).isSomeAnd(queenSpawnChunkData -> queenSpawnChunkData.getSpawnCooldown().isActive())
        ) {
            return false;
        }

        var queenSpawnChunkDataOption = QueenSpawnChunkData.getOrCreate(serverLevel);
        var isChunkSpawnAvailable = queenSpawnChunkDataOption
            .isSomeAnd(queenSpawnChunkData -> !queenSpawnChunkData.isChunkBlacklisted(blockPos));

        if (!isChunkSpawnAvailable) {
            return false;
        }

        int maxYLevelForDimension;

        if (serverLevel.dimension() == Level.NETHER) {
            maxYLevelForDimension = serverLevel.dimensionType().logicalHeight();
        } else if (com.alien.common.gameplay.hive.dimension.HiveWorldHeight.isOverworldLike(serverLevel)) {
            maxYLevelForDimension = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(serverLevel)
                + MAX_OVERWORLD_ABOVE_TERRAIN_BOTTOM;
        } else {
            maxYLevelForDimension = MAX_OVERWORLD_Y_LEVEL;
        }

        return blockPos.getY() <= maxYLevelForDimension
            && canStrainSpawnInLevel(serverLevel, entityType)
            && checkSpawnRules(entityType, serverLevelAccessor, mobSpawnType, blockPos, randomSource);
    };

    private static boolean canStrainSpawnInLevel(ServerLevel serverLevel, EntityType<Queen> entityType) {
        var strainLeakDataOption = StrainLeakData.getOrCreate(serverLevel);
        var alienVariantTypeOption = AlienVariantTypes.getFor(entityType);

        return alienVariantTypeOption.isSomeAnd(
            alienVariantType -> strainLeakDataOption
                .isSomeAnd(strainLeakData -> strainLeakData.hasVariant(alienVariantType.variant()))
        );
    }

    public static boolean checkSpawnRules(
        EntityType<? extends Monster> entityType,
        ServerLevelAccessor serverLevelAccessor,
        MobSpawnType mobSpawnType,
        BlockPos blockPos,
        RandomSource randomSource
    ) {
        return Monster.checkMonsterSpawnRules(
            entityType,
            serverLevelAccessor,
            mobSpawnType,
            blockPos,
            randomSource
        )
            && isQueenSpawnSpatiallyAllowed(serverLevelAccessor, blockPos);
    }

    /**
     * Placement rules for wild queen spawning: unclaimed ground and a non-peaceful world, with no darkness gate
     * (lava-lit caves are good dens). Depth and the no-sky test live in {@code QueenNaturalSpawnTask}.
     */
    public static boolean checkWildSpawnRules(ServerLevelAccessor serverLevelAccessor, BlockPos blockPos) {
        return serverLevelAccessor.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL
            && isQueenSpawnSpatiallyAllowed(serverLevelAccessor, blockPos);
    }

    /** A queen can only spawn into chunks outside every existing location's claimed territory. */
    private static boolean isQueenSpawnSpatiallyAllowed(ServerLevelAccessor serverLevelAccessor, BlockPos blockPos) {
        var level = serverLevelAccessor.getLevel();
        var occupant = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(blockPos));
        // Claimed territory blocks natural queen spawns.
        return occupant == null;
    }
}
