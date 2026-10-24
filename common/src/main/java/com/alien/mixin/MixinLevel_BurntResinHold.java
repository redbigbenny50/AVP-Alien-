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
 * [stated] Oct 20 - the one gate for the burnt-resin repair cooldown (see HiveBurnCooldown). Every block change in the
 * game passes through here, so:
 * <ul>
 * <li>RESIN becoming a BURNT piece (by any means - avp_human's cryo and infernium, irradiated blood, powder snow)
 * starts the hive's cooldown;</li>
 * <li>RESIN going back onto a BURNT piece while that hive's cooldown runs is refused - whichever repair, upkeep,
 * stamping or spreading path asked for it.</li>
 * </ul>
 * ⚡ Cost: the common case is two tag checks on the new state and returns. The old state is only read when one of them
 * matches, and the claim is only looked up when both do.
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
