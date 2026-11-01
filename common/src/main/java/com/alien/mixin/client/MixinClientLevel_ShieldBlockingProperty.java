package com.alien.mixin.client;

import com.alien.client.AlienClient;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Nov 1 - joining a world: the xenomorph head shields get their {@code blocking} item property now if they could not at
 * client init (on NeoForge the items are not registered until after mods are constructed - see
 * {@link AlienClient#registerShieldBlockingProperties}). Every item is registered by now, and nothing can be blocking
 * before a world exists. Does nothing once all shields have it.
 */
@Mixin(ClientLevel.class)
public class MixinClientLevel_ShieldBlockingProperty {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void avp_alien$registerShieldBlockingProperties(CallbackInfo callbackInfo) {
        AlienClient.registerShieldBlockingProperties();
    }
}
