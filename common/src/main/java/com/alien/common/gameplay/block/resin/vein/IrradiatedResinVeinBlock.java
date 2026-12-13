package com.alien.common.gameplay.block.resin.vein;

import com.alien.compatibility.avp_human.AVPHuman;
import com.human.common.gameplay.effect.RadiationStatusEffect;
import com.human.common.registry.init.HumanMobEffects;
import com.human.util.HumanPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;

public class IrradiatedResinVeinBlock extends ResinVeinBlock {

    public IrradiatedResinVeinBlock(Properties properties) {
        super(properties);
    }

    /**
     * Radiation is given here, not in stepOn: this block has no collision, so vanilla never calls stepOn for it. The
     * dose is topped up about once a second rather than every tick, so standing in it doesn't resend the effect each
     * tick.
     */
    @Override
    protected void entityInside(@NotNull BlockState blockState, @NotNull Level level, @NotNull BlockPos blockPos, @NotNull Entity entity) {
        super.entityInside(blockState, level, blockPos, entity);

        if (!AVPHuman.MOD.isLoaded() || level.isClientSide()) {
            return;
        }

        if (HumanPredicates.canBeIrradiated(entity) && entity instanceof LivingEntity livingEntity) {
            var current = livingEntity.getEffect(HumanMobEffects.getRadiationHolder());

            if (
                current == null
                    || current.isAmbient()
                    || current.getDuration() < RadiationStatusEffect.SHORT_EFFECT_DURATION_IN_TICKS - 20
            ) {
                livingEntity.addEffect(
                    new MobEffectInstance(HumanMobEffects.getRadiationHolder(), RadiationStatusEffect.SHORT_EFFECT_DURATION_IN_TICKS, 0)
                );
            }
        }
    }
}
