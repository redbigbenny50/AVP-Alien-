package com.alien.fabric.data.tag;

import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.fabric.compatibility.stellaris.common.registry.tag.StellarisEntityTypeTags;
import mods.cybercat.gigeresque.common.tags.GigTags;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricTagProvider;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

import java.util.concurrent.CompletableFuture;

public class AlienEntityTypeTagProvider extends FabricTagProvider.EntityTypeTagProvider {

    public AlienEntityTypeTagProvider(FabricDataOutput output, CompletableFuture<HolderLookup.Provider> completableFuture) {
        super(output, completableFuture);
    }

    /** The drone's bounding-box volume: with Carry On, mobs larger than a drone can't be carried. */
    private static final double DRONE_VOLUME = AlienEntityTypes.DRONE_WIDTH * AlienEntityTypes.DRONE_WIDTH
        * AlienEntityTypes.DRONE_HEIGHT;

    /**
     * With Carry On installed, nothing larger than a drone (by bounding-box volume, so a cow still qualifies but a
     * crusher does not) can be picked up. Ships as plain data in Carry On's own {@code carryon:entity_blacklist} tag,
     * so no code depends on Carry On. Measures every entity type known at datagen; predators are blacklisted whatever
     * their size.
     */
    private void addCarryOnBlacklist() {
        var builder = getOrCreateTagBuilder(siblingEntityTag("carryon", "entity_blacklist"));

        // Predators can never be picked up, whatever their size: avp_predator's #avp_predator:predators tag, optional.
        builder.addOptionalTag(siblingEntityTag("avp_predator", "predators"));

        // Carry On never picks up eggs, so avp_alien's own EggCarrying always handles them.
        builder.addTag(AlienEntityTypeTags.OVOMORPHS);

        // Royal cocoons, queens and empresses. Kept only here: a hand-written file at the same resources path would
        // shadow this generated one in the jar.
        for (var cocoon : new String[] { "royal_cocoon", "aberrant_royal_cocoon", "nether_royal_cocoon", "irradiated_royal_cocoon" }) {
            builder.addOptional(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_alien", cocoon));
        }
        builder.addTag(AlienEntityTypeTags.QUEENS);
        builder.addTag(AlienEntityTypeTags.EMPRESSES);

        net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.entrySet()
            .stream()
            .sorted(java.util.Comparator.comparing(entry -> entry.getKey().location().toString()))
            .forEach(entry -> {
                var dimensions = entry.getValue().getDimensions();
                var volume = (double) dimensions.width() * dimensions.width() * dimensions.height();

                if (volume > DRONE_VOLUME) {
                    builder.addOptional(entry.getKey().location());
                }
            });
    }

    private static TagKey<EntityType<?>> siblingEntityTag(String namespace, String path) {
        return TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath(namespace, path));
    }

    @Override
    protected void addTags(HolderLookup.Provider wrapperLookup) {
        addCarryOnBlacklist();
        addAberrantAliens();
        addAcidImmune();
        addCaptureChainBlacklist();
        addPredalienAdolescents();
        addAdolescents();
        addAliens();
        addAnswersXenomorphCriesForHelp();
        addPredalienChestbursters();
        addCarriers();
        addChestbursters();
        addChrysalises();
        addCrushers();
        addDrones();
        addEmpresses();
        addFacehuggers();
        addHarbingers();
        addHatedByXenomorphs();
        addHiveAliens();
        addHiveLayerSpawns();
        addScourgeAliens();
        addRunnerHosts();
        addHosts();
        addIgnoredByXenomorphs();
        addXenomorphThreatTiers();
        addIrradiatedAliens();
        addNetherAliens();
        addNormalAliens();
        addOvomorphs();
        addParasites();
        addPraetorians();
        addPredaliens();
        addProwlers();
        addQueens();
        addRavagers();
        addRazorClaws();
        addRoyalAliens();
        addRoyalXenomorphs();
        addRunners();
        addBursters();
        addSpitters();
        addWarriors();
        addXenomorphs();

        // juvenile_prey lists vanilla mobs only; it must not sit behind any isLoaded() guard.
        addJuvenilePrey();

        // Compatibility
        addCompatibilityTags();

        // Sibling-mod tags are built from strings via siblingEntityTag, never by importing their tag classes: avp_human
        // and avp_predator are modCompileOnly, so an import compiles but throws NoClassDefFoundError at datagen and
        // kills this whole provider, and an isLoaded() guard is always false there. A tag file for an absent mod is
        // harmless.
        addRadiationResistant();
        addSpaceHazardImmunities();
    }

