package com.alien.mixin.client;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A player carrying an egg cradles it at the chest with both arms forward, like Carry On holds a block. Applied after
 * the model's own pose so legs and body still animate; PlayerModel copies the sleeves from the arms afterwards.
 */
@Mixin(HumanoidModel.class)
public abstract class MixinHumanoidModel_EggCarryPose<T extends LivingEntity> {

    /** Arms raised forward (about 70 degrees, in radians) and turned slightly in, round the egg. */
    private static final float ARMS_UP = -1.22F;

    private static final float ARMS_IN = 0.28F;

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("RETURN"))
    private void avp_alien$eggCarryPose(
        T entity,
        float limbSwing,
        float limbSwingAmount,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        CallbackInfo callbackInfo
    ) {
        if (!(entity instanceof Player player) || !EggCarrying.isCarrying(player)) {
            return;
        }

        // The arms are public model fields; no @Shadow needed.
        var model = (HumanoidModel<?>) (Object) this;
        var rightArm = model.rightArm;
        var leftArm = model.leftArm;

        rightArm.xRot = ARMS_UP;
        rightArm.yRot = -ARMS_IN;
        rightArm.zRot = 0.0F;
        leftArm.xRot = ARMS_UP;
        leftArm.yRot = ARMS_IN;
        leftArm.zRot = 0.0F;
    }
}
