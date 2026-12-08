package com.alien.mixin;

import com.alien.common.gameplay.hive.diag.WideDiagProfiler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Times every server entity tick for {@code /avp diag all}, at {@code Level.guardEntityTick}, which every entity tick
 * passes through. Hot path: both handlers return after one volatile read ({@link WideDiagProfiler#isCapturing()})
 * unless a capture is running. require = 0, so a moved target disables the diagnostic rather than crashing.
 */
@Mixin(Level.class)
public abstract class MixinLevel_WideDiag {

    @Inject(method = "guardEntityTick", at = @At("HEAD"), require = 0)
    private <T extends Entity> void avp_alien$timeEntityTickStart(
        Consumer<T> consumer,
        T entity,
        CallbackInfo callbackInfo
    ) {
        if (!WideDiagProfiler.isCapturing()) {
            return;
        }

        WideDiagProfiler.markStart();
    }

    @Inject(method = "guardEntityTick", at = @At("TAIL"), require = 0)
    private <T extends Entity> void avp_alien$timeEntityTickEnd(
        Consumer<T> consumer,
        T entity,
        CallbackInfo callbackInfo
    ) {
        if (!WideDiagProfiler.isCapturing()) {
            return;
        }

        WideDiagProfiler.recordEntity(entity);
    }
}
