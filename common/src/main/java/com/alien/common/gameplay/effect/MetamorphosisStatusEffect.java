package com.alien.common.gameplay.effect;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.model.alien.Host;
import com.alien.common.util.AlienEmbryoUtil;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * The growth accelerant (deliberately untiered - see {@code AlienPotions}). On a xenomorph it clears growth suppression
 * and collapses any remaining molt phases via {@code MoltingManager#skipToFullMaturity()}; on a chestburster host it
 * jumps gestation to the burst threshold; on a baby arrested by Growth Suppression it grows it up at once. On a player
 * it also outlines living things within 24 blocks through walls, client-side only - see {@code MixinEntity_XenoVision}.
 */
public class MetamorphosisStatusEffect extends MobEffect {

    private static final int GREEN_PARTICLE_COLOR = 0x8BF200;

    public MetamorphosisStatusEffect() {
        super(MobEffectCategory.NEUTRAL, GREEN_PARTICLE_COLOR);
    }

    @Override
    public void onEffectStarted(@NotNull LivingEntity livingEntity, int amplifier) {
        if (livingEntity.level().isClientSide) {
            return;
        }

        if (livingEntity instanceof Alien alien) {
            alien.setPoisoned(false);

            // All remaining molt phases complete in one step. No-op without a molting profile or at full size.
            if (!alien.getMoltingManager().hasReachedTargetScale()) {
                alien.getMoltingManager().skipToFullMaturity();
            }

            // Then finish any time-based growth stage (adolescent stages are bare timers). Order matters: GrowthManager
            // won't grow until the molting profile is fully matured, so skipToFullMaturity() must run first.
            // getGrowthManager() is on Xenomorph, not Alien, so chestbursters are skipped.
            if (alien instanceof Xenomorph xenomorph) {
                xenomorph.getGrowthManager().completeTimeBasedGrowth();
            }

            return;
        }

        if (livingEntity instanceof Host host && host.getEmbryoType().isSome()) {
            host.setEmbryoGrowthTimeInTicks(AlienEmbryoUtil.BURST_TIME_IN_TICKS);
            return;
        }

        // An arrested baby: setAge(0) crosses the age boundary, so vanilla clears the baby flag and fires
        // ageBoundaryReached. Ordinary babies are untouched.
        if (
            livingEntity instanceof AgeableMob ageable
                && ageable.getAge() <= GrowthSuppressionStatusEffect.ARRESTED_BABY_THRESHOLD
        ) {
            ageable.setAge(0);
        }
    }
}
