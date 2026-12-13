package com.alien.mixin;

import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Resin veins and webs drop one resin ball of their strain whenever a player breaks them, with any tool or a bare hand
 * (owner ruling: they never drop themselves). They share resin's "needs the right tool for drops" property, so without
 * this the loot table only rolled for an axe. Swords and shears break them faster, like cobwebs (see
 * {@link MixinItemStack_ResinWebSpeed}). NeoForge's harvest check calls this same method, so both loaders behave the
 * same.
 */
@Mixin(Player.class)
public abstract class MixinPlayer_ResinWebHarvest {

    @Inject(
        method = "hasCorrectToolForDrops(Lnet/minecraft/world/level/block/state/BlockState;)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void avp_alien$resinWebsAlwaysDrop(BlockState state, CallbackInfoReturnable<Boolean> cir) {
        if (!state.is(AlienBlockTags.RESIN_VEINS) && !state.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }
        cir.setReturnValue(true);
    }
}
