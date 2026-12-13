package com.alien.mixin;

import com.alien.common.gameplay.block.resin.ResinFire;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Marks the block a player is mining while the server destroys it, so resin mined beside fire drops as resin and is not
 * also turned into burnt resin (see MixinBlockBehaviour_ResinConversion).
 */
@Mixin(ServerPlayerGameMode.class)
public abstract class MixinServerPlayerGameMode_ResinMining {

    @Inject(method = "destroyBlock", at = @At("HEAD"))
    private void avp_alien$markPlayerMining(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        ResinFire.beginPlayerMining(pos);
    }

    @Inject(method = "destroyBlock", at = @At("RETURN"))
    private void avp_alien$unmarkPlayerMining(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        ResinFire.endPlayerMining();
    }
}
