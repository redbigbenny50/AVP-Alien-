package com.alien.fabric.data.tag;

import com.alien.common.registry.key.AlienDamageTypeKeys;
import com.alien.common.registry.tag.AlienDamageTypesTags;
import com.blib.api.common.tag.v1.BLibDamageTypeTags;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricTagProvider;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;

import java.util.concurrent.CompletableFuture;

public class AlienDamageTypeTagProvider extends FabricTagProvider<DamageType> {

    public AlienDamageTypeTagProvider(FabricDataOutput output, CompletableFuture<HolderLookup.Provider> registriesFuture) {
        super(output, Registries.DAMAGE_TYPE, registriesFuture);
    }

    @Override
    protected void addTags(HolderLookup.Provider wrapperLookup) {
        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_ARMOR)
            .add(AlienDamageTypeKeys.CHESTBURSTING);

        // The burst must land even on an invulnerable host, or the embryo inside it would never hatch.
        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_INVULNERABILITY)
            .add(AlienDamageTypeKeys.CHESTBURSTING);

        // Ravager attacks and the razor claw's charge skip armour but stay shield-blockable: vanilla's bypasses_armor
        // implies bypasses_shield, so use BLib's bypasses_armor_only instead.
        getOrCreateTagBuilder(BLibDamageTypeTags.BYPASSES_ARMOR_ONLY)
            .add(
                AlienDamageTypeKeys.RAVAGER_CLAW,
                AlienDamageTypeKeys.RAVAGER_SPECIAL,
                AlienDamageTypeKeys.RAZOR_CLAW_CHARGE
            );

        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_ENCHANTMENTS)
            .add(
                AlienDamageTypeKeys.CHESTBURSTING
            );

        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_RESISTANCE)
            .add(
                AlienDamageTypeKeys.CHESTBURSTING
            );

        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_SHIELD)
            .add(
                AlienDamageTypeKeys.CHESTBURSTING
            );

        getOrCreateTagBuilder(DamageTypeTags.BYPASSES_WOLF_ARMOR)
            .add(
                AlienDamageTypeKeys.CHESTBURSTING
            );

        getOrCreateTagBuilder(AlienDamageTypesTags.ACID)
            .add(
                AlienDamageTypeKeys.ACID,
                AlienDamageTypeKeys.ACID_SPIT
            );

        getOrCreateTagBuilder(DamageTypeTags.NO_KNOCKBACK)
            .addTag(AlienDamageTypesTags.ACID)
            .add(
                AlienDamageTypeKeys.CHESTBURSTING,
                AlienDamageTypeKeys.SMOTHERING
            );

        getOrCreateTagBuilder(DamageTypeTags.IS_PROJECTILE)
            .add(
                AlienDamageTypeKeys.ACID_SPIT
            );

        // Freeze isn't here: it goes through EXTREME_COLD and StrainHazardImmunity, per strain (the nether strain takes
        // it).
        getOrCreateTagBuilder(AlienDamageTypesTags.DOES_NOT_HURT_ALIENS)
            .addTag(AlienDamageTypesTags.ACID)
            .add(
                DamageTypes.DROWN,
                DamageTypes.IN_WALL
            );

        addSpaceHazardDamageTypes();
    }

    /**
     * The space mods' hazards as damage-type tags, so StrainHazardImmunity can answer them per strain. Optional
     * entries, since neither Ad Astra nor Stellaris is on the datagen classpath. Ad Astra's heat and cold are vanilla
     * fire and freeze.
     */
    private void addSpaceHazardDamageTypes() {
        getOrCreateTagBuilder(AlienDamageTypesTags.SUFFOCATION)
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "oxygen"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "oxygen"));

        getOrCreateTagBuilder(AlienDamageTypesTags.EXTREME_COLD)
            .add(DamageTypes.FREEZE);

        getOrCreateTagBuilder(AlienDamageTypesTags.ACID_RAIN)
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "acid_rain"));

        // Irradiated xenos are immune to cold: avp_human's cryofluid and cryo vapor count as cryo fuel too. Optional.
        getOrCreateTagBuilder(AlienDamageTypesTags.CRYO_FUEL)
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "cryo_fuel"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "cryofluid"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "cryo_vapor"));

        getOrCreateTagBuilder(AlienDamageTypesTags.ROCKET_FLAMES)
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "rocket_flames"));
    }
}
