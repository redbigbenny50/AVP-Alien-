package com.alien.mixin;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.HiveRuinsData;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Denies natural (mob-cap) spawning of non-{@code avp_alien} mobs inside hive slab bands and hive ruins; spawners,
 * eggs, breeding and {@code /summon} are untouched. Three nets: (1) the live location's piece/role maps and slab band;
 * (2) {@link HiveRuinsData}, since a dead or migrated hive leaves its dark rooms standing with no owning location; (3)
 * the blocks themselves, which nothing can drift from, and which backfill net 2 for ruins older than its index.
 */
@Mixin(NaturalSpawner.class)
public abstract class MixinNaturalSpawner_HiveSlabSpawnDeny {

    /** Game tick of the last ground-truth diagnostic line, so a busy tick can't flood the log. */
    private static long avp_alien$lastGroundTruthLogTick = Long.MIN_VALUE / 2;

    /** Five seconds between diagnostic lines. */
    private static final long avp_alien$GROUND_TRUTH_LOG_INTERVAL_TICKS = 100L;

    /** How far up and down from a bone block the column scan reaches, in blocks: the slab height. */
    private static final int avp_alien$BONE_COLUMN_SCAN = 16;

    @Inject(method = "isValidSpawnPostitionForType", at = @At("HEAD"), cancellable = true)
    private static void avp_alien$denyNonAlienSpawnsInHiveSlab(
        ServerLevel level,
        MobCategory category,
        StructureManager structureManager,
        ChunkGenerator generator,
        MobSpawnSettings.SpawnerData data,
        BlockPos.MutableBlockPos pos,
        double distance,
        CallbackInfoReturnable<Boolean> cir
    ) {
        // The hive's own entities may always spawn.
        if (Alien.MOD_ID.equals(EntityType.getKey(data.type).getNamespace())) {
            return;
        }

        // Every deny below is switched by the hiveBlocksMobSpawns game rule (on by default), in every hive mode.
        if (!level.getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.HIVE_BLOCKS_MOB_SPAWNS)) {
            return;
        }

