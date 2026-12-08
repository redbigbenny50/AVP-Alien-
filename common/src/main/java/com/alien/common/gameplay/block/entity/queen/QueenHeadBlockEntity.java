package com.alien.common.gameplay.block.entity.queen;

import com.alien.common.gameplay.block.queen.QueenHeadBlock;
import com.alien.common.gameplay.block.queen.QueenHeadVariant;
import com.alien.common.gameplay.block.queen.QueenWallHeadBlock;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * Block entity for placed queen heads; exists so the renderer can draw the 3D model over the empty
 * {@code builtin/entity} block model. Holds no saved data: the variant comes from the block class and facing from the
 * block state.
 */
public class QueenHeadBlockEntity extends BlockEntity {

    public QueenHeadBlockEntity(BlockPos pos, BlockState state) {
        super(AlienBlockEntityTypes.QUEEN_HEAD.get(), pos, state);
    }

    /** The variant of the placed head, taken from the floor or wall block this entity belongs to. */
    public @Nullable QueenHeadVariant variant() {
        var block = this.getBlockState().getBlock();

        if (block instanceof QueenHeadBlock floor) {
            return floor.variant();
        }

        if (block instanceof QueenWallHeadBlock wall) {
            return wall.variant();
        }

        return null;
    }
}
