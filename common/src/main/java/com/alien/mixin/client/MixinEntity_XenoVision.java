package com.alien.mixin.client;

import com.alien.common.registry.init.AlienMobEffects;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Xeno vision: while the local player has Metamorphosis, every living thing within {@value #XENO_VISION_RADIUS} blocks
 * is outlined through walls. Client only: answering {@code Entity.isCurrentlyGlowing} makes the outline exist for this
 * player alone, with no effect applied and nothing synced; range is re-tested every frame. Invisible entities render as
 * outlines only, since vanilla picks {@code RenderType.outline} for invisible glowing entities.
 */
@Mixin(Entity.class)
public abstract class MixinEntity_XenoVision {

    /** How far the borrowed senses reach. */
    private static final double XENO_VISION_RADIUS = 24.0;

    private static final double XENO_VISION_RADIUS_SQUARED = XENO_VISION_RADIUS * XENO_VISION_RADIUS;

    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void avp_alien$outlineForXenoVision(CallbackInfoReturnable<Boolean> cir) {
        var self = (Entity) (Object) this;

        // Rendering asks this per entity per frame, so the cheap disqualifiers go first: wrong side, not a creature,
        // or the viewer themselves.
        if (!self.level().isClientSide || !(self instanceof LivingEntity)) {
            return;
        }

        var viewer = Minecraft.getInstance().player;
        if (viewer == null || viewer == self) {
            return;
        }

        if (!viewer.hasEffect(AlienMobEffects.getMetamorphosisHolder())) {
            return;
        }

        if (self.distanceToSqr(viewer) > XENO_VISION_RADIUS_SQUARED) {
            return;
        }

        cir.setReturnValue(true);
    }
}
