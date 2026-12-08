package com.alien.fabric.data.lang.en_us.provider;

import net.fabricmc.fabric.api.datagen.v1.provider.FabricLanguageProvider;

import java.util.function.Consumer;

public class EnUsConfigProvider {

    public static final Consumer<FabricLanguageProvider.TranslationBuilder> CONSUMER = builder -> {
        // Screen titles: never drawn, but the narrator reads them.
        builder.add("screen.avp_alien.field_manual", "Field Manual");
        builder.add("screen.avp_alien.hive_config", "Hive Settings");
    };
}
