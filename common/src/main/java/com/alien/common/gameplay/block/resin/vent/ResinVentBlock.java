package com.alien.common.gameplay.block.resin.vent;

import com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class ResinVentBlock extends BaseEntityBlock {

    public static final MapCodec<ResinVentBlock> CODEC = simpleCodec(ResinVentBlock::new);

    public ResinVentBlock(Properties properties) {
        super(properties);
        registerDefaultState(getStateDefinition().any().setValue(DORMANT, false));
    }

    @Override
    protected @NotNull MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void onRemove(
        @NotNull BlockState blockState,
        @NotNull Level level,
        @NotNull BlockPos blockPos,
        @NotNull BlockState blockState2,
        boolean bl
    ) {
        // Only when the vent itself goes. Vanilla calls this for every state change too, including the vent's own
        // dormant on/off flips, which deregistered it from its hive and could turn it to basalt beside fire.
        if (blockState.is(blockState2.getBlock())) {
            super.onRemove(blockState, level, blockPos, blockState2, bl);
            return;
        }

        // Read the block entity before super: vanilla's onRemove calls removeBlockEntity, so reading it afterwards
        // returns null and the vent is never deregistered. The vent manager never checks the world, so a missed
        // removeVent leaves a ghost vent the hive keeps counting and spawning through.
        var blockEntity = level.getBlockEntity(blockPos);

        if (blockEntity instanceof ResinVentBlockEntity resinVentBlockEntity) {
            var location = resinVentBlockEntity.getBoundLocation();
            if (location != null) {
                location.ventManager().removeVent(blockPos);
            }
        }

        super.onRemove(blockState, level, blockPos, blockState2, bl);

        // Any fire, Burnt's included (ResinFire.RESIN_BURNERS).
        if (com.alien.common.gameplay.block.resin.ResinFire.isFireAdjacent(level, blockPos)) {
            level.setBlock(blockPos, Blocks.BASALT.defaultBlockState(), 3);
            // The hive whose claim this is starts its burnt-resin repair cooldown.
            com.alien.common.gameplay.hive.structure.HiveBurnCooldown.onConverted(level, blockPos);
        }
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(@NotNull BlockPos blockPos, @NotNull BlockState blockState) {
        return new ResinVentBlockEntity(blockPos, blockState);
    }

    /**
     * True once this vent has accepted that its hive is gone. A dormant vent gets no ticker (see {@link #getTicker}),
     * so ruins stay scenery instead of running a nearest-hive search forever. It is revived by the hive that adopts its
     * chunk ({@code HiveLocationClaims.claim}). The vent's blockstate has a single variant, so no model change is
     * needed.
     */
    public static final BooleanProperty DORMANT = BooleanProperty.create("dormant");

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(DORMANT);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
        Level level,
        @NotNull BlockState blockState,
        @NotNull BlockEntityType<T> blockEntityType
    ) {
        // A dead vent returns no ticker, so Minecraft never adds it to the ticking list.
        if (level.isClientSide || blockState.getValue(DORMANT)) {
            return null;
        }

        return createTickerHelper(blockEntityType, AlienBlockEntityTypes.RESIN_VENT.get(), ResinVentBlockEntity::serverTick);
    }

    @Override
    protected @NotNull RenderShape getRenderShape(@NotNull BlockState blockState) {
        return RenderShape.MODEL;
    }
}