        var chunk = new ChunkPos(pos);
        var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk);

        // Net 1, bookkeeping: inside the hive's slab band, in its ground. Real spawn_overrides can't be used, since
        // pieces are stamped from templates and no StructureStart exists. A chunk with a built piece used to deny at
        // any height, so a deep hive stopped every surface spawn (animals too) over its whole footprint; now the
        // band decides, and a piece reaching outside it is still caught by the block check (net 3).
        if (location != null && location.withinSlab(pos.getY())) {
            cir.setReturnValue(false);
            return;
        }

        // Net 2, ruins: chunk-and-band granularity, so it covers the whole room, not only resin.
        var ruins = HiveRuinsData.getOrCreate(level);
        if (ruins.isRuinedSlab(chunk, pos.getY())) {
            cir.setReturnValue(false);
            return;
        }

        // Net 3, ground truth: runs even when net 1 found a location, since it doesn't depend on any index. One block
        // read on a candidate vanilla is about to read anyway. This is what catches raid chamber bone plinths.
        var floorY = avp_alien$hiveInteriorFloorY(level, pos);
        if (floorY == null) {
            return;
        }

        // Backfill: a derelict hive older than the ruins index gets recorded on its first denial, so net 2 covers the
        // whole room from then on. A ruin record is permanent and covers the whole chunk band, so it is only written
        // from resin the hive itself built: chitin is a craftable building block, and veins, webs and player-placed
        // resin can stand in a player's base. Those still refuse a spawn on the block itself, nothing wider.
        var backfilled = false;
        if (!ruins.hasRuin(chunk) && location == null && avp_alien$isHiveBuiltResinAt(level, pos)) {
            ruins.recordObservedBand(chunk, floorY);
            backfilled = true;
        }

        if (backfilled || location != null) {
            avp_alien$logGroundTruthDeny(level, data, pos, chunk, location);
        }
        cir.setReturnValue(false);
    }

    /**
     * The Y this candidate stands at if it is inside the hive, else null: checks the feet block (webs, veins, vents),
     * the floor block, and for bone only the floor's neighbours and column. Resin and chitin already refuse non-alien
     * spawns, so bone (raid chamber plinths, the only foreign solid in hive pieces) is the case this exists for.
     */
    private static @Nullable Integer avp_alien$hiveInteriorFloorY(
        ServerLevel level,
        BlockPos.MutableBlockPos pos
    ) {
        if (avp_alien$isHiveMaterial(level, pos)) {
            return pos.getY();
        }

        // MutableBlockPos.below() returns an immutable copy, so vanilla's cursor isn't disturbed.
        var below = pos.below();
        if (avp_alien$isHiveMaterial(level, below)) {
            return below.getY() + 1;
        }

        if (!avp_alien$isLoadedInWorld(level, below) || !level.getBlockState(below).is(Blocks.BONE_BLOCK)) {
            return null;
        }

        for (var direction : Direction.Plane.HORIZONTAL) {
            if (avp_alien$isHiveMaterial(level, below.relative(direction))) {
                return below.getY() + 1;
            }
        }

        // A plinth off the floor has no hive block beside it, so walk its column (down, then up). The Y reported is
        // the hive block's, so the backfilled band is anchored on the real floor.
        for (var offset = 1; offset <= avp_alien$BONE_COLUMN_SCAN; offset++) {
            var down = below.below(offset);
            if (avp_alien$isHiveMaterial(level, down)) {
                return down.getY() + 1;
            }
        }

        for (var offset = 1; offset <= avp_alien$BONE_COLUMN_SCAN; offset++) {
            var up = below.above(offset);
            if (avp_alien$isHiveMaterial(level, up)) {
                return up.getY() - avp_alien$BONE_COLUMN_SCAN;
            }
        }

        return null;
    }

    /**
     * Never force a chunk load from the spawner: the candidate cursor wanders up to 24 blocks from its seed chunk, and
     * the bone scan one further.
     */
    private static boolean avp_alien$isLoadedInWorld(ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos)
            && level.hasChunk(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
    }

    /** Whether the candidate's feet or floor block is resin masonry that no player placed: real hive construction. */
    private static boolean avp_alien$isHiveBuiltResinAt(ServerLevel level, BlockPos.MutableBlockPos pos) {
        var placedByPlayers = com.alien.common.gameplay.level.saveddata.PlayerPlacedResinData.getOrCreate(level);
        for (var candidate : new BlockPos[] { pos.immutable(), pos.below() }) {
            if (!avp_alien$isLoadedInWorld(level, candidate)) {
                continue;
            }
            var state = level.getBlockState(candidate);
            if (
                state.is(AlienBlockTags.RESIN)
                    && !state.is(AlienBlockTags.RESIN_VEINS)
                    && !state.is(AlienBlockTags.RESIN_WEBS)
                    && !placedByPlayers.contains(candidate)
            ) {
                return true;
            }
        }
        return false;
    }

    private static boolean avp_alien$isHiveMaterial(ServerLevel level, BlockPos pos) {
        if (!avp_alien$isLoadedInWorld(level, pos)) {
            return false;
        }

        var state = level.getBlockState(pos);
        return state.is(AlienBlockTags.RESIN) || state.is(AlienBlockTags.CHITIN);
    }

    /**
     * Logs a spawn that nets 1 and 2 missed, naming why: no location and no ruin record (now backfilled), or a location
     * whose maps and slab band disagree with the blocks. A lone denial on a player's own chitin or resin is not logged.
     */
    private static void avp_alien$logGroundTruthDeny(
        ServerLevel level,
        MobSpawnSettings.SpawnerData data,
        BlockPos.MutableBlockPos pos,
        ChunkPos chunk,
        @Nullable HiveLocation location
    ) {
        var now = level.getGameTime();
        if (now - avp_alien$lastGroundTruthLogTick < avp_alien$GROUND_TRUTH_LOG_INTERVAL_TICKS) {
            return;
        }
        avp_alien$lastGroundTruthLogTick = now;

        var owner = location == null
            ? "NO live location and no ruin record (pre-index derelict hive; chunk backfilled)"
            : "live location "
                + location.id().value()
                + " role="
                + location.structureRole(chunk)
                + " piece="
                + location.structurePieceByChunk().get(chunk)
                + " floorY="
                + location.hiveFloorY();

        Alien.LOGGER.info(
            "[hive-spawn-deny] ground-truth net caught {} at {} (chunk {}, dim {}); bookkeeping said: {}; floor block = {}",
            EntityType.getKey(data.type),
            pos.immutable(),
            chunk,
            level.dimension().location(),
            owner,
            BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos.below()).getBlock())
        );
    }
}
