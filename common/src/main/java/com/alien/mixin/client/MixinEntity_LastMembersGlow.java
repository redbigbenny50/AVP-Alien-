package com.alien.mixin.client;

import com.alien.common.gameplay.hive.defense.ClientLastMembers;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * [stated] Oct 29: a hive down to 10 or fewer members has them outlined through walls for everyone in its territory.
 * <p>
 * Client only, like xeno vision ({@link MixinEntity_XenoVision}): {@code Minecraft.shouldEntityAppearGlowing} asks
 * {@code Entity.isCurrentlyGlowing}, so answering yes here outlines the member in THIS player's view and nowhere else -
 * no mob effect, nothing synced, nothing written. Which members, and whether this player is in the territory, is the
 * server's call ({@code LastMembersBeacon}); this only reads the list it sent.
 * </p>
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
