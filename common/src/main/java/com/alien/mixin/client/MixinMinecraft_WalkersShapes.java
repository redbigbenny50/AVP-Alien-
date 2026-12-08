package com.alien.mixin.client;

import com.alien.compatibility.walkers.client.WalkersShapeAnimations;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hands our entity types to Walkers on the first client tick that can see them; on NeoForge, client setup runs before
 * entity types are registered (see WalkersShapeAnimations.register). Afterwards this is one boolean check.
 */
@Mixin(Minecraft.class)
public abstract class MixinMinecraft_WalkersShapes {

    @Inject(method = "tick", at = @At("RETURN"))
    private void avp_alien$finishWalkersHook(CallbackInfo callback) {
        WalkersShapeAnimations.retryIfPending();
    }
}
