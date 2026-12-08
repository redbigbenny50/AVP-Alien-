package com.alien.neoforge.mixin;

import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.extensions.IBlockExtension;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Makes the resin family flammable on NeoForge, mirroring Fabric's {@code FlammableBlockRegistry}. Nether resin is
 * excluded and does not burn.
 */
@Mixin(Block.class)
public class MixinBlock_FlammableResinFamily implements IBlockExtension {

    @Override
    public int getFireSpreadSpeed(
        @NotNull BlockState state,
        @NotNull BlockGetter level,
        @NotNull BlockPos pos,
        @NotNull Direction direction
    ) {
        return state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.NETHER_RESIN)
            ? 1
            : IBlockExtension.super.getFireSpreadSpeed(state, level, pos, direction);
    }

    @Override
    public int getFlammability(
        @NotNull BlockState state,
        @NotNull BlockGetter level,
        @NotNull BlockPos pos,
        @NotNull Direction direction
    ) {
        return state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.NETHER_RESIN)
            ? 20
            : IBlockExtension.super.getFlammability(state, level, pos, direction);
    }
}
