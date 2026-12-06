package com.alien.fabric.data.lang.en_us.provider;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.block.AlienFacades;
import com.blib.api.common.block.v1.facade.FacadeShape;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricLanguageProvider;

import java.util.Map;
import java.util.function.Consumer;

/** Names, the facade-source tag and the recipe-viewer information page for the resin facades. */
public final class EnUsFacadeProvider {

    private static final Map<FacadeShape, String> SHAPES = Map.ofEntries(
        Map.entry(FacadeShape.BLOCK, ""),
        Map.entry(FacadeShape.SLAB, " Slab"),
        Map.entry(FacadeShape.STAIRS, " Stairs"),
        Map.entry(FacadeShape.SLOPE, " Slope"),
        Map.entry(FacadeShape.HALF_SLOPE, " Half Slope"),
        Map.entry(FacadeShape.OUTSIDE_CORNER, " Outside Corner"),
        Map.entry(FacadeShape.HALF_OUTSIDE_CORNER, " Half Outside Corner"),
        Map.entry(FacadeShape.INSIDE_CORNER, " Inside Corner"),
        Map.entry(FacadeShape.HALF_INSIDE_CORNER, " Half Inside Corner"),
        Map.entry(FacadeShape.TRIANGLE, " Triangle"),
        Map.entry(FacadeShape.SLAB_TRIANGLE, " Slab Triangle"),
        Map.entry(FacadeShape.VERTICAL_SLAB, " Vertical Slab"),
        Map.entry(FacadeShape.VERTICAL_OUTSIDE_CORNER, " Vertical Outside Corner"),
        Map.entry(FacadeShape.VERTICAL_INSIDE_CORNER, " Vertical Inside Corner")
    );

    private static final Map<AlienVariant, String> STRAINS = Map.of(
        AlienVariant.NORMAL,
        "Normal ",
        AlienVariant.NETHER,
        "Nether ",
        AlienVariant.ABERRANT,
        "Aberrant ",
        AlienVariant.IRRADIATED,
        "Irradiated "
    );

    public static final Consumer<FabricLanguageProvider.TranslationBuilder> CONSUMER = builder -> {
        AlienFacades.neutralBlocks().forEach((shape, block) -> builder.add(block.get(), "Resin Facade" + SHAPES.get(shape)));

        for (var variant : AlienVariant.VALUES) {
            AlienFacades.strainBlocks(variant)
                .forEach((shape, block) -> builder.add(block.get(), STRAINS.get(variant) + "Resin Facade" + SHAPES.get(shape)));
        }

        builder.add(AlienFacades.FACADE_SOURCES, "Resin Facade Sources");

        builder.add("info.avp_alien.resin_facades.title", "Resin Facades");
        builder.add(
            "info.avp_alien.resin_facades.cutting",
            "Cut any full resin block into 4 Resin Facades in a stonecutter. Cut a Resin Facade again for the shapes: 2 of each half-height shape or vertical piece, or 1 of each other full-height shape."
        );
        builder.add(
            "info.avp_alien.resin_facades.shapes",
            "14 shapes (including the vertical slab and its outside and inside corners), placed like the plastic facades: the tall side faces away from you, corners go on the side you click, clicking an underside places one upside down, a full slope placed where walls meet on two sides turns sideways into that corner, and facade stairs turn corners next to other facade stairs."
        );
        builder.add(
            "info.avp_alien.resin_facades.strain",
            "Placed inside a hive, a facade takes that hive's strain. Outside, it stays neutral until a hive's territory reaches it."
        );
        builder.add(
            "info.avp_alien.resin_facades.disguise",
            "Right-click with a full resin block of any strain to disguise it, and again with a different block to swap (the old block comes back to you); disguised with a strain's resin, it takes that strain. Sneak and right-click with both hands empty to take the block back."
        );
        builder.add(
            "info.avp_alien.resin_facades.hive",
            "Xenomorphs treat a strain facade as their own resin. Hives clear facades from their open rooms like other player blocks."
        );
        builder.add(
            "info.avp_alien.resin_facades.burn",
            "Fire turns a facade to basalt, and powder snow turns a nether one to netherrack, each keeping its shape."
        );
    };

    private EnUsFacadeProvider() {}
}
