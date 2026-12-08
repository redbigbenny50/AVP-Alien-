package com.alien.mixin;

import com.alien.common.gameplay.effect.RadiationSicknessStatusEffect;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.RadiationCompat;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Glowing Talons: everything the holder lands a blow on is dosed with radiation. Hooks {@code LivingEntity.hurt} at
 * RETURN (a MobEffect has no on-hit callback), reading the attacker's effects, so only blows that land count. Aliens
 * are not dosed, except the aberrant strain, matching the irradiated strain's own claws.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_GlowingTalons {

    /** AVP: Human's radiation armour tag, by id so no avp_human class is touched; empty when the mod is absent. */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> RADIATION_RESISTANT_ARMORS =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant_armors")
        );

    /**
     * AVP: Human's tag of entities radiation never touches (undead, invulnerable, yautja via avp_predator). By id, so
     * it is just empty without avp_human, and avp_predator's tag file still counts in a pack without it.
     */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> RADIATION_RESISTANT_ENTITIES =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ENTITY_TYPE,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant")
        );

    /** The strain's own eligibility rule, so talons and claws agree on who can be dosed. */
    private static boolean avp_alien$canBeIrradiatedByTouch(LivingEntity victim) {
        // Aliens are radiation-immune except the aberrant strain (the weak line), mirroring the
        // avp_human:radiation_resistant tag we contribute to.
        if (victim instanceof Alien irradiatedAlien && irradiatedAlien.getVariant() != AlienVariant.ABERRANT) {
            return false;
        }

        if (victim.getType().is(RADIATION_RESISTANT_ENTITIES)) {
            return false;
        }

        return !com.blib.api.common.entity.v1.BLibEntityPredicates.hasFullArmorSetMatching(
            victim,
            stack -> stack.is(RADIATION_RESISTANT_ARMORS)
        );
    }

    @Inject(method = "hurt", at = @At("RETURN"))
    private void avp_alien$doseWithGlowingTalons(
        DamageSource damageSource,
        float damageAmount,
        CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        if (!Boolean.TRUE.equals(callbackInfo.getReturnValue())) {
            return;
        }

        var victim = (LivingEntity) (Object) this;
        if (victim.level().isClientSide) {
            return;
        }

        // Cheap checks first: this runs on every server-side hurt, and the armour check walks the whole set.
        if (!(damageSource.getEntity() instanceof LivingEntity attacker) || attacker == victim) {
            return;
        }

        if (!attacker.hasEffect(AlienMobEffects.getGlowingTalonsHolder())) {
            return;
        }

        if (!avp_alien$canBeIrradiatedByTouch(victim)) {
            return;
        }

        // The same bridge the irradiated strain uses.
        if (AVPHuman.MOD.isLoaded()) {
            RadiationCompat.irradiateOnHit(victim);
            return;
        }

        victim.addEffect(
            new MobEffectInstance(
                AlienMobEffects.getRadiationSicknessHolder(),
                RadiationSicknessStatusEffect.JELLY_DOSE_DURATION_TICKS,
                0
            )
        );
    }
}
