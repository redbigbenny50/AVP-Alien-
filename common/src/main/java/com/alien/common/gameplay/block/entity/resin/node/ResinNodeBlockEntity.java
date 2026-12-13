package com.alien.common.gameplay.block.entity.resin.node;

import com.alien.common.gameplay.level.gameevent.listener.ResinSpreadListener;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.GameEventListener;
import org.jetbrains.annotations.NotNull;

public class ResinNodeBlockEntity extends BlockEntity implements GameEventListener.Provider<ResinSpreadListener> {

    private final ResinSpreadListener resinSpreadListener;

    public ResinNodeBlockEntity(BlockPos blockPos, BlockState blockState) {
        super(AlienBlockEntityTypes.RESIN_NODE.get(), blockPos, blockState);

        var positionSource = new BlockPositionSource(blockPos);
        var spreaderType = new ResinSpreadListener.SpreaderType.Block(blockPos);

        this.resinSpreadListener = new ResinSpreadListener(positionSource, spreaderType);
    }

    public static void serverTick(Level level, BlockPos nodePos, BlockState blockState, ResinNodeBlockEntity resinNodeBlockEntity) {
        var spreader = resinNodeBlockEntity.resinSpreadListener.getResinSpreader();
        var wasSpreading = spreader.hasCursors();
        spreader.updateCursors(level, nodePos, level.getRandom());

        // Spread in flight is saved with the node: marked changed while it runs (and once as it ends), or an unload
        // dropped it unless something else had dirtied the chunk.
        if (wasSpreading || spreader.hasCursors()) {
            level.blockEntityChanged(nodePos); // marks the chunk for saving; no neighbour updates
        }
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        super.loadAdditional(compoundTag, provider);
        resinSpreadListener.getResinSpreader().load(compoundTag);
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        resinSpreadListener.getResinSpreader().save(compoundTag);
        super.saveAdditional(compoundTag, provider);
    }

    @Override
    public @NotNull ResinSpreadListener getListener() {
        return resinSpreadListener;
    }
}
