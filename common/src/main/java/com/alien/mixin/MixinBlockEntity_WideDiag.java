package com.alien.mixin;

import com.alien.common.gameplay.hive.diag.WideDiagProfiler;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Times every block-entity tick on the server for {@code /avp diag all}. Targets the package-private vanilla wrapper
 * {@code LevelChunk$BoundTickingBlockEntity} by name, so every modded block entity is covered. Hot path: both handlers
 * return on one volatile read unless a capture is running. {@code require = 0} so a mapping change only disables it.
 */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
public abstract class MixinBlockEntity_WideDiag {

    // The wrapper only holds the block entity; it is not one, so the old instanceof test never matched and the block
    // entity sections of the report were always empty.
    @org.spongepowered.asm.mixin.Shadow
    @org.spongepowered.asm.mixin.Final
    private BlockEntity blockEntity;

    @Inject(method = "tick", at = @At("HEAD"), require = 0)
    private void avp_alien$timeBlockEntityStart(CallbackInfo callbackInfo) {
        WideDiagProfiler.markStart();
    }

    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void avp_alien$timeBlockEntityEnd(CallbackInfo callbackInfo) {
        if (!WideDiagProfiler.isCapturing()) {
            return;
        }

        if (blockEntity != null) {
            WideDiagProfiler.recordBlockEntity(blockEntity);
        }
    }
}
