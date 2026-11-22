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
 * Strain-aware resin conversion, applied at the {@link BlockBehaviour} level so it covers the entire resin family
 * (bricks, smooth, ribbed, decoratives, slabs, stairs, walls, nodes, vents, veins, webs) without per-class subclasses.
 * <ul>
 * <li>Normal, aberrant, and irradiated resin turns to basalt when consumed while fire is adjacent — the behavior
 * {@code ResinBlock} used to implement for the four plain resin blocks only.</li>
 * <li>Nether resin is exempt from the basalt path entirely (it is fire-native) and instead turns to netherrack when
 * exposed to a freezing source (powder snow contact; irradiated acid is handled in {@code AcidBlockDamageUtil}).</li>
 * </ul>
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

        // Veins and webs are wisps, not masses: fire consumes them and leaves nothing behind.
        if (blockState.is(AlienBlockTags.RESIN_VEINS) || blockState.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }

        // Oct 24 - any fire, Burnt's included (ResinFire.RESIN_BURNERS).
        if (com.alien.common.gameplay.block.resin.ResinFire.isFireAdjacent(level, blockPos)) {
            // [stated] Nov 4 - a resin facade keeps its shape, disguised as basalt (a neutral facade: burnt resin is no
            // longer resin). Queued - see ResinFacades.burnLater.
            if (
                blockState.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock
                    && level instanceof net.minecraft.server.level.ServerLevel serverLevel
            ) {
                com.alien.common.gameplay.block.resin.facade.ResinFacades.burnLater(serverLevel, blockPos, blockState);
                return;
            }

            // [stated] Oct 20 - in its own shape: a stair stays a stair, a slab a slab, a wall a wall.
            level.setBlock(blockPos, com.alien.common.gameplay.block.resin.BurntResin.burnt(blockState), 3);
            // [stated] Oct 20 - burnt here after the resin was already gone, so Level.setBlock cannot see it was resin.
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
        // Oct 24 - a non-vanilla flame (Burnt's) lights the resin around it; resin placed beside one catches.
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
                    // Frozen veins and webs simply perish rather than petrifying into a full block.
                    level.destroyBlock(blockPos, false);
                } else if (blockState.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock) {
                    // [stated] Nov 4 - a nether resin facade keeps its shape, disguised as netherrack.
                    com.alien.common.gameplay.block.resin.facade.ResinFacades.burnOrFreeze(level, blockPos, blockState, true);
                } else {
                    level.setBlock(blockPos, com.alien.common.gameplay.block.resin.BurntResin.frozen(blockState), 3);
                }

                return;
            }
        }
    }
}
