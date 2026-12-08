package com.alien.mixin.client;

import com.alien.client.render.CaptureChainLeashRenderer;
import com.alien.client.render.CaptureHoldClientState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Draws the capture chain from holder to held mob at the head of {@code EntityRenderer#render} (the same entity-local
 * frame vanilla uses for leashes). Purely additive; the queen's BLib renderer calls {@code super.render()}, so this one
 * inject covers her and every vanilla-rendered mob.
 */
@Mixin(EntityRenderer.class)
public abstract class MixinEntityRenderer_CaptureChainLeash {

    /**
     * Keeps a chained mob renderable while the chain to its holder is on screen. The chain is drawn from the held mob's
     * renderer, so culling the mob would hide the chain; like vanilla leads, the visibility test is widened to the box
     * spanning both ends.
     */
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private void avp_alien$keepChainedMobRenderable(
        Entity entity,
        Frustum frustum,
        double cameraX,
        double cameraY,
        double cameraZ,
        CallbackInfoReturnable<Boolean> cir
    ) {
        Entity holder = CaptureHoldClientState.holderOf(entity);
        if (holder == null) {
            return;
        }
        // The span from the holder to the held mob, padded so the sag of the ribbon is inside the test too.
        var span = new AABB(entity.position(), holder.position()).inflate(2.0);
        if (frustum.isVisible(span)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "render", at = @At("HEAD"))
    private void avp_alien$drawCaptureChain(
        Entity entity,
        float entityYaw,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource buffer,
        int packedLight,
        CallbackInfo ci
    ) {
        Entity holder = CaptureHoldClientState.holderOf(entity);
        if (holder != null) {
            CaptureChainLeashRenderer.render(entity, holder, partialTick, poseStack, buffer);
        }
    }
}
