package com.alien.fabric.data.recipe.impl;

import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.common.registry.init.item.AlienItems;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.fabric.data.recipe.builder.RecipeBuilder;
import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.util.function.Supplier;

/**
 * Resin container recipes: resin balls in the corners, chitin on the edges, hollow centre, makes one. One recipe per
 * strain, never a tag, so a strain's container can only be made from that strain's resin and chitin.
 */
public class ResinContainerRecipeProvider {

    private ResinContainerRecipeProvider() {}

    public static void provide(RecipeBuilder builder) {
        createContainerRecipe(builder, AlienItems.RESIN_BALL, AlienItems.CHITIN, AlienBlocks.RESIN_CONTAINER);
        createContainerRecipe(
            builder,
            AlienItems.NETHER_RESIN_BALL,
            AlienItems.NETHER_CHITIN,
            AlienBlocks.NETHER_RESIN_CONTAINER
        );
        createContainerRecipe(
            builder,
            AlienItems.ABERRANT_RESIN_BALL,
            AlienItems.ABERRANT_CHITIN,
            AlienBlocks.ABERRANT_RESIN_CONTAINER
        );
        createContainerRecipe(
            builder,
            AlienItems.IRRADIATED_RESIN_BALL,
            AlienItems.IRRADIATED_CHITIN,
            AlienBlocks.IRRADIATED_RESIN_CONTAINER
        );
    }

    private static void createContainerRecipe(
        RecipeBuilder builder,
        Supplier<? extends Item> resinBall,
        Supplier<? extends Item> chitin,
        BLibHolder<Block> container
    ) {
        builder.shaped()
            .withCategory(RecipeCategory.DECORATIONS)
            .define('R', resinBall)
            .define('C', chitin)
            // The space is the hollow: in a shaped recipe ' ' means "must be empty".
            .pattern("RCR")
            .pattern("C C")
            .pattern("RCR")
            .into(1, container);
    }
}
