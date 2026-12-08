package com.alien.mixin;

import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells a hive the moment one of its blocks is broken, so the damaged piece is scanned within about a second instead of
 * waiting for the upkeep cursor (which takes minutes on a big hive). {@code onRemove} fires for every block change in
 * the world, so the filter order matters: server only, then the hive-resin tag (rejects nearly everything), then became
 * air or fluid, and only then the registry lookup. The queue on the other end is bounded.
 */
@Mixin(BlockBehaviour.class)
public class MixinBlockBehaviour_HiveBreachFlag {

    @Inject(method = "onRemove", at = @At("TAIL"))
    private void avp_alien$flagHiveBreach(
        BlockState blockState,
        Level level,
        BlockPos blockPos,
        BlockState newBlockState,
        boolean movedByPiston,
        CallbackInfo callbackInfo
    ) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        // The hive's own building is not a breach: stamping and carving replace blocks, and flagging that would loop.
        if (com.alien.common.gameplay.hive.structure.HiveBuildSuppression.isSuppressed()) {
            // The hive building over a player's resin still ends that block: forget it was theirs.
            if (blockState.is(AlienBlockTags.RESIN) && newBlockState.getBlock() != blockState.getBlock()) {
                com.alien.common.gameplay.level.saveddata.PlayerPlacedResinData.getOrCreate(serverLevel).consume(blockPos);
            }

            return;
        }

        if (!blockState.is(AlienBlockTags.RESIN)) {
            return;
        }

        // A player's resin is not the hive's wall: player-placed resin (MixinBlockItem_PlayerPlacedResin) is just gone
        // when
        // broken. Checked after the resin tag, so the hot path stays one tag lookup.
        if (
            newBlockState.getBlock() != blockState.getBlock()
                && com.alien.common.gameplay.level.saveddata.PlayerPlacedResinData.getOrCreate(serverLevel).consume(blockPos)
        ) {
            return;
        }

        // Veins and webs are growth, not masonry: a broken one stays broken (nothing would hold it up). Walls are still
        // repaired.
        if (blockState.is(AlienBlockTags.RESIN_VEINS) || blockState.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }

        // A hole, not a re-stamp: only air and fluids count as a wound.
        if (!newBlockState.isAir() && newBlockState.getFluidState().isEmpty()) {
            return;
        }

        var location = HiveLocationRegistry.INSTANCE.getByChunk(serverLevel.dimension(), new ChunkPos(blockPos));

        if (location != null && location.isAlive()) {
            // When it was broken, so a hole made after the hive came back is never repaired instantly.
            com.alien.common.gameplay.hive.structure.HiveRepairRules.noteBroken(location, blockPos, serverLevel.getGameTime());

            // Pass the state that was broken: the repair puts back exactly what was there, with no template lookup.
            location.flagBreachAt(blockPos, blockState);
        }
    }
}
