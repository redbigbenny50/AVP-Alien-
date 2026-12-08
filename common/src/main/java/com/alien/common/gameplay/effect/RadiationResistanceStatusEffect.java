package com.alien.common.gameplay.effect;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.util.AlienIrradiationUtil;
import com.alien.compatibility.avp_human.RadiationCompat;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * Radiation immunity from both systems. AVP: Human checks only entity tags and armour, so this pins its exposure
 * counter at zero every tick; {@link RadiationSicknessStatusEffect} stands down while this is active. On an alien it
 * transmutes: a normal or nether xenomorph becomes irradiated and an aberrant one dies. Hung on this effect, not
 * {@code GlowingTalonsStatusEffect}, so a potion that grants both transmutes only once.
 */
public class RadiationResistanceStatusEffect extends MobEffect {

    /**
     * The irradiated jelly's ice blue (#2ADBFE), so the potion matches the jelly it is brewed from. Radiation sickness
     * stays toxic green: it is the harm, not the potion.
     */
    private static final int JELLY_ICE_BLUE = 0x2ADBFE;

    public RadiationResistanceStatusEffect() {
        super(MobEffectCategory.BENEFICIAL, JELLY_ICE_BLUE);
    }

    @Override
    public void onEffectStarted(@NotNull LivingEntity livingEntity, int amplifier) {
        if (livingEntity.level().isClientSide || !(livingEntity instanceof Alien alien)) {
            return;
        }

        AlienIrradiationUtil.irradiate(alien);
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int tickCount, int amplifier) {
        return true;
    }

    @Override
    public boolean applyEffectTick(@NotNull LivingEntity livingEntity, int amplifier) {
        if (!livingEntity.level().isClientSide) {
            RadiationCompat.clearExposure(livingEntity);
        }

        return true;
    }
}
