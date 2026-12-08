package com.alien.common.registry.init;

import com.alien.Alien;
import com.alien.common.registry.init.item.AlienItems;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.Potions;

public class AlienPotions {

    private static final BLibRegistry<Potion> REGISTRY = Alien.MOD.registries().create(BuiltInRegistries.POTION);

    private static final int ONE_MINUTE_IN_TICKS = 20 * 60;

    // Blood Loss has no potion: it is a wound inflicted only by a razor claw.

    public static final BLibHolder<Potion> METAMORPHOSIS = REGISTRY.createHolder(
        "metamorphosis",
        () -> new Potion(
            "metamorphosis",
            new MobEffectInstance(AlienMobEffects.getMetamorphosisHolder(), ONE_MINUTE_IN_TICKS)
        )
    );

    // Metamorphosis is untiered: the effect is an on/off growth accelerant.

    /**
     * Single-tier by design, like Metamorphosis. Instant effect: on a xenomorph it freezes growth (reversed only by
     * Metamorphosis); on a host carrying a chestburster it resets the burst clock to five days out, with an escalating
     * jelly-sickness gamble - see {@code GrowthSuppressionStatusEffect}.
     */
    public static final BLibHolder<Potion> GROWTH_SUPPRESSION = REGISTRY.createHolder(
        "growth_suppression",
        () -> new Potion(
            "growth_suppression",
            new MobEffectInstance(AlienMobEffects.getGrowthSuppressionHolder(), 1)
        )
    );

    public static final BLibHolder<Potion> SCOURGE = REGISTRY.createHolder(
        "scourge",
        () -> new Potion(
            "scourge",
            new MobEffectInstance(AlienMobEffects.getScourgeHolder(), ONE_MINUTE_IN_TICKS)
        )
    );

    /**
     * The irradiated strain bottled: a minute of radiation immunity and a minute of Glowing Talons, which doses
     * everything you hit. Aimed at players; xenomorphs are already immune.
     */
    public static final BLibHolder<Potion> IRRADIATION = REGISTRY.createHolder(
        "irradiation",
        () -> new Potion(
            "irradiation",
            new MobEffectInstance(AlienMobEffects.getRadiationResistanceHolder(), ONE_MINUTE_IN_TICKS),
            new MobEffectInstance(AlienMobEffects.getGlowingTalonsHolder(), ONE_MINUTE_IN_TICKS)
        )
    );

    // Scourge is untiered: ScourgeStatusEffect is a marker that growth stages check, so one application is enough.

    /**
     * Outputs stay BLibHolders: the potions are only queued at this point, not yet in {@code BuiltInRegistries.POTION},
     * so unwrapping here returns null and crashes world load. {@code MixinPotionBrewing_UnwrapHolder} unwraps them at
     * {@code addMix} time instead, since holders in vanilla's brewing table break recipe networking.
     */
    private static void registerBrewingRecipes() {
        var brewingRegistry = Alien.MOD.registries().createBrewingRegistry();

        // Awkward + Raw Royal Jelly -> Metamorphosis
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.RAW_ROYAL_JELLY,
            METAMORPHOSIS
        );

        // Awkward + Poison Jelly -> Growth Suppression
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.POISON_JELLY,
            GROWTH_SUPPRESSION
        );

        // Awkward + Raw Scourge Jelly -> Scourge
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.RAW_SCOURGE_JELLY,
            SCOURGE
        );

        // Awkward + Raw Irradiated Jelly -> Irradiation
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.RAW_IRRADIATED_JELLY,
            IRRADIATION
        );

        // Awkward + Chitin -> Turtle Master. Brewing is chitin's job (resin balls only smelt); plain chitin is armour
        // plating, so it brews the defensive potion.
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.CHITIN,
            Potions.TURTLE_MASTER
        );

        // Turtle Master + Chitin -> Long Turtle Master
        brewingRegistry.registerMix(
            Potions.TURTLE_MASTER,
            AlienItems.CHITIN,
            Potions.LONG_TURTLE_MASTER
        );

        // Awkward + Nether Chitin -> Fire Resistance
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.NETHER_CHITIN,
            Potions.FIRE_RESISTANCE
        );

        // Fire Resistance + Nether Chitin -> Long Fire Resistance
        brewingRegistry.registerMix(
            Potions.FIRE_RESISTANCE,
            AlienItems.NETHER_CHITIN,
            Potions.LONG_FIRE_RESISTANCE
        );

        // Awkward + Irradiated Chitin -> Strength. The irradiated strain brews the offensive line where the others brew
        // utility or defence.
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.IRRADIATED_CHITIN,
            Potions.STRENGTH
        );

        // Strength + Irradiated Chitin -> Long Strength
        brewingRegistry.registerMix(
            Potions.STRENGTH,
            AlienItems.IRRADIATED_CHITIN,
            Potions.LONG_STRENGTH
        );

        // Awkward + Aberrant Chitin -> Weakness
        brewingRegistry.registerMix(
            Potions.AWKWARD,
            AlienItems.ABERRANT_CHITIN,
            Potions.WEAKNESS
        );

        // Weakness + Aberrant Chitin -> Long Weakness
        brewingRegistry.registerMix(
            Potions.WEAKNESS,
            AlienItems.ABERRANT_CHITIN,
            Potions.LONG_WEAKNESS
        );
    }

    public static void initialize() {
        REGISTRY.registerAll();
        registerBrewingRecipes();
    }
}
