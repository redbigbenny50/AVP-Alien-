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
        // 0, as Fabric's registry: resin burns but never carries fire along a hive's walls. At 1 fire spread through
        // hives on NeoForge only.
        return state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.NETHER_RESIN)
            ? 0
            : IBlockExtension.super.getFireSpreadSpeed(state, level, pos, direction);
    }

    /**
     * Where fire may sit, as vanilla (and so Fabric) decides it: only next to a block with ignite odds above 0.
     * NeoForge asks the burn odds instead, which let fire cling to resin walls and ceilings on NeoForge only. Resin
     * next to fire still burns away (burn odds 20).
     */
    @Override
    public boolean isFlammable(
        @NotNull BlockState state,
        @NotNull BlockGetter level,
        @NotNull BlockPos pos,
        @NotNull Direction direction
    ) {
        return state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.NETHER_RESIN)
            ? false
            : IBlockExtension.super.isFlammable(state, level, pos, direction);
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
