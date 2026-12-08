package com.alien.common.gameplay.entity.living.alien.adolescent.ai;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Sound and particles for a juvenile eating something it killed, the same feedback as {@code MoltFeeding.consume}.
 * Unlike that path it doesn't discard the meal: the corpse and its drops belong to the death pipeline.
 */
public final class JuvenileFeeding {

    private JuvenileFeeding() {}

    public static void playEatFeedback(LivingEntity feeder, Entity meal) {
        var level = feeder.level();

        level.playSound(
            null,
            feeder.getX(),
            feeder.getY(),
            feeder.getZ(),
            SoundEvents.GENERIC_EAT,
            SoundSource.HOSTILE,
            1.0F,
            0.7F
        );

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(
                ParticleTypes.ITEM_SLIME,
                meal.getX(),
                meal.getY() + 0.4,
                meal.getZ(),
                12,
                0.2,
                0.2,
                0.2,
                0.01
            );
        }
    }
}
