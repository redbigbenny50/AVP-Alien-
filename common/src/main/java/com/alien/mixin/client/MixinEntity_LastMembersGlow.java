package com.alien.mixin.client;

import com.alien.common.gameplay.hive.defense.ClientLastMembers;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A hive down to 10 or fewer members has them outlined through walls for everyone in its territory. Client only, like
 * {@link MixinEntity_XenoVision}: answering {@code Entity.isCurrentlyGlowing} outlines the member in this player's view
 * only. The server decides which members and who is in the territory ({@code LastMembersBeacon}).
 */
@Mixin(Entity.class)
public abstract class MixinEntity_LastMembersGlow {

    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void avp_alien$outlineLastMembers(CallbackInfoReturnable<Boolean> cir) {
        var self = (Entity) (Object) this;
        if (self.level().isClientSide && ClientLastMembers.isHighlighted(self.getId())) {
            cir.setReturnValue(true);
        }
    }
}
