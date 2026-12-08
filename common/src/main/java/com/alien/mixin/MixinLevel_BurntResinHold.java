package com.alien.mixin;

import com.alien.common.gameplay.block.resin.BurntResin;
import com.alien.common.gameplay.hive.structure.HiveBurnCooldown;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The single gate for the burnt-resin repair cooldown (see HiveBurnCooldown); every block change passes here. Resin
 * becoming burnt (by any means) starts the hive's cooldown, and resin going back onto a burnt piece is refused while
 * that cooldown runs. Cheap: two tag checks on the new state, the old state and claim only on a match.
 */
@Mixin(Level.class)
public abstract class MixinLevel_BurntResinHold {

    @Inject(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void avp_alien$holdBurntResin(
        BlockPos pos,
        BlockState next,
        int flags,
        int recursionLeft,
        CallbackInfoReturnable<Boolean> cir
    ) {
        var level = (Level) (Object) this;

        if (level.isClientSide) {
            return;
        }

        var nextIsResin = next.is(AlienBlockTags.RESIN);
        var nextIsBurnt = !nextIsResin && next.is(BurntResin.BURNT_RESIN);

        if (!nextIsResin && !nextIsBurnt) {
            return;
        }

        var current = level.getBlockState(pos);

        if (nextIsBurnt) {
            if (current.is(AlienBlockTags.RESIN)) {
                HiveBurnCooldown.onConverted(level, pos);
            }

            return;
        }

        if (HiveBurnCooldown.holds(level, pos, current, next)) {
            cir.setReturnValue(false);
        }
    }
}
