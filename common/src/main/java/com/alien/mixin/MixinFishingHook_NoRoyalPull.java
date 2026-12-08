package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor;
import com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stops a fishing rod dragging a seated royal, her ovipositor, or a royal cocoon. Cancels the pull rather than the hit
 * (canBeHitByProjectile would also stop arrows); the hook still attaches, it just can't move her.
 */
@Mixin(FishingHook.class)
public abstract class MixinFishingHook_NoRoyalPull {

    @Inject(at = @At("HEAD"), method = "pullEntity", cancellable = true)
    private void avp_alien$refuseToPullAnchoredHiveEntities(Entity entity, CallbackInfo callbackInfo) {
        // Exception: a queen on her chained eggsack holds no claim and anchors no hive, so she can be pulled.
        var captive = avp_alien$chainedSackQueen(entity);
        if (captive != null) {
            if (entity != captive) {
                // Hooked the sack: it rides her, so pull her with vanilla's vector and cancel the pull on the sack.
                var owner = ((FishingHook) (Object) this).getOwner();
                if (owner != null) {
                    var hook = (FishingHook) (Object) this;
                    captive.setDeltaMovement(
                        captive.getDeltaMovement()
                            .add(
                                new Vec3(owner.getX() - hook.getX(), owner.getY() - hook.getY(), owner.getZ() - hook.getZ())
                                    .scale(0.1)
                            )
                    );
                }
                callbackInfo.cancel();
            }
            // Queen.travel freezes a seated captive's horizontal motion every tick; open a short window so the pull
            // applies.
            captive.allowExternalPull();
            return;
        }
        if (avp_alien$isAnchored(entity)) {
            callbackInfo.cancel();
        }
    }

    /** The queen if {@code entity} is a captive seated on her chained eggsack, or that eggsack itself; else null. */
    private static Queen avp_alien$chainedSackQueen(Entity entity) {
        if (entity instanceof Ovipositor sack && sack.isChainedEggsack() && sack.getVehicle() instanceof Queen queen) {
            return queen;
        }
        if (entity instanceof Queen queen) {
            var sack = queen.getOvipositorManager().getOvipositorOrNull();
            if (sack != null && sack.isChainedEggsack()) {
                return queen;
            }
        }
        return null;
    }

    /**
     * Whether this entity is anchored hive furniture a line must never move. A royal is only protected while she has an
     * ovipositor.
     */
    private static boolean avp_alien$isAnchored(Entity entity) {
        if (entity instanceof Ovipositor || entity instanceof RoyalCocoon) {
            return true;
        }

        // A royal on her sack would be dragged off the seat, so cancel on her too.
        if (entity instanceof EggLayer royal && royal.hasOvipositor()) {
            return true;
        }

        return entity.getVehicle() instanceof Ovipositor;
    }
}
