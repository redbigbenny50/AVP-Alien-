package com.alien.fabric.data.lang.en_us.provider;

import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricLanguageProvider;

import java.util.function.Consumer;

public class EnUsEntityTypeTagProvider {

    public static final Consumer<FabricLanguageProvider.TranslationBuilder> CONSUMER = builder -> {
        builder.add(AlienEntityTypeTags.ABERRANT_ALIENS, "Aberrant Aliens");
        builder.add(AlienEntityTypeTags.ACID_IMMUNE, "Acid Immune");
        builder.add(AlienEntityTypeTags.ALIENS, "Aliens");
        builder.add(AlienEntityTypeTags.CHESTBURSTERS, "Chestbursters");
        builder.add(AlienEntityTypeTags.CARRIERS, "Carriers");
        builder.add(AlienEntityTypeTags.CHRYSALISES, "Chrysalises");
        builder.add(AlienEntityTypeTags.DRONES, "Drones");
        builder.add(AlienEntityTypeTags.EMPRESSES, "Empresses");
        builder.add(AlienEntityTypeTags.FACEHUGGERS, "Facehuggers");
        builder.add(AlienEntityTypeTags.HARBINGERS, "Harbingers");
        builder.add(AlienEntityTypeTags.HATED_BY_XENOMORPHS, "Hated By Xenomorphs");
        builder.add(AlienEntityTypeTags.HOSTS, "Hosts");
        builder.add(AlienEntityTypeTags.IRRADIATED_ALIENS, "Irradiated Aliens");
        builder.add(AlienEntityTypeTags.NETHER_ALIENS, "Nether Aliens");
        builder.add(AlienEntityTypeTags.NORMAL_ALIENS, "Aliens");
        builder.add(AlienEntityTypeTags.OVOMORPHS, "Ovomorphs");
        builder.add(AlienEntityTypeTags.PARASITES, "Parasites");
        builder.add(AlienEntityTypeTags.PRAETORIANS, "Praetorians");
        builder.add(AlienEntityTypeTags.PREDALIENS, "Predaliens");
        builder.add(AlienEntityTypeTags.QUEENS, "Queens");
        builder.add(AlienEntityTypeTags.RAVAGERS, "Ravagers");
        builder.add(AlienEntityTypeTags.RAZOR_CLAWS, "Razor Claws");
        builder.add(AlienEntityTypeTags.SCOURGE_ALIENS, "Scourge Aliens");
        builder.add(AlienEntityTypeTags.ROYAL_ALIENS, "Royal Aliens");
        builder.add(AlienEntityTypeTags.ROYAL_XENOMORPHS, "Royal Xenomorphs");
        builder.add(AlienEntityTypeTags.WARRIORS, "Warriors");
        builder.add(AlienEntityTypeTags.XENOMORPHS, "Xenomorphs");
    };
}
