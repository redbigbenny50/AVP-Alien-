package com.alien.common.gameplay.block.resin.web;

import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.party.AttackCampaign;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;

public class ResinWebBlock extends Block {

    private static final VoxelShape SHAPE = Block.box(0.8, 0.0, 0.8, 15.2, 16.0, 15.2);

    private static final Vec3 MOVEMENT_MODIFIER = new Vec3(0.05, 0.05F, 0.05);

    private static final Vec3 STUCK_MOVEMENT_MODIFIER = new Vec3(0.05, 0F, 0.05);

    public ResinWebBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected @NotNull VoxelShape getShape(
        @NotNull BlockState blockState,
        @NotNull BlockGetter blockGetter,
        @NotNull BlockPos blockPos,
        @NotNull CollisionContext collisionContext
    ) {
        return SHAPE;
    }

    /**
     * Cutting a captive loose counts as hostility toward the hive, so stealing from a host chamber can trigger
     * retribution. Fires before the block is removed, the only moment the captive is still detectably webbed; the
     * freeing itself happens in {@link #onRemove}, so explosions and pistons free captives without blaming anyone.
     */
    /**
     * A web with all six sides open falls when a neighbour changes. Webs in a cluster support each other; clusters left
     * floating by hive building (which sends no neighbour updates) are cleared by
     * HiveStructureUpkeep.sweepFloatingDecor.
     */
    @Override
    protected @NotNull BlockState updateShape(
        @NotNull BlockState blockState,
        @NotNull net.minecraft.core.Direction direction,
        @NotNull BlockState neighborState,
        @NotNull net.minecraft.world.level.LevelAccessor level,
        @NotNull BlockPos blockPos,
        @NotNull BlockPos neighborPos
    ) {
        // Only in a live world: during world generation (a WorldGenRegion) a neighbour read outside the region is an
        // error, and generated ruins are decorated as authored.
        if (neighborState.isAir() && level instanceof net.minecraft.world.level.Level && isAlone(level, blockPos)) {
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }

        return super.updateShape(blockState, direction, neighborState, level, blockPos, neighborPos);
    }

    private static boolean isAlone(net.minecraft.world.level.LevelAccessor level, BlockPos blockPos) {
        for (var side : net.minecraft.core.Direction.values()) {
            var neighbour = blockPos.relative(side);

            // An unloaded neighbour is never read (that would load it) and counts as support.
            if (level instanceof net.minecraft.world.level.Level live && !live.isLoaded(neighbour)) {
                return false;
            }

            if (!level.getBlockState(neighbour).isAir()) {
                return false;
            }
        }

        return true;
    }

    @Override
    public @NotNull BlockState playerWillDestroy(
        @NotNull Level level,
        @NotNull BlockPos blockPos,
        @NotNull BlockState blockState,
        @NotNull Player player
    ) {
        if (
            level instanceof ServerLevel serverLevel
                && player instanceof ServerPlayer serverPlayer
                && HostParking.holdsCaptive(serverLevel, blockPos)
        ) {

            var location = HiveLocationRegistry.INSTANCE.getByChunk(
                serverLevel.dimension(),
                new ChunkPos(blockPos)
            );
            if (location == null) {
                // A chamber can sit in a chunk the hive has not claimed. Fall back to the nearest hive in the dim.
                location = HiveLocationRegistry.INSTANCE.findNearestInDim(serverLevel.dimension(), blockPos);
            }

            if (location != null) {
                AttackCampaign.recordHostileAct(serverLevel, location, serverPlayer);
            }
        }

        return super.playerWillDestroy(level, blockPos, blockState, player);
    }

    /**
     * Cutting the webbing frees the captive inside it: an embedded host is {@code setNoAi(true)}, and this turns its AI
     * back on.
     */
    @Override
    protected void onRemove(
        @NotNull BlockState blockState,
        @NotNull Level level,
        @NotNull BlockPos blockPos,
        @NotNull BlockState newState,
        boolean movedByPiston
    ) {
        // Only when the web is actually going, not on a state swap of the same block.
        if (!blockState.is(newState.getBlock()) && level instanceof ServerLevel serverLevel) {
            HostParking.releaseAt(serverLevel, blockPos);
        }

        super.onRemove(blockState, level, blockPos, newState, movedByPiston);
    }

    @Override
    protected void entityInside(@NotNull BlockState blockState, @NotNull Level level, @NotNull BlockPos blockPos, Entity entity) {
        if (!entity.getType().is(AlienEntityTypeTags.ALIENS)) {
            var eyePos = entity.getEyePosition();
            var eyeBlockPos = BlockPos.containing(eyePos);
            var eyeBlockState = level.getBlockState(eyeBlockPos);
            var modifier = eyeBlockState.getBlock() instanceof ResinWebBlock
                ? STUCK_MOVEMENT_MODIFIER
                : MOVEMENT_MODIFIER;

            entity.makeStuckInBlock(blockState, modifier);
        }
    }
}
