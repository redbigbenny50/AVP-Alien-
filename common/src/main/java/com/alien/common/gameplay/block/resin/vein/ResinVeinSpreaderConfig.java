package com.alien.common.gameplay.block.resin.vein;

import com.alien.common.data.AlienVariantTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.MultifaceSpreader;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import org.jetbrains.annotations.NotNull;

class ResinVeinSpreaderConfig extends MultifaceSpreader.DefaultSpreaderConfig {

    private final MultifaceSpreader.SpreadType[] spreadTypes;

    public ResinVeinSpreaderConfig(ResinVeinBlock resinVeinBlock, final MultifaceSpreader.SpreadType... spreadTypes) {
        super(resinVeinBlock);
        this.spreadTypes = spreadTypes;
    }

    @Override
    public boolean stateCanBeReplaced(
        @NotNull BlockGetter blockGetter,
        @NotNull BlockPos sourcePos,
        @NotNull BlockPos destinationPos,
        @NotNull Direction direction,
        @NotNull BlockState destinationBlockState
    ) {
        var alienVariantType = AlienVariantTypes.getForOrNull(block);

        if (alienVariantType == null) {
            // 'block' should always be a resin vein block, and therefore always have a variant type.
            return false;
        }

        // Kept for reference: finding the destination's support block.
        // var destinationSupportBlockPos = destinationPos.relative(direction);
        // var destinationSupportBlockState = blockGetter.getBlockState(destinationSupportBlockPos);

        // Spread if the destination is replaceable for this variant (e.g. enemy resin veins)...
        var canDestinationBlockStateBeReplaced = destinationBlockState.is(alienVariantType.resinReplaceableTag())
            // ...or air...
            || destinationBlockState.isAir()
            // ...or a vein of the same variant (veins occupy several faces of one block).
            || (destinationBlockState.is(alienVariantType.resinVein().get()));

        if (!canDestinationBlockStateBeReplaced) {
            return false;
        }

        if (sourcePos.distManhattan(destinationPos) == 2) {
            var blockPos3 = sourcePos.relative(direction.getOpposite());

            if (blockGetter.getBlockState(blockPos3).isFaceSturdy(blockGetter, blockPos3, direction)) {
                return false;
            }
        }

        var fluidState = destinationBlockState.getFluidState();

        if ((!fluidState.isEmpty() && !fluidState.is(Fluids.WATER)) || destinationBlockState.is(BlockTags.FIRE)) {
            return false;
        } else {
            return destinationBlockState.canBeReplaced() || super.stateCanBeReplaced(
                blockGetter,
                sourcePos,
                destinationPos,
                direction,
                destinationBlockState
            );
        }
    }

    @Override
    public MultifaceSpreader.SpreadType @NotNull [] getSpreadTypes() {
        return this.spreadTypes;
    }

    @Override
    public boolean isOtherBlockValidAsSource(@NotNull BlockState blockState) {
        var alienVariantType = AlienVariantTypes.getForOrNull(blockState);
        return alienVariantType == null || !blockState.is(alienVariantType.resinVein().get());
    }
}
