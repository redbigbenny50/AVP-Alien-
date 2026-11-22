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
 * Nov 14 - a parasite riding a host that is lying down (a bed, or an avp_predator sacrificial altar) sits on its face.
 * <p>
 * Vanilla seats a passenger on top of its vehicle's hitbox, and a sleeper's hitbox is the 0.2-block box at the point
 * its body is drawn from - the feet, on an altar. The renderer already draws the hugger on the face (see LyingHost);
 * this moves the hugger itself there too, so hitting it, its sounds and particles all happen at the face rather than
 * down by the victim's feet. Standing hosts, and every other passenger, keep vanilla's seat.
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
