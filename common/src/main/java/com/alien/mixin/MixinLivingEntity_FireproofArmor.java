package com.alien.mixin;

import com.alien.common.gameplay.armor.ArmorSetEffects;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A full nether chitin set makes its wearer fireproof, as both armour tooltips promise; the old
 * {@code BLibItemTags.FIRE_RESISTANT_ARMORS} route is read by nothing. Fire damage ({@code DamageTypeTags.IS_FIRE}) is
 * refused outright rather than applying a fire-resistance effect, which would show an icon and could be cleared by
 * milk.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_FireproofArmor {

    @Inject(at = @At("HEAD"), method = "hurt", cancellable = true)
    private void avp_alien$netherChitinSetIsFireproof(
        DamageSource source,
        float amount,
        CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        if (source.is(DamageTypeTags.IS_FIRE) && ArmorSetEffects.isWearingFireproofSet(LivingEntity.class.cast(this))) {
            callbackInfo.setReturnValue(false);
        }
    }

    /** Put the flames out as well, or the wearer stays visibly ablaze while never taking damage. */
    @Inject(at = @At("HEAD"), method = "tick")
    private void avp_alien$netherChitinSetSmothersFlames(CallbackInfo callbackInfo) {
        var self = LivingEntity.class.cast(this);

        if (self.getRemainingFireTicks() > 0 && ArmorSetEffects.isWearingFireproofSet(self)) {
            self.clearFire();
        }
    }
}
