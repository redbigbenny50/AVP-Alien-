package com.alien.mixin;

import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Strain-aware resin conversion at the {@link BlockBehaviour} level, covering the whole resin family without
 * subclasses. Non-nether resin removed beside fire becomes basalt in its own shape (not when a player mines it, which
 * drops the resin instead). Nether resin never burns; beside powder snow it becomes netherrack (irradiated acid is
 * handled in {@code AcidBlockDamageUtil}).
 */
@Mixin(BlockBehaviour.class)
public class MixinBlockBehaviour_ResinConversion {

    @Inject(method = "onRemove", at = @At("TAIL"))
    private void avp_alien$convertBurnedResinToBasalt(
        BlockState blockState,
        Level level,
        BlockPos blockPos,
        BlockState newBlockState,
        boolean movedByPiston,
        CallbackInfo callbackInfo
    ) {
        if (level.isClientSide || !blockState.is(AlienBlockTags.RESIN) || blockState.is(AlienBlockTags.NETHER_RESIN)) {
            return;
        }

        // Only resin that is gone (burnt away to air or fire). A state change, a strain retint or a hive re-stamp put
        // something else there, and converting then overwrote it with burnt resin.
        if (!newBlockState.isAir() && !(newBlockState.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock)) {
            return;
        }

        // A player mined it: they get the resin drop, so the spot stays empty instead of refilling with burnt resin.
        if (com.alien.common.gameplay.block.resin.ResinFire.isPlayerMining(blockPos)) {
            return;
        }

        // Veins and webs burn away and leave nothing.
        if (blockState.is(AlienBlockTags.RESIN_VEINS) || blockState.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }

        // Any fire, including other mods' (ResinFire.RESIN_BURNERS).
        if (com.alien.common.gameplay.block.resin.ResinFire.isFireAdjacent(level, blockPos)) {
            // A resin facade keeps its shape, disguised as basalt (a neutral facade); queued, see
            // ResinFacades.burnLater.
            if (
                blockState.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock
                    && level instanceof net.minecraft.server.level.ServerLevel serverLevel
            ) {
                com.alien.common.gameplay.block.resin.facade.ResinFacades.burnLater(serverLevel, blockPos, blockState);
                return;
            }

            // In its own shape: a stair stays a stair, a slab a slab, a wall a wall.
            level.setBlock(blockPos, com.alien.common.gameplay.block.resin.BurntResin.burnt(blockState), 3);
            // Notify the burn cooldown here: the resin is already gone, so Level.setBlock can't tell it was resin.
            com.alien.common.gameplay.hive.structure.HiveBurnCooldown.onConverted(level, blockPos);
        }
    }

    @Inject(method = "onPlace", at = @At("TAIL"))
    private void avp_alien$freezeNetherResinOnPlace(
        BlockState blockState,
        Level level,
        BlockPos blockPos,
        BlockState oldBlockState,
        boolean movedByPiston,
        CallbackInfo callbackInfo
    ) {
        avp_alien$tryFreezeNetherResin(blockState, level, blockPos);
        // A non-vanilla flame lights the resin around it; resin placed beside one catches.
        com.alien.common.gameplay.block.resin.ResinFire.onPlaced(blockState, level, blockPos);
    }

    @Inject(method = "neighborChanged", at = @At("TAIL"))
    private void avp_alien$freezeNetherResinOnNeighborChanged(
        BlockState blockState,
        Level level,
        BlockPos blockPos,
        Block neighborBlock,
        BlockPos neighborBlockPos,
        boolean movedByPiston,
        CallbackInfo callbackInfo
    ) {
        avp_alien$tryFreezeNetherResin(blockState, level, blockPos);
        com.alien.common.gameplay.block.resin.ResinFire.checkResin(blockState, level, blockPos);
    }

    @Unique
    private void avp_alien$tryFreezeNetherResin(BlockState blockState, Level level, BlockPos blockPos) {
        if (level.isClientSide || !blockState.is(AlienBlockTags.NETHER_RESIN)) {
            return;
        }

        for (var direction : Direction.values()) {
            if (level.getBlockState(blockPos.relative(direction)).is(Blocks.POWDER_SNOW)) {
                if (blockState.is(AlienBlockTags.RESIN_VEINS) || blockState.is(AlienBlockTags.RESIN_WEBS)) {
                    // Frozen veins and webs just break rather than becoming a full block.
                    level.destroyBlock(blockPos, false);
                } else if (blockState.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock) {
                    // A nether resin facade keeps its shape, disguised as netherrack.
                    com.alien.common.gameplay.block.resin.facade.ResinFacades.burnOrFreeze(level, blockPos, blockState, true);
                } else {
                    level.setBlock(blockPos, com.alien.common.gameplay.block.resin.BurntResin.frozen(blockState), 3);
                }

                return;
            }
        }
    }
}