    private void addAberrantAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ABERRANT_ALIENS)
            // The strain tag rolls up into ALIENS, so the cocoon must be here or it misses every alien-wide rule.
            .add(AlienEntityTypes.ABERRANT_ROYAL_COCOON.get())
            .add(
                AlienEntityTypes.ABERRANT_ADOLESCENT.get(),
                AlienEntityTypes.ABERRANT_BOILER.get(),
                AlienEntityTypes.ABERRANT_CARRIER.get(),
                AlienEntityTypes.ABERRANT_CHESTBURSTER.get(),
                AlienEntityTypes.ABERRANT_CHRYSALIS.get(),
                AlienEntityTypes.ABERRANT_CRUSHER.get(),
                AlienEntityTypes.ABERRANT_DRONE.get(),
                AlienEntityTypes.ABERRANT_FACEHUGGER.get(),
                AlienEntityTypes.ABERRANT_HARBINGER.get(),
                AlienEntityTypes.ABERRANT_OVOMORPH.get(),
                AlienEntityTypes.ABERRANT_PRAETORIAN.get(),
                AlienEntityTypes.ABERRANT_PREDALIEN.get(),
                AlienEntityTypes.ABERRANT_PREDALIEN_ADOLESCENT.get(),
                AlienEntityTypes.ABERRANT_PREDALIEN_CHESTBURSTER.get(),
                AlienEntityTypes.ABERRANT_PROWLER.get(),
                AlienEntityTypes.ABERRANT_RAZOR_CLAW.get(),
                AlienEntityTypes.ABERRANT_RAVAGER.get(),
                AlienEntityTypes.ABERRANT_QUEEN.get(),
                AlienEntityTypes.ABERRANT_EMPRESS.get(),
                AlienEntityTypes.ABERRANT_BURSTER.get(),
                AlienEntityTypes.ABERRANT_RUNNER.get(),
                AlienEntityTypes.ABERRANT_SPITTER.get(),
                AlienEntityTypes.ABERRANT_WARRIOR.get(),
                AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_ABERRANT_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH.get()
            );
    }

    private void addAcidImmune() {
        // The ovipositors are not in ALIENS (an egg sack is not a hive member), so they are named here; every acid
        // check in both mods reads this tag.
        getOrCreateTagBuilder(AlienEntityTypeTags.ACID_IMMUNE)
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(AlienEntityTypes.OVIPOSITOR.get(), AlienEntityTypes.EMPRESS_OVIPOSITOR.get());
    }

    private void addAdolescents() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ADOLESCENTS)
            .addTag(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)
            .add(
                AlienEntityTypes.ABERRANT_ADOLESCENT.get(),
                AlienEntityTypes.ADOLESCENT.get(),
                AlienEntityTypes.NETHER_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_NETHER_ADOLESCENT.get()
            );
    }

    private void addAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ALIENS)
            .addTag(AlienEntityTypeTags.IRRADIATED_ALIENS)
            .addTag(AlienEntityTypeTags.ABERRANT_ALIENS)
            .addTag(AlienEntityTypeTags.NORMAL_ALIENS)
            .addTag(AlienEntityTypeTags.NETHER_ALIENS)
            .addTag(AlienEntityTypeTags.ROYAL_ALIENS);
    }

    // Who answers a xenomorph's cry for help. No bursters: they are scourge and a cry is a defence call. Praetorians
    // are in so a developed hive answers with something heavier.
    private void addAnswersXenomorphCriesForHelp() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ANSWERS_XENOMORPH_CRIES_FOR_HELP)
            .addTag(AlienEntityTypeTags.DRONES)
            .addTag(AlienEntityTypeTags.PRAETORIANS)
            .addTag(AlienEntityTypeTags.PROWLERS)
            .addTag(AlienEntityTypeTags.RUNNERS)
            .addTag(AlienEntityTypeTags.SPITTERS)
            .addTag(AlienEntityTypeTags.WARRIORS);
    }

    private void addChestbursters() {
        getOrCreateTagBuilder(AlienEntityTypeTags.CHESTBURSTERS)
            .addTag(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            .add(
                AlienEntityTypes.ABERRANT_CHESTBURSTER.get(),
                AlienEntityTypes.CHESTBURSTER.get(),
                AlienEntityTypes.NETHER_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_NETHER_CHESTBURSTER.get()
            );
    }

    private void addCarriers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.CARRIERS)
            .add(
                AlienEntityTypes.ABERRANT_CARRIER.get(),
                AlienEntityTypes.CARRIER.get(),
                AlienEntityTypes.IRRADIATED_CARRIER.get(),
                AlienEntityTypes.NETHER_CARRIER.get()
            );
    }

    private void addChrysalises() {
        getOrCreateTagBuilder(AlienEntityTypeTags.CHRYSALISES)
            .add(
                AlienEntityTypes.ABERRANT_CHRYSALIS.get(),
                AlienEntityTypes.CHRYSALIS.get(),
                AlienEntityTypes.IRRADIATED_CHRYSALIS.get(),
                AlienEntityTypes.NETHER_CHRYSALIS.get()
            );
    }

    private void addCrushers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.CRUSHERS)
            .add(
                AlienEntityTypes.ABERRANT_CRUSHER.get(),
                AlienEntityTypes.CRUSHER.get(),
                AlienEntityTypes.IRRADIATED_CRUSHER.get(),
                AlienEntityTypes.NETHER_CRUSHER.get()
            );
    }

    private void addDrones() {
        getOrCreateTagBuilder(AlienEntityTypeTags.DRONES)
            .add(
                AlienEntityTypes.ABERRANT_DRONE.get(),
                AlienEntityTypes.DRONE.get(),
                AlienEntityTypes.IRRADIATED_DRONE.get(),
                AlienEntityTypes.NETHER_DRONE.get()
            );
    }

    private void addFacehuggers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.FACEHUGGERS)
            .add(
                AlienEntityTypes.IRRADIATED_FACEHUGGER.get(),
                AlienEntityTypes.ABERRANT_FACEHUGGER.get(),
                AlienEntityTypes.FACEHUGGER.get(),
                AlienEntityTypes.NETHER_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_NETHER_FACEHUGGER.get()
            );
    }

    private void addHarbingers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.HARBINGERS)
            .add(
                AlienEntityTypes.ABERRANT_HARBINGER.get(),
                AlienEntityTypes.HARBINGER.get(),
                AlienEntityTypes.IRRADIATED_HARBINGER.get(),
                AlienEntityTypes.NETHER_HARBINGER.get()
            );
    }

    private void addCaptureChainBlacklist() {
        getOrCreateTagBuilder(AlienEntityTypeTags.CAPTURE_CHAIN_BLACKLIST)
            .add(EntityType.ENDER_DRAGON)
            .add(EntityType.WARDEN)
            .add(EntityType.WITHER);
    }

    private void addHatedByXenomorphs() {
        getOrCreateTagBuilder(AlienEntityTypeTags.HATED_BY_XENOMORPHS)
            .add(EntityType.PLAYER);
    }

    private void addHiveAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.HIVE_ALIENS)
            .addTag(AlienEntityTypeTags.XENOMORPHS);
    }

    private void addHiveLayerSpawns() {
        getOrCreateTagBuilder(AlienEntityTypeTags.SPAWNS_IN_HIVE_WARRIOR_LAYER)
            .addTag(AlienEntityTypeTags.PROWLERS)
            .addTag(AlienEntityTypeTags.SPITTERS)
            .addTag(AlienEntityTypeTags.WARRIORS);

        getOrCreateTagBuilder(AlienEntityTypeTags.SPAWNS_IN_HIVE_DRONE_LAYER)
            .addTag(AlienEntityTypeTags.SPAWNS_IN_HIVE_WARRIOR_LAYER)
            .addTag(AlienEntityTypeTags.ADOLESCENTS)
            .addTag(AlienEntityTypeTags.CHESTBURSTERS)
            .addTag(AlienEntityTypeTags.BURSTERS)
            .addTag(AlienEntityTypeTags.DRONES)
            .addTag(AlienEntityTypeTags.RUNNERS)
            .addTag(AlienEntityTypeTags.OVOMORPHS);

        getOrCreateTagBuilder(AlienEntityTypeTags.SPAWNS_IN_HIVE_PRAETORIAN_LAYER)
            .addTag(AlienEntityTypeTags.SPAWNS_IN_HIVE_DRONE_LAYER)
            .addTag(AlienEntityTypeTags.CRUSHERS)
            .addTag(AlienEntityTypeTags.PRAETORIANS)
            .addTag(AlienEntityTypeTags.PREDALIENS);

        getOrCreateTagBuilder(AlienEntityTypeTags.SPAWNS_IN_HIVE_QUEEN_LAYER)
            .addTag(AlienEntityTypeTags.SPAWNS_IN_HIVE_PRAETORIAN_LAYER)
            .addTag(AlienEntityTypeTags.QUEENS);
    }

    private void addHosts() {
        getOrCreateTagBuilder(AlienEntityTypeTags.HOSTS)
            .addTag(AlienEntityTypeTags.RUNNER_HOSTS)
            .addOptionalTag(EntityTypeTags.ILLAGER)
            .add(
                EntityType.LLAMA,
                EntityType.PIGLIN,
                EntityType.PIGLIN_BRUTE,
                EntityType.PLAYER,
                EntityType.TRADER_LLAMA,
                EntityType.VILLAGER,
                EntityType.WANDERING_TRADER,
                EntityType.WITCH
            )
            // Cross-mod hosts built in, so no datapacks are needed. addOptional: an unresolved id is dropped at load,
            // never a validation failure.
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "citizen"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "visitor"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "mercenary"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "barbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "archerbarbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "chiefbarbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "pirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "archerpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "chiefpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "drownedpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "drownedarcherpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "drownedchiefpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "mummy"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "archermummy"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "pharao"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "amazon"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "amazonspearman"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "amazonchief"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "shieldmaiden"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "norsemenarcher"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "norsemenchief"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campbarbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "camparcherbarbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campchiefbarbarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "camppirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "camparcherpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campchiefpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campdrownedpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campdrownedarcherpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campdrownedchiefpirate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campmummy"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "camparchermummy"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "camppharao"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campamazon"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campamazonspearman"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campamazonchief"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campshieldmaiden"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campnorsemenarcher"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("minecolonies", "campnorsemenchief"))
            // Stellaris.
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "alien"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "pygro"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "pygro_brute"))
            // Ad Astra (from the community avp_ad_astra datapack).
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "lunarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "lunarian_wandering_trader"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "corrupted_lunarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "pygro"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "pygro_brute"))
            // Villagers Reborn (mod id slimpatch), from the community avp_villagers_reborn_hosts datapack. Its types
            // extend vanilla villager/illager classes but are not in #minecraft:illager, so each is named.
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "evoker"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "female_villager"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "human_trader"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "male_villager"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "pillager"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "vindicator"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "wandering_trader"));
    }

    private void addIgnoredByXenomorphs() {
        getOrCreateTagBuilder(AlienEntityTypeTags.IGNORED_BY_XENOMORPHS)
            .add(
                EntityType.ALLAY,
                EntityType.AXOLOTL,
                EntityType.BAT,
                EntityType.BEE,
                EntityType.COD,
                EntityType.CREEPER,
                EntityType.GLOW_SQUID,
                EntityType.PUFFERFISH,
                EntityType.SALMON,
                EntityType.SQUID,
                EntityType.TADPOLE,
                EntityType.TROPICAL_FISH,
                EntityType.VEX
            );
    }

    private void addXenomorphThreatTiers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.XENOMORPH_THREAT_1_PASSIVE)
            .addTag(AlienEntityTypeTags.HOSTS)
            .add(
                EntityType.CAMEL,
                EntityType.CAT,
                EntityType.CHICKEN,
                EntityType.COW,
                EntityType.DONKEY,
                EntityType.FOX,
                EntityType.GOAT,
                EntityType.HORSE,
                EntityType.MOOSHROOM,
                EntityType.MULE,
                EntityType.OCELOT,
                EntityType.PANDA,
                EntityType.PARROT,
                EntityType.PIG,
                EntityType.POLAR_BEAR,
                EntityType.RABBIT,
                EntityType.SHEEP,
                EntityType.SNIFFER,
                EntityType.STRIDER,
                EntityType.TURTLE
            );

        getOrCreateTagBuilder(AlienEntityTypeTags.XENOMORPH_THREAT_2_LOW_DANGER)
            .add(
                EntityType.BLAZE,
                EntityType.BOGGED,
                EntityType.BREEZE,
                EntityType.CAVE_SPIDER,
                EntityType.DROWNED,
                EntityType.ELDER_GUARDIAN,
                EntityType.ENDERMAN,
                EntityType.ENDERMITE,
                EntityType.EVOKER,
                EntityType.GHAST,
                EntityType.GIANT,
                EntityType.GUARDIAN,
                EntityType.HOGLIN,
                EntityType.HUSK,
                EntityType.ILLUSIONER,
                EntityType.IRON_GOLEM,
                EntityType.MAGMA_CUBE,
                EntityType.PHANTOM,
                EntityType.PIGLIN,
                EntityType.PIGLIN_BRUTE,
                EntityType.PILLAGER,
                EntityType.RAVAGER,
                EntityType.SHULKER,
                EntityType.SILVERFISH,
                EntityType.SKELETON,
                EntityType.SLIME,
                EntityType.SPIDER,
                EntityType.STRAY,
                EntityType.VINDICATOR,
                EntityType.WARDEN,
                EntityType.WITCH,
                EntityType.WITHER_SKELETON,
                EntityType.WOLF,
                EntityType.ZOGLIN,
                EntityType.ZOMBIE,
                EntityType.ZOMBIE_VILLAGER,
                EntityType.ZOMBIFIED_PIGLIN
            )
            // Villagers Reborn illagers and zombie villager, mirroring the vanilla types above.
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "pillager"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "vindicator"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "evoker"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("slimpatch", "human_zombie_villager"));

        getOrCreateTagBuilder(AlienEntityTypeTags.XENOMORPH_THREAT_3_HIGH_DANGER)
            .add(EntityType.PLAYER)
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "marine"))
            // A turret is not a monster and was in no tier, so it fell to the low-danger catch-all and was only
            // answered after it opened fire.
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "sentry_turret"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "predator"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "yautja"))
            .addOptionalTag(ResourceLocation.fromNamespaceAndPath("avp_predator", "predators"))
            // Gigeresque: a rival strain. gigeresque:gigeresquealiens is a tag of tags covering every alien they ship
            // and anything added later. A string id with addOptionalTag, never a GigTags constant (modCompileOnly; see
            // siblingEntityTag).
            .addOptionalTag(ResourceLocation.fromNamespaceAndPath("gigeresque", "gigeresquealiens"))
            // Not in gigeresquealiens, added deliberately: spore pods are the neomorph line's breeding stock, so the
            // hive clears them like a rival's eggs.
            .addOptional(ResourceLocation.fromNamespaceAndPath("gigeresque", "neomorph_spore_pods"))
            // Ovomorphosis: a rival strain, so the top threat tier, all five types including juveniles (a rival's eggs
            // and huggers are enemy hive members). The tier only lifts the threat gate; canContinueTargeting still
            // applies. addOptional throughout, as the mod is not a dependency.
            .addOptional(ResourceLocation.fromNamespaceAndPath("ovomorphosis", "xenomorph"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ovomorphosis", "runner"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ovomorphosis", "chestburster"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ovomorphosis", "facehugger"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ovomorphosis", "ovomorph"))
            // Ad Astra (from the community avp_ad_astra datapack).
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "star_crawler"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "zombified_mogler"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "zombified_pygro"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "corrupted_lunarian"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "pygro"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "pygro_brute"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "martian_raptor"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "mogler"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "glacian_ram"));
    }

    private void addIrradiatedAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.IRRADIATED_ALIENS)
            .add(
                // IRRADIATED_ALIENS rolls up into ALIENS, so the cocoon must be here or it misses every alien-wide
                // rule.
                AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get(),
                AlienEntityTypes.IRRADIATED_SPITTER.get(),
                AlienEntityTypes.IRRADIATED_FACEHUGGER.get(),
                AlienEntityTypes.IRRADIATED_OVOMORPH.get(),
                AlienEntityTypes.IRRADIATED_CARRIER.get(),
                AlienEntityTypes.IRRADIATED_CHRYSALIS.get(),
                AlienEntityTypes.IRRADIATED_CRUSHER.get(),
                AlienEntityTypes.IRRADIATED_DRONE.get(),
                AlienEntityTypes.IRRADIATED_PRAETORIAN.get(),
                AlienEntityTypes.IRRADIATED_PREDALIEN.get(),
                AlienEntityTypes.IRRADIATED_PROWLER.get(),
                AlienEntityTypes.IRRADIATED_HARBINGER.get(),
                AlienEntityTypes.IRRADIATED_RAZOR_CLAW.get(),
                AlienEntityTypes.IRRADIATED_RAVAGER.get(),
                AlienEntityTypes.IRRADIATED_QUEEN.get(),
                AlienEntityTypes.IRRADIATED_EMPRESS.get(),
                AlienEntityTypes.IRRADIATED_BURSTER.get(),
                AlienEntityTypes.IRRADIATED_RUNNER.get(),
                AlienEntityTypes.IRRADIATED_WARRIOR.get()
            );
    }

    private void addNetherAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.NETHER_ALIENS)
            // This tag also gates nether-resin spawn validity, as well as fire immunity.
            .add(AlienEntityTypes.NETHER_ROYAL_COCOON.get())
            .add(
                AlienEntityTypes.NETHER_ADOLESCENT.get(),
                AlienEntityTypes.NETHER_BOILER.get(),
                AlienEntityTypes.NETHER_CARRIER.get(),
                AlienEntityTypes.NETHER_CHESTBURSTER.get(),
                AlienEntityTypes.NETHER_CHRYSALIS.get(),
                AlienEntityTypes.NETHER_CRUSHER.get(),
                AlienEntityTypes.NETHER_DRONE.get(),
                AlienEntityTypes.NETHER_FACEHUGGER.get(),
                AlienEntityTypes.NETHER_HARBINGER.get(),
                AlienEntityTypes.NETHER_OVOMORPH.get(),
                AlienEntityTypes.NETHER_PRAETORIAN.get(),
                AlienEntityTypes.NETHER_PREDALIEN.get(),
                AlienEntityTypes.NETHER_PREDALIEN_ADOLESCENT.get(),
                AlienEntityTypes.NETHER_PREDALIEN_CHESTBURSTER.get(),
                AlienEntityTypes.NETHER_PROWLER.get(),
                AlienEntityTypes.NETHER_RAZOR_CLAW.get(),
                AlienEntityTypes.NETHER_RAVAGER.get(),
                AlienEntityTypes.NETHER_QUEEN.get(),
                AlienEntityTypes.NETHER_EMPRESS.get(),
                AlienEntityTypes.NETHER_BURSTER.get(),
                AlienEntityTypes.NETHER_RUNNER.get(),
                AlienEntityTypes.NETHER_SPITTER.get(),
                AlienEntityTypes.NETHER_WARRIOR.get(),
                AlienEntityTypes.ROYAL_NETHER_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_NETHER_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_NETHER_OVOMORPH.get(),
                AlienEntityTypes.ROYAL_NETHER_FACEHUGGER.get()
            );
    }

    private void addNormalAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.NORMAL_ALIENS)
            // See addAberrantAliens: the plain royal cocoon belongs in its strain tag the same way.
            .add(AlienEntityTypes.ROYAL_COCOON.get())
            .add(
                AlienEntityTypes.ADOLESCENT.get(),
                AlienEntityTypes.BOILER.get(),
                AlienEntityTypes.CARRIER.get(),
                AlienEntityTypes.CHESTBURSTER.get(),
                AlienEntityTypes.CHRYSALIS.get(),
                AlienEntityTypes.CRUSHER.get(),
                AlienEntityTypes.DRONE.get(),
                AlienEntityTypes.FACEHUGGER.get(),
                AlienEntityTypes.HARBINGER.get(),
                AlienEntityTypes.OVOMORPH.get(),
                AlienEntityTypes.PRAETORIAN.get(),
                AlienEntityTypes.PREDALIEN.get(),
                AlienEntityTypes.PREDALIEN_ADOLESCENT.get(),
                AlienEntityTypes.PREDALIEN_CHESTBURSTER.get(),
                AlienEntityTypes.PROWLER.get(),
                AlienEntityTypes.RAZOR_CLAW.get(),
                AlienEntityTypes.RAVAGER.get(),
                AlienEntityTypes.QUEEN.get(),
                AlienEntityTypes.EMPRESS.get(),
                AlienEntityTypes.ROYAL_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_OVOMORPH.get(),
                AlienEntityTypes.BURSTER.get(),
                AlienEntityTypes.RUNNER.get(),
                AlienEntityTypes.SPITTER.get(),
                AlienEntityTypes.WARRIOR.get()
            );
    }

    private void addOvomorphs() {
        getOrCreateTagBuilder(AlienEntityTypeTags.OVOMORPHS)
            .add(
                AlienEntityTypes.IRRADIATED_OVOMORPH.get(),
                AlienEntityTypes.ABERRANT_OVOMORPH.get(),
                AlienEntityTypes.NETHER_OVOMORPH.get(),
                AlienEntityTypes.OVOMORPH.get(),
                AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH.get(),
                AlienEntityTypes.ROYAL_NETHER_OVOMORPH.get(),
                AlienEntityTypes.ROYAL_OVOMORPH.get()
            );
    }

    private void addParasites() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PARASITES)
            .addTag(AlienEntityTypeTags.FACEHUGGERS);
    }

    private void addPraetorians() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PRAETORIANS)
            .add(
                AlienEntityTypes.ABERRANT_PRAETORIAN.get(),
                AlienEntityTypes.IRRADIATED_PRAETORIAN.get(),
                AlienEntityTypes.NETHER_PRAETORIAN.get(),
                AlienEntityTypes.PRAETORIAN.get()
            );
    }

    private void addPredalienAdolescents() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)
            .add(
                AlienEntityTypes.ABERRANT_PREDALIEN_ADOLESCENT.get(),
                AlienEntityTypes.NETHER_PREDALIEN_ADOLESCENT.get(),
                AlienEntityTypes.PREDALIEN_ADOLESCENT.get()
            );
    }

    private void addPredalienChestbursters() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            .add(
                AlienEntityTypes.ABERRANT_PREDALIEN_CHESTBURSTER.get(),
                AlienEntityTypes.NETHER_PREDALIEN_CHESTBURSTER.get(),
                AlienEntityTypes.PREDALIEN_CHESTBURSTER.get()
            );
    }

    private void addPredaliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PREDALIENS)
            .add(
                AlienEntityTypes.ABERRANT_PREDALIEN.get(),
                AlienEntityTypes.IRRADIATED_PREDALIEN.get(),
                AlienEntityTypes.NETHER_PREDALIEN.get(),
                AlienEntityTypes.PREDALIEN.get()
            );
    }

    private void addProwlers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.PROWLERS)
            .add(
                AlienEntityTypes.ABERRANT_PROWLER.get(),
                AlienEntityTypes.IRRADIATED_PROWLER.get(),
                AlienEntityTypes.NETHER_PROWLER.get(),
                AlienEntityTypes.PROWLER.get()
            );
    }

    private void addQueens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.QUEENS)
            .addTag(AlienEntityTypeTags.EMPRESSES)
            .add(
                AlienEntityTypes.ABERRANT_QUEEN.get(),
                AlienEntityTypes.IRRADIATED_QUEEN.get(),
                AlienEntityTypes.NETHER_QUEEN.get(),
                AlienEntityTypes.QUEEN.get()
            );
    }

    private void addEmpresses() {
        getOrCreateTagBuilder(AlienEntityTypeTags.EMPRESSES)
            .add(
                AlienEntityTypes.ABERRANT_EMPRESS.get(),
                AlienEntityTypes.IRRADIATED_EMPRESS.get(),
                AlienEntityTypes.NETHER_EMPRESS.get(),
                AlienEntityTypes.EMPRESS.get()
            );
    }

    private void addRavagers() {
        getOrCreateTagBuilder(AlienEntityTypeTags.RAVAGERS)
            .add(
                AlienEntityTypes.ABERRANT_RAVAGER.get(),
                AlienEntityTypes.IRRADIATED_RAVAGER.get(),
                AlienEntityTypes.NETHER_RAVAGER.get(),
                AlienEntityTypes.RAVAGER.get()
            );
    }

    private void addRazorClaws() {
        getOrCreateTagBuilder(AlienEntityTypeTags.RAZOR_CLAWS)
            .add(
                AlienEntityTypes.ABERRANT_RAZOR_CLAW.get(),
                AlienEntityTypes.IRRADIATED_RAZOR_CLAW.get(),
                AlienEntityTypes.NETHER_RAZOR_CLAW.get(),
                AlienEntityTypes.RAZOR_CLAW.get()
            );
    }

    private void addRoyalAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ROYAL_ALIENS)
            .addTag(AlienEntityTypeTags.ROYAL_XENOMORPHS)
            .addTag(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)
            .addTag(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            .add(
                AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_ABERRANT_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH.get(),
                AlienEntityTypes.ROYAL_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_NETHER_ADOLESCENT.get(),
                AlienEntityTypes.ROYAL_NETHER_CHESTBURSTER.get(),
                AlienEntityTypes.ROYAL_NETHER_FACEHUGGER.get(),
                AlienEntityTypes.ROYAL_NETHER_OVOMORPH.get(),
                AlienEntityTypes.ROYAL_OVOMORPH.get()
            );
    }

    private void addRoyalXenomorphs() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ROYAL_XENOMORPHS)
            .addTag(AlienEntityTypeTags.PRAETORIANS)
            .addTag(AlienEntityTypeTags.PREDALIENS)
            .addTag(AlienEntityTypeTags.QUEENS);
    }

    private void addScourgeAliens() {
        getOrCreateTagBuilder(AlienEntityTypeTags.SCOURGE_ALIENS)
            .addTag(AlienEntityTypeTags.BURSTERS)
            .addTag(AlienEntityTypeTags.CARRIERS)
            .addTag(AlienEntityTypeTags.CHRYSALISES)
            .addTag(AlienEntityTypeTags.HARBINGERS)
            .addTag(AlienEntityTypeTags.RAVAGERS)
            .addTag(AlienEntityTypeTags.RAZOR_CLAWS);
    }

    private void addBursters() {
        getOrCreateTagBuilder(AlienEntityTypeTags.BURSTERS)
            .add(
                AlienEntityTypes.ABERRANT_BURSTER.get(),
                AlienEntityTypes.IRRADIATED_BURSTER.get(),
                AlienEntityTypes.NETHER_BURSTER.get(),
                AlienEntityTypes.BURSTER.get()
            );
    }

    private void addRunnerHosts() {
        // Llamas are deliberately excluded here.
        getOrCreateTagBuilder(AlienEntityTypeTags.RUNNER_HOSTS)
            .add(
                EntityType.CAMEL,
                EntityType.COW,
                // Hoglins: the Nether's only breeding fleshy megafauna, giving nether hives a sustainable food chain.
                // Zoglins are undead and stay off the menu.
                EntityType.HOGLIN,
                EntityType.DONKEY,
                EntityType.FOX,
                EntityType.GOAT,
                EntityType.HORSE,
                EntityType.MOOSHROOM,
                EntityType.MULE,
                EntityType.PANDA,
                EntityType.PIG,
                EntityType.POLAR_BEAR,
                EntityType.RAVAGER,
                EntityType.SHEEP,
                EntityType.SNIFFER,
                EntityType.WOLF
            )
            // The marine dog is its own entity type, not a wolf variant, so it must be named; untagged mobs are
            // invisible to facehuggers. Runner hosts, not hosts: a quadruped bursts a runner.
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_human", "marine_dog"))
            // Cross-mod runner hosts: four-legged fauna, addOptional.
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "alligator"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "bear"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "boar"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "deer"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "elephant"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "giraffe"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "hippo"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "lion"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "rhino"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "tortoise"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "zebra"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "black_bear"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "capybara"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "komodo_dragon"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "tiger"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("naturalist", "mammoth"))
            // Stellaris.
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "martian_raptor"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("stellaris", "mogler"))
            // Ad Astra (from the community avp_ad_astra datapack).
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "martian_raptor"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "mogler"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("ad_astra", "glacian_ram"));
    }

    private void addRunners() {
        getOrCreateTagBuilder(AlienEntityTypeTags.RUNNERS)
            .add(
                AlienEntityTypes.ABERRANT_RUNNER.get(),
                AlienEntityTypes.IRRADIATED_RUNNER.get(),
                AlienEntityTypes.NETHER_RUNNER.get(),
                AlienEntityTypes.RUNNER.get()
            );
    }

    private void addSpitters() {
        getOrCreateTagBuilder(AlienEntityTypeTags.SPITTERS)
            .add(
                AlienEntityTypes.IRRADIATED_SPITTER.get(),
                AlienEntityTypes.ABERRANT_SPITTER.get(),
                AlienEntityTypes.NETHER_SPITTER.get(),
                AlienEntityTypes.SPITTER.get()
            );
    }

    private void addWarriors() {
        getOrCreateTagBuilder(AlienEntityTypeTags.WARRIORS)
            .add(
                AlienEntityTypes.ABERRANT_WARRIOR.get(),
                AlienEntityTypes.IRRADIATED_WARRIOR.get(),
                AlienEntityTypes.NETHER_WARRIOR.get(),
                AlienEntityTypes.WARRIOR.get()
            );
    }

    private void addXenomorphs() {
        getOrCreateTagBuilder(AlienEntityTypeTags.XENOMORPHS)
            .addTag(AlienEntityTypeTags.BURSTERS)
            .addTag(AlienEntityTypeTags.CARRIERS)
            .addTag(AlienEntityTypeTags.CHRYSALISES)
            .addTag(AlienEntityTypeTags.CRUSHERS)
            .addTag(AlienEntityTypeTags.DRONES)
            .addTag(AlienEntityTypeTags.HARBINGERS)
            .addTag(AlienEntityTypeTags.PRAETORIANS)
            .addTag(AlienEntityTypeTags.PREDALIENS)
            .addTag(AlienEntityTypeTags.PROWLERS)
            .addTag(AlienEntityTypeTags.QUEENS)
            .addTag(AlienEntityTypeTags.RAVAGERS)
            .addTag(AlienEntityTypeTags.RAZOR_CLAWS)
            .addTag(AlienEntityTypeTags.RUNNERS)
            .addTag(AlienEntityTypeTags.SPITTERS)
            .addTag(AlienEntityTypeTags.WARRIORS);
    }

    private void addCompatibilityTags() {
        getOrCreateTagBuilder(AlienEntityTypeTags.ACID_IMMUNE)
            .addOptionalTag(GigTags.ACID_RESISTANT_ENTITY);

        // The ovipositors with the aliens here too (see addAcidImmune): acid-proof, never mutated by black goo, never a
        // host.
        getOrCreateTagBuilder(GigTags.ACID_RESISTANT_ENTITY)
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(AlienEntityTypes.OVIPOSITOR.get(), AlienEntityTypes.EMPRESS_OVIPOSITOR.get());

        getOrCreateTagBuilder(GigTags.DNAIMMUNE)
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(AlienEntityTypes.OVIPOSITOR.get(), AlienEntityTypes.EMPRESS_OVIPOSITOR.get());

        getOrCreateTagBuilder(GigTags.FACEHUGGER_BLACKLIST)
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(AlienEntityTypes.OVIPOSITOR.get(), AlienEntityTypes.EMPRESS_OVIPOSITOR.get());

        // AVP: Predator's electromagnetic vision. The species carries no body heat, so this is the only way a predator
        // sees them; declared here because the strain tags live on this side.
        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "em_visible"))
            .addTag(AlienEntityTypeTags.ALIENS);

        // AVP: Predator's capture net and escape tiers. Queens (which include empresses), harbingers, ovipositors and
        // royal cocoons are net immune, by tag so new strains are covered; ovipositors and cocoons are plain Mobs,
        // listed by hand. Escape chances by tier: none = captured on contact, medium 5%, medium_large 10%, large 15%.
        // Untagged mobs fall back to bounding-box size in avp_predator.
        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "net_escape_none"))
            .addTag(AlienEntityTypeTags.OVOMORPHS)
            .addTag(AlienEntityTypeTags.FACEHUGGERS)
            .addTag(AlienEntityTypeTags.PARASITES)
            .addTag(AlienEntityTypeTags.CHESTBURSTERS)
            .addTag(AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS);

        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "net_escape_medium"))
            .addTag(AlienEntityTypeTags.ADOLESCENTS)
            .addTag(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS);

        // Medium-large creatures like drones and warriors: 10%.
        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "net_escape_medium_large"))
            .addTag(AlienEntityTypeTags.DRONES)
            .addTag(AlienEntityTypeTags.WARRIORS)
            .addTag(AlienEntityTypeTags.RUNNERS)
            .addTag(AlienEntityTypeTags.PROWLERS)
            .addTag(AlienEntityTypeTags.SPITTERS)
            .addTag(AlienEntityTypeTags.RAZOR_CLAWS)
            .addTag(AlienEntityTypeTags.CARRIERS);

        // Large creatures like praetorians and ravagers: 15%.
        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "net_escape_large"))
            .addTag(AlienEntityTypeTags.PRAETORIANS)
            .addTag(AlienEntityTypeTags.CRUSHERS)
            .addTag(AlienEntityTypeTags.RAVAGERS)
            .addTag(AlienEntityTypeTags.PREDALIENS)
            .addTag(AlienEntityTypeTags.CHRYSALISES);

        getOrCreateTagBuilder(siblingEntityTag("avp_predator", "net_immune"))
            .addTag(AlienEntityTypeTags.HARBINGERS)
            .addTag(AlienEntityTypeTags.QUEENS)
            .add(
                AlienEntityTypes.OVIPOSITOR.get(),
                AlienEntityTypes.EMPRESS_OVIPOSITOR.get(),
                AlienEntityTypes.ROYAL_COCOON.get(),
                AlienEntityTypes.ABERRANT_ROYAL_COCOON.get(),
                AlienEntityTypes.NETHER_ROYAL_COCOON.get(),
                AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()
            );

        // Nothing in the species breathes. ALIENS covers every Alien; the ovipositors and royal cocoons are plain Mobs,
        // so they are listed by hand. Acid and acid spit are not living entities and need no entry.
        getOrCreateTagBuilder(StellarisEntityTypeTags.NO_OXYGEN_NEEDED)
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(
                AlienEntityTypes.OVIPOSITOR.get(),
                AlienEntityTypes.EMPRESS_OVIPOSITOR.get(),
                AlienEntityTypes.ROYAL_COCOON.get(),
                AlienEntityTypes.ABERRANT_ROYAL_COCOON.get(),
                AlienEntityTypes.NETHER_ROYAL_COCOON.get(),
                // A new cocoon strain must be added here too, or it suffocates in its shell.
                AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()
            );
    }

    /**
     * The juvenile menu: chickens, cats, axolotls and the like, with a fox as the size ceiling. Baby animals are not
     * listed: {@code JuvenilePrey} handles them as a rule. An explicit list, since vanilla has no "small passive" tag.
     */
    private void addJuvenilePrey() {
        getOrCreateTagBuilder(AlienEntityTypeTags.JUVENILE_PREY)
            .add(
                EntityType.AXOLOTL,
                EntityType.BAT,
                EntityType.CAT,
                EntityType.CHICKEN,
                EntityType.COD,
                EntityType.FOX,
                EntityType.FROG,
                EntityType.OCELOT,
                EntityType.PARROT,
                EntityType.RABBIT,
                EntityType.SALMON,
                EntityType.TROPICAL_FISH
            );
    }

    private void addRadiationResistant() {
        // Every strain but aberrant is radiation-resistant (aberrants are the weak line and die to radiation instead of
        // converting). The three strain tags hold exactly the non-aberrant aliens; don't rewrite this as ALIENS plus
        // exceptions, since caste tags span every strain.
        getOrCreateTagBuilder(siblingEntityTag("avp_human", "radiation_resistant"))
            .addTag(AlienEntityTypeTags.NORMAL_ALIENS)
            .addTag(AlienEntityTypeTags.NETHER_ALIENS)
            .addTag(AlienEntityTypeTags.IRRADIATED_ALIENS);
        // No ovipositor line: one entity type spans every strain, so Ovipositor.isInvulnerableTo answers from the
        // royal's variant. Each cocoon is covered by its strain tag.
    }

    /**
     * The space mods' own hazard tags: every strain lives without air, every strain but aberrant ignores radiation, and
     * only nether and irradiated stand extreme heat. Tag names were read from the Stellaris and Ad Astra jars. Not
     * {@code ad_astra:can_survive_in_space}, which grants oxygen, heat and cold at once; cold and acid rain get their
     * own sets below. Raw ids via {@link #siblingEntityTag}, as neither mod is on the datagen classpath.
     */
    private void addSpaceHazardImmunities() {
        getOrCreateTagBuilder(siblingEntityTag("stellaris", "radiations_invulnerable"))
            .addTag(AlienEntityTypeTags.NORMAL_ALIENS)
            .addTag(AlienEntityTypeTags.NETHER_ALIENS)
            .addTag(AlienEntityTypeTags.IRRADIATED_ALIENS);

        // Mirrors the Stellaris no-oxygen set exactly, ovipositors and cocoons included.
        getOrCreateTagBuilder(siblingEntityTag("ad_astra", "lives_without_oxygen"))
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(
                AlienEntityTypes.OVIPOSITOR.get(),
                AlienEntityTypes.EMPRESS_OVIPOSITOR.get(),
                AlienEntityTypes.ROYAL_COCOON.get(),
                AlienEntityTypes.ABERRANT_ROYAL_COCOON.get(),
                AlienEntityTypes.NETHER_ROYAL_COCOON.get(),
                AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()
            );

        getOrCreateTagBuilder(siblingEntityTag("ad_astra", "can_survive_extreme_heat"))
            .addTag(AlienEntityTypeTags.NETHER_ALIENS)
            .addTag(AlienEntityTypeTags.IRRADIATED_ALIENS);
        // Ovipositors need no heat tag: Ovipositor.fireImmune mirrors its royal, and Ad Astra's heat is vanilla fire.

        // Irradiated, normal and aberrant are immune to cold; nether takes it. Ad Astra's cold is vanilla freeze, and
        // StrainHazardImmunity refuses freeze for every strain but nether, covering the ovipositors.
        getOrCreateTagBuilder(siblingEntityTag("ad_astra", "can_survive_extreme_cold"))
            .addTag(AlienEntityTypeTags.NORMAL_ALIENS)
            .addTag(AlienEntityTypeTags.IRRADIATED_ALIENS)
            .addTag(AlienEntityTypeTags.ABERRANT_ALIENS);

        // All strains are immune to acid rain: same set as the no-oxygen tag.
        getOrCreateTagBuilder(siblingEntityTag("ad_astra", "can_survive_in_acid_rain"))
            .addTag(AlienEntityTypeTags.ALIENS)
            .add(
                AlienEntityTypes.OVIPOSITOR.get(),
                AlienEntityTypes.EMPRESS_OVIPOSITOR.get(),
                AlienEntityTypes.ROYAL_COCOON.get(),
                AlienEntityTypes.ABERRANT_ROYAL_COCOON.get(),
                AlienEntityTypes.NETHER_ROYAL_COCOON.get(),
                AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()
            );
    }
}
