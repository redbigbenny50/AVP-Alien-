package com.alien.common.gameplay.block.resin.node;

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

public class IrradiatedResinNodeBlock extends ResinNodeBlock {

    public IrradiatedResinNodeBlock(Properties properties) {
        super(properties);
    }

    @Override
    public void stepOn(@NotNull Level level, @NotNull BlockPos blockPos, @NotNull BlockState blockState, @NotNull Entity entity) {
        super.stepOn(level, blockPos, blockState, entity);

        if (!AVPHuman.MOD.isLoaded()) {
            return;
        }

        // Server only: the client added its own unsynced copy to its player.
        if (!level.isClientSide() && HumanPredicates.canBeIrradiated(entity) && entity instanceof LivingEntity livingEntity) {
            // Top up about once a second, not every tick: each re-add counts as a change and re-sends the effect.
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
