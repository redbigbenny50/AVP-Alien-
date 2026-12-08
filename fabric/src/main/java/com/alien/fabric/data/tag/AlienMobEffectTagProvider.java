package com.alien.fabric.data.tag;

import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.tag.AlienMobEffectTags;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricTagProvider;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;

import java.util.concurrent.CompletableFuture;

public class AlienMobEffectTagProvider extends FabricTagProvider<MobEffect> {

    public AlienMobEffectTagProvider(FabricDataOutput output, CompletableFuture<HolderLookup.Provider> registriesFuture) {
        super(output, Registries.MOB_EFFECT, registriesFuture);
    }

    @Override
    protected void addTags(HolderLookup.Provider wrapperLookup) {
        getOrCreateTagBuilder(AlienMobEffectTags.DOES_NOT_AFFECT_ALIENS)
            .add(
                MobEffects.BLINDNESS.value(),
                MobEffects.CONFUSION.value(),
                MobEffects.DARKNESS.value(),
                MobEffects.DIG_SLOWDOWN.value(),
                MobEffects.HARM.value(),
                MobEffects.INFESTED.value(),
                MobEffects.MOVEMENT_SLOWDOWN.value(),
                MobEffects.POISON.value(),
                MobEffects.WEAKNESS.value(),
                MobEffects.WITHER.value()
            );

        // The host's own pregnancy state, which must not become a permanent trait of what crawls out of it.
        getOrCreateTagBuilder(AlienMobEffectTags.NOT_INHERITED_BY_EMBRYO)
            .add(
                // Rung IV deals wither-type damage on a loop with no health floor; inherited, it stalls the burster
                // forever.
                AlienMobEffects.getJellySicknessHolder().value(),
                // The potion that triggered the birth; inherited, it would sit on the newborn permanently.
                AlienMobEffects.getMetamorphosisHolder().value(),
                AlienMobEffects.getGrowthSuppressionHolder().value(),
                // Would send the newborn straight up the scourge ladder on a parent's dose.
                AlienMobEffects.getScourgeHolder().value(),
                // Unbounded poison, and blood loss shaves max health with no end to restore it.
                AlienMobEffects.getHivesBaneHolder().value(),
                AlienMobEffects.getBloodLossHolder().value(),
                // Would make the newborn permanently radiation-immune off its parent's dose; an aberrant burster must
                // never be,
                // since radiation weakness is why that strain can't convert.
                AlienMobEffects.getRadiationResistanceHolder().value(),
                // An endless sickness on a newborn is a permanent damage loop.
                AlienMobEffects.getRadiationSicknessHolder().value()
            );
    }
}
