package com.alien.common.gameplay.block.entity.crusher;

import com.alien.common.gameplay.block.crusher.CrusherHeadBlock;
import com.alien.common.gameplay.block.crusher.CrusherHeadVariant;
import com.alien.common.gameplay.block.crusher.CrusherWallHeadBlock;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Block entity for placed crusher heads, so the renderer can draw the 3D model. Holds no data: the variant comes from
 * the block and the facing from the block state.
 */
public class CrusherHeadBlockEntity extends BlockEntity {

    public CrusherHeadBlockEntity(BlockPos pos, BlockState state) {
        super(AlienBlockEntityTypes.CRUSHER_HEAD.get(), pos, state);
    }

    /** The head's variant, read from the floor or wall block it belongs to. */
    public @Nullable CrusherHeadVariant variant() {
        var block = this.getBlockState().getBlock();

        if (block instanceof CrusherHeadBlock floor) {
            return floor.variant();
        }

        if (block instanceof CrusherWallHeadBlock wall) {
            return wall.variant();
        }

        return null;
    }
}
