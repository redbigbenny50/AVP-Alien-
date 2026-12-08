package com.alien.mixin.client;

import com.alien.client.AlienClient;
import net.minecraft.client.multiplayer.ClientLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * On joining a world, gives the xenomorph head shields their {@code blocking} item property if they couldn't get it at
 * client init (on NeoForge items register after mods are constructed - see
 * {@link AlienClient#registerShieldBlockingProperties}). Does nothing once all shields have it.
 */
@Mixin(ClientLevel.class)
public class MixinClientLevel_ShieldBlockingProperty {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void avp_alien$registerShieldBlockingProperties(CallbackInfo callbackInfo) {
        AlienClient.registerShieldBlockingProperties();
    }
}
