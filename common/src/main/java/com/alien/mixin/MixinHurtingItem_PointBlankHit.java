package com.alien.mixin;

import com.alien.compatibility.pointblank.PointBlankBulletResistance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Marks the target while a Point Blank round lands, so {@code GunDamageParity} can tell it from a sword swing: Point
 * Blank bullets use vanilla {@code player_attack}. Every non-explosive hit goes through {@code HurtingItem.hurtEntity};
 * see {@link PointBlankBulletResistance}. {@code @Pseudo} skips it without Point Blank. Targeted by name with remap
 * off, since the descriptor differs between NeoForge and Fabric. HEAD and RETURN cover every normal exit.
 */
@Pseudo
@Mixin(targets = "com.vicmatskiv.pointblank.item.HurtingItem", remap = false)
public abstract class MixinHurtingItem_PointBlankHit {

    @Inject(method = "hurtEntity", at = @At("HEAD"), remap = false)
    private void avp_alien$markPointBlankHit(
        LivingEntity shooter,
        EntityHitResult entityHitResult,
        Entity projectile,
        ItemStack gunStack,
        CallbackInfoReturnable<Float> callbackInfo
    ) {
        PointBlankBulletResistance.beginHit(entityHitResult.getEntity());
    }

    @Inject(method = "hurtEntity", at = @At("RETURN"), remap = false)
    private void avp_alien$clearPointBlankHit(
        LivingEntity shooter,
        EntityHitResult entityHitResult,
        Entity projectile,
        ItemStack gunStack,
        CallbackInfoReturnable<Float> callbackInfo
    ) {
        PointBlankBulletResistance.endHit();
    }
}
