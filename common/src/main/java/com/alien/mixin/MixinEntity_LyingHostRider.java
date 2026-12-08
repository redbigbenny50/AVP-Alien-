package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.parasite.LyingHost;
import com.alien.common.gameplay.entity.living.alien.parasite.Parasite;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A parasite riding a host that is lying down (a bed, or an avp_predator sacrificial altar) sits on its face. Vanilla
 * seats passengers on top of the sleeper's 0.2-block hitbox, at the feet on an altar; the renderer already draws the
 * hugger on the face (see LyingHost), and this moves the hugger itself there so hits, sounds and particles match.
 * Standing hosts and other passengers keep vanilla's seat.
 */
@Mixin(Entity.class)
public abstract class MixinEntity_LyingHostRider {

    @Inject(
        method = "positionRider(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity$MoveFunction;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void avp_alien$parasiteOnLyingFace(Entity passenger, Entity.MoveFunction callback, CallbackInfo ci) {
        if (!(passenger instanceof Parasite) || !((Object) this instanceof LivingEntity host) || !LyingHost.isLyingDown(host)) {
            return;
        }

        var face = LyingHost.facePoint(host);
        callback.accept(passenger, face.x, face.y, face.z);
        ci.cancel();
    }
}
