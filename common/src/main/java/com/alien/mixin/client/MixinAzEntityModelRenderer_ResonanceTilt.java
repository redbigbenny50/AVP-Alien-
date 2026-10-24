package com.alien.mixin.client;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.blib.api.client.render.v1.entity.model.AzEntityModelRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * [stated] Oct 20 - a xeno asleep in a resonator's field lies on its side: "rotate them on their side and onto the
 * ground", rolling over across a second as it goes down (while its molt enter plays) and back up as it wakes (while its
 * emerge plays). After the body's own turn, so it rolls about its own length; lifted by half its width so it lies ON
 * the ground rather than half through it. Nothing at all for an alien that is upright.
 */
@Mixin(value = AzEntityModelRenderer.class, remap = false)
public abstract class MixinAzEntityModelRenderer_ResonanceTilt {

    @Inject(method = "applyRotations", at = @At("RETURN"))
    private void avp_alien$resonanceTilt(
        Entity animatable,
        PoseStack poseStack,
        float ageInTicks,
        float rotationYaw,
        float partialTick,
        float nativeScale,
        CallbackInfo callbackInfo
    ) {
        if (!(animatable instanceof Alien alien)) {
            return;
        }

        var tilt = alien.resonanceTilt(partialTick);

        if (tilt <= 0.0F) {
            return;
        }

        poseStack.translate(0.0F, alien.getBbWidth() * 0.5F * tilt, 0.0F);
        poseStack.mulPose(Axis.ZP.rotationDegrees(90.0F * tilt));
    }
}
