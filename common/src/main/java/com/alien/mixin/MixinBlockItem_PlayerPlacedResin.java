package com.alien.mixin;

import com.alien.common.gameplay.level.saveddata.PlayerPlacedResinData;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Oct 9 - remembers resin a PLAYER places, so a hive never treats it as its own wall and rebuilds it after the player
 * breaks it. See {@link PlayerPlacedResinData}.
 */
@Mixin(BlockItem.class)
public class MixinBlockItem_PlayerPlacedResin {

    @Inject(method = "place", at = @At("RETURN"))
    private void avp_alien$rememberPlayerResin(
        BlockPlaceContext context,
        CallbackInfoReturnable<InteractionResult> callbackInfo
    ) {
        if (context.getPlayer() == null || !(context.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (!callbackInfo.getReturnValue().consumesAction()) {
            return;
        }

        var pos = context.getClickedPos();
        var placed = serverLevel.getBlockState(pos);

        // Veins and webs are never put back by the hive anyway, so only masonry-type resin needs remembering.
        if (!placed.is(AlienBlockTags.RESIN) || placed.is(AlienBlockTags.RESIN_VEINS) || placed.is(AlienBlockTags.RESIN_WEBS)) {
            return;
        }

        PlayerPlacedResinData.getOrCreate(serverLevel).record(pos);
    }
}
