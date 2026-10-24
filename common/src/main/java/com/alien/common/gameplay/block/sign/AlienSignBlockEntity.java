package com.alien.common.gameplay.block.sign;

import com.alien.common.registry.init.AlienSigns;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A standing or wall sign of ours. Identical to vanilla's, under its own block entity type: vanilla's sign type only
 * lists vanilla's sign blocks, so it cannot hold ours.
 */
public class AlienSignBlockEntity extends SignBlockEntity {

    public AlienSignBlockEntity(BlockPos pos, BlockState state) {
        super(AlienSigns.SIGN_BLOCK_ENTITY.get(), pos, state);
    }
}
