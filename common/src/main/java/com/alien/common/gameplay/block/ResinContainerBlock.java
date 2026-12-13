package com.alien.common.gameplay.block;

import com.alien.common.gameplay.block.entity.container.ResinContainerBlockEntity;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

/**
 * A resin-and-chitin strongbox with the capacity of a double chest, made in its strain's resin. Acid and explosion
 * proof; mounts on floors, walls and ceilings with its top facing the placer.
 * <p>
 * Keeps its contents when broken, like a shulker box: that is why it does not extend a chest base class. The contents
 * ride out on the dropped item's {@code CONTAINER} component.
 */
public class ResinContainerBlock extends FaceAttachedHorizontalDirectionalBlock implements EntityBlock {

    public static final MapCodec<ResinContainerBlock> CODEC = simpleCodec(ResinContainerBlock::new);

    /**
     * Uses the anchor's (and grindstone's) placement model: {@code AttachFace} for the mount plus a horizontal
     * {@code FACING} for yaw. A single 6-way facing could not turn a floor container to suit the room.
     */
    public ResinContainerBlock(Properties properties) {
        super(properties);
        this.registerDefaultState(
            this.defaultBlockState()
                .setValue(FACE, AttachFace.FLOOR)
                .setValue(FACING, Direction.NORTH)
        );
    }

    @Override
    protected @NotNull MapCodec<ResinContainerBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.@NotNull Builder<Block, BlockState> builder) {
        builder.add(FACE, FACING);
    }

    /**
     * Walks {@code getNearestLookingDirections()} and takes the first candidate that can survive, so an unusable face
     * is skipped. A vertical hit gives FLOOR or CEILING with the player's horizontal facing; a horizontal one gives
     * WALL.
     */
    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        for (Direction direction : context.getNearestLookingDirections()) {
            BlockState candidate;

            if (direction.getAxis() == Direction.Axis.Y) {
                candidate = this.defaultBlockState()
                    .setValue(FACE, direction == Direction.UP ? AttachFace.CEILING : AttachFace.FLOOR)
                    .setValue(FACING, context.getHorizontalDirection());
            } else {
                candidate = this.defaultBlockState()
                    .setValue(FACE, AttachFace.WALL)
                    .setValue(FACING, direction.getOpposite());
            }

            if (candidate.canSurvive(context.getLevel(), context.getClickedPos())) {
                return candidate;
            }
        }

        return null;
    }

    @Override
    public @Nullable BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
        return new ResinContainerBlockEntity(pos, state);
    }

    /**
     * 14 pixels deep out from the mounting face. On a wall the depth runs along the horizontal facing, so each wall
     * direction has its own box.
     */
    private static final VoxelShape FLOOR_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 14.0, 16.0);

    private static final VoxelShape CEILING_SHAPE = Block.box(0.0, 2.0, 0.0, 16.0, 16.0, 16.0);

    private static final Map<Direction, VoxelShape> WALL_SHAPES = new java.util.EnumMap<>(
        Map.of(
            Direction.NORTH,
            Block.box(0.0, 0.0, 2.0, 16.0, 16.0, 16.0),
            Direction.SOUTH,
            Block.box(0.0, 0.0, 0.0, 16.0, 16.0, 14.0),
            Direction.EAST,
            Block.box(0.0, 0.0, 0.0, 14.0, 16.0, 16.0),
            Direction.WEST,
            Block.box(2.0, 0.0, 0.0, 16.0, 16.0, 16.0)
        )
    );

    @Override
    protected @NotNull VoxelShape getShape(
        BlockState state,
        @NotNull BlockGetter level,
        @NotNull BlockPos pos,
        @NotNull CollisionContext context
    ) {
        return switch (state.getValue(FACE)) {
            case FLOOR -> FLOOR_SHAPE;
            case CEILING -> CEILING_SHAPE;
            case WALL -> WALL_SHAPES.get(state.getValue(FACING));
        };
    }

    /** A baked model is still needed for the item form and the static case; the renderer animates the ribs. */
    @Override
    protected @NotNull RenderShape getRenderShape(@NotNull BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected @NotNull InteractionResult useWithoutItem(
        @NotNull BlockState state,
        Level level,
        @NotNull BlockPos pos,
        @NotNull Player player,
        @NotNull BlockHitResult hitResult
    ) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }

        // Anyone can open it: the hive never spends what is in here, so there is no ownership check.
        if (level.getBlockEntity(pos) instanceof ResinContainerBlockEntity container) {
            player.openMenu(container);
        }

        return InteractionResult.CONSUME;
    }

    /**
     * Forwards block events to the block entity; without this the lid never moves for other players. Vanilla only
     * delivers block events to the block, which is why ChestBlock overrides this too.
     */
    @Override
    protected boolean triggerEvent(@NotNull BlockState state, Level level, @NotNull BlockPos pos, int id, int param) {
        super.triggerEvent(state, level, pos, id, param);

        var blockEntity = level.getBlockEntity(pos);

        return blockEntity != null && blockEntity.triggerEvent(id, param);
    }

    @Override
    public @NotNull BlockState playerWillDestroy(
        @NotNull Level level,
        @NotNull BlockPos pos,
        @NotNull BlockState state,
        @NotNull Player player
    ) {
        if (level.getBlockEntity(pos) instanceof ResinContainerBlockEntity container) {
            // Only marks the block entity for saving. The drop's contents come straight from the live inventory: the
            // loot table's component copy and the creative drop below both read it through collectComponents.
            container.setChanged();

            // Creative breaking runs no loot table, so drop the filled container here, as the shulker box does;
            // otherwise everything inside is deleted.
            if (!level.isClientSide && player.isCreative() && !container.isEmpty()) {
                var stack = new net.minecraft.world.item.ItemStack(this);
                stack.applyComponents(container.collectComponents());
                var drop = new net.minecraft.world.entity.item.ItemEntity(
                    level,
                    pos.getX() + 0.5,
                    pos.getY() + 0.5,
                    pos.getZ() + 0.5,
                    stack
                );
                drop.setDefaultPickUpDelay();
                level.addFreshEntity(drop);
            } else {
                container.unpackLootTable(player);
            }
        }

        return super.playerWillDestroy(level, pos, state, player);
    }
}
