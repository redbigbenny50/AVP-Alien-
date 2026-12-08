package com.alien.common.gameplay.block.sign;

import com.alien.common.registry.init.AlienSigns;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.HangingSignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A hanging sign of ours. It extends vanilla's hanging sign because the client picks the hanging-sign edit screen (and
 * the shorter text lines) by {@code instanceof HangingSignBlockEntity}. Vanilla's constructor registers it under the
 * vanilla type, so {@link #getType} returns ours for the renderer, save id and update packet.
 */
public class AlienHangingSignBlockEntity extends HangingSignBlockEntity {

    public AlienHangingSignBlockEntity(BlockPos pos, BlockState state) {
        super(pos, state);
    }

    @Override
    public BlockEntityType<?> getType() {
        return AlienSigns.HANGING_SIGN_BLOCK_ENTITY.get();
    }

    /**
     * The chunk validates a block entity against its block by type on every state change and rebuilds it (wiping the
     * text) if it fails, so check against our own type instead of vanilla's.
     */
    @Override
    public boolean isValidBlockState(net.minecraft.world.level.block.state.BlockState state) {
        return getType().isValid(state);
    }
}
