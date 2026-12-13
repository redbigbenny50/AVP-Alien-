package com.alien.common.gameplay.entity.living.alien.parasite;

import com.alien.common.model.alien.Host;
import com.alien.common.util.AlienEmbryoUtil;
import net.minecraft.world.entity.LivingEntity;

/**
 * A marked embryo bursts on its host's death, whatever killed them, so poisoning the host never cheats the birth.
 * Marks: the jelly death sentence ({@code embryoWithered}), Jelly Sickness IV (marks the embryo withered here), and
 * radiation ({@code embryoIrradiated}, the burster keeps its boiler destiny). Called from LivingEntity.die and from
 * ServerPlayer.die, which overrides it without calling super.
 */
public final class HostDeathBurst {

    /** Jelly Sickness IV: dying with it counts as the death sentence landing. */
    private static final int LETHAL_JELLY_SICKNESS_AMPLIFIER = 3;

    private HostDeathBurst() {}

    public static void onDeath(LivingEntity self) {
        if (self.level().isClientSide || !(self instanceof Host host) || host.getEmbryoType().isNone()) {
            return;
        }

        var jellySickness = self.getEffect(com.alien.common.registry.init.AlienMobEffects.getJellySicknessHolder());
        if (jellySickness != null && jellySickness.getAmplifier() >= LETHAL_JELLY_SICKNESS_AMPLIFIER) {
            host.setEmbryoWithered(true);
        }

        if (!host.isEmbryoWithered() && !host.isEmbryoIrradiated()) {
            return;
        }

        AlienEmbryoUtil.birthEmbryos(self);
        self.level()
            .playSound(
                null,
                self,
                com.alien.common.registry.init.AlienSoundEvents.ENTITY_CHESTBURSTER_BURST.get(),
                net.minecraft.sounds.SoundSource.HOSTILE,
                0.25F,
                1
            );
        host.removeEmbryo();
    }
}
