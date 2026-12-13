package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.gameplay.effect.RadiationSicknessStatusEffect;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.RadiationCompat;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;

/**
 * How irradiated eggs and huggers die: they explode. The irradiated strain has no chestburster, so its egg (when
 * damaged) and hugger (on reaching a face) are ordnance. Modelled on AVP: Human's irradiated grenade but with
 * {@code ExplosionInteraction.NONE}, so hives don't blow up their own corridors. Radiation goes through AVP: Human's
 * exposure counter when present, otherwise {@link RadiationSicknessStatusEffect}; aliens are skipped except aberrants.
 */
public final class IrradiatedDetonation {

    /** Matches the grenade. Large enough to clear a chamber, small enough not to reach the next one. */
    private static final float EXPLOSION_RADIUS = 3.0F;

    /** The lingering hazard the blast leaves behind, in blocks. */
    private static final float CLOUD_RADIUS = 5.0F;

    /** How long the cloud sits before it has shrunk to nothing. */
    private static final int CLOUD_DURATION_TICKS = 20 * 15;

    private IrradiatedDetonation() {
        throw new UnsupportedOperationException();
    }

    /** Blast, dose, and leave a cloud. Server side only; the caller is responsible for removing the entity. */
    public static void detonate(Alien source) {
        if (!(source.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return;
        }

        serverLevel.explode(
            source,
            source.getX(),
            source.getY(),
            source.getZ(),
            EXPLOSION_RADIUS,
            false,
            Level.ExplosionInteraction.NONE
        );

        doseEverythingCaught(source, serverLevel);
        leaveCloud(source, serverLevel);
    }

    /** Radiation is the real payload, so it's applied to everything in the blast, not left to the cloud. */
    private static void doseEverythingCaught(Alien source, net.minecraft.server.level.ServerLevel serverLevel) {
        var box = source.getBoundingBox().inflate(EXPLOSION_RADIUS);

        for (var caught : serverLevel.getEntitiesOfClass(LivingEntity.class, box, candidate -> candidate != source)) {
            irradiate(caught);
        }
    }

    /**
     * One dose through whichever radiation system is present. Public so the cloud and other strain weapons share it.
     */
    public static void irradiate(LivingEntity victim) {
        if (!canBeIrradiated(victim)) {
            return;
        }

        if (AVPHuman.MOD.isLoaded()) {
            RadiationCompat.addExposure(victim, RadiationCompat.EXPOSURE_PER_SICKNESS_LEVEL);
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

    /** Xenomorphs are radiation-immune except aberrants, which is why they can't convert to irradiated and die here. */
    private static boolean canBeIrradiated(Entity victim) {
        return !(victim instanceof Alien alien)
            || alien.getVariant() == com.alien.common.model.alien.variant.AlienVariant.ABERRANT;
    }

    /** An ash cloud that shrinks to nothing over its life, so the ground stays hot for a while after the bang. */
    private static void leaveCloud(Alien source, net.minecraft.server.level.ServerLevel serverLevel) {
        var cloud = new AreaEffectCloud(serverLevel, source.getX(), source.getY(), source.getZ());
        cloud.setRadius(CLOUD_RADIUS);
        cloud.setDuration(CLOUD_DURATION_TICKS);
        cloud.setRadiusPerTick(-cloud.getRadius() / cloud.getDuration());
        cloud.setParticle(ParticleTypes.ASH);

        // With AVP: Human loaded our own sickness effect does nothing, so the cloud carries Human's radiation effect.
        // Human folds a foreign dose into its exposure counter; amplifier 1 is one sickness level, the same as a dose
        // from irradiate().
        var humanRadiation = AVPHuman.MOD.isLoaded() ? Alien.radiationEffect().orElse(null) : null;
        if (humanRadiation != null) {
            cloud.addEffect(
                new MobEffectInstance(humanRadiation, RadiationSicknessStatusEffect.JELLY_DOSE_DURATION_TICKS, 1)
            );
        } else {
            cloud.addEffect(
                new MobEffectInstance(
                    AlienMobEffects.getRadiationSicknessHolder(),
                    RadiationSicknessStatusEffect.JELLY_DOSE_DURATION_TICKS,
                    0
                )
            );
        }

        serverLevel.addFreshEntity(cloud);
    }
}
