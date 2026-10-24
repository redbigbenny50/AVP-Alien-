package com.alien.fabric.data.recipe.impl;

import com.alien.common.registry.init.block.BurntResinBlocks;
import com.blib.fabric.data.recipe.builder.RecipeBuilder;
import com.blib.fabric.data.recipe.util.RecipeUtil;
import net.minecraft.world.level.block.Blocks;

/**
 * [stated] Oct 20 - the basalt and netherrack stairs, slabs and walls are ordinary building blocks too: the usual
 * vanilla stair, slab and wall recipes from basalt and netherrack, and the stonecutter.
 */
public final class BurntResinRecipeProvider {

    private BurntResinRecipeProvider() {}

    public static void provide(RecipeBuilder builder) {
        RecipeUtil.createSlabBlockManualAndStonecutterRecipes(builder, Blocks.BASALT, BurntResinBlocks.BASALT_SLAB.get());
        RecipeUtil.createStairBlockManualAndStonecutterRecipes(builder, Blocks.BASALT, BurntResinBlocks.BASALT_STAIRS.get());
        RecipeUtil.createWallBlockManualAndStonecutterRecipes(builder, Blocks.BASALT, BurntResinBlocks.BASALT_WALL.get());

        RecipeUtil.createSlabBlockManualAndStonecutterRecipes(builder, Blocks.NETHERRACK, BurntResinBlocks.NETHERRACK_SLAB.get());
        RecipeUtil.createStairBlockManualAndStonecutterRecipes(builder, Blocks.NETHERRACK, BurntResinBlocks.NETHERRACK_STAIRS.get());
        RecipeUtil.createWallBlockManualAndStonecutterRecipes(builder, Blocks.NETHERRACK, BurntResinBlocks.NETHERRACK_WALL.get());
    }
}
