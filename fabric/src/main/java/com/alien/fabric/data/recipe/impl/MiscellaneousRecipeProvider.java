package com.alien.fabric.data.recipe.impl;

import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.init.item.AlienXenomorphHeadItems;
import com.alien.common.registry.tag.AlienItemTags;
import com.alien.fabric.compatibility.avp_human.AVPHumanFabric;
import com.blib.fabric.data.recipe.RecipeConstants;
import com.blib.fabric.data.recipe.builder.RecipeBuilder;
import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.world.item.Items;

public class MiscellaneousRecipeProvider {

    public static void provide(RecipeBuilder builder) {
        provideMiscellaneousNetherRecipes(builder);
        provideMiscellaneousAberrantRecipes(builder);
        provideMiscellaneousIrradiatedRecipes(builder.withCondition(AVPHumanFabric.IS_LOADED));

        builder.smelt(AlienItems.RESIN_BALL)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.VERY_COMMON_SMELT_EXPERIENCE)
            .into(Items.SLIME_BALL);

        builder.shaped()
            .withCategory(RecipeCategory.MISC)
            .define('I', AlienItems.RAW_ROYAL_JELLY)
            .pattern("III")
            .pattern("III")
            .pattern("III")
            .into(1, AlienBlocks.ROYAL_JELLY_BLOCK);

        // Field manual: a book plus a resin ball of any strain (via the tag).
        builder.shapeless()
            .withCategory(RecipeCategory.TOOLS)
            .requires(1, Items.BOOK)
            .requires(1, AlienItemTags.RESIN_BALLS)
            .into(1, AlienItems.FIELD_MANUAL);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, AlienBlocks.ROYAL_JELLY_BLOCK)
            .into(9, AlienItems.RAW_ROYAL_JELLY);

        builder.shaped()
            .withCategory(RecipeCategory.MISC)
            .define('I', AlienItems.RAW_SCOURGE_JELLY)
            .pattern("III")
            .pattern("III")
            .pattern("III")
            .into(1, AlienBlocks.SCOURGE_JELLY_BLOCK);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, AlienBlocks.SCOURGE_JELLY_BLOCK)
            .into(9, AlienItems.RAW_SCOURGE_JELLY);

        // Storage block both ways, like the other jellies.
        builder.shaped()
            .withCategory(RecipeCategory.MISC)
            .define('I', AlienItems.POISON_JELLY)
            .pattern("III")
            .pattern("III")
            .pattern("III")
            .into(1, AlienBlocks.POISON_JELLY_BLOCK);

        // The uncraft needs its own id: a shapeless recipe is named after its output, and "avp_alien:poison_jelly" is
        // already taken by the poisonous potato recipe further down.
        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .withCustomName(name -> name + "_from_block")
            .requires(1, AlienBlocks.POISON_JELLY_BLOCK)
            .into(9, AlienItems.POISON_JELLY);

        builder.shaped()
            .withCategory(RecipeCategory.MISC)
            .define('I', AlienItems.RAW_IRRADIATED_JELLY)
            .pattern("III")
            .pattern("III")
            .pattern("III")
            .into(1, AlienBlocks.IRRADIATED_JELLY_BLOCK);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, AlienBlocks.IRRADIATED_JELLY_BLOCK)
            .into(9, AlienItems.RAW_IRRADIATED_JELLY);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(1, Items.POISONOUS_POTATO)
            .requires(1, AlienItems.RAW_ROYAL_JELLY)
            .into(1, AlienItems.POISON_JELLY);

        // Inhibitor: an iron frame (ingots top-centre + both bottom corners, nuggets mid-sides) around poison jelly.
        builder.shaped()
            .withCategory(RecipeCategory.TOOLS)
            .define('I', Items.IRON_INGOT)
            .define('N', Items.IRON_NUGGET)
            .define('J', AlienItems.POISON_JELLY)
            .pattern(" I ")
            .pattern("NJN")
            .pattern("I I")
            .into(1, AlienItems.INHIBITOR);

        // Capture chain: three vanilla chains stacked in a column.
        builder.shaped()
            .withCategory(RecipeCategory.TOOLS)
            // Any chain works through the shared c:chains tag (vanilla's is in it on both loaders); the result takes
            // the top chain's metal (MixinShapedRecipe_CaptureChainMetal).
            .define(
                'C',
                net.minecraft.tags.TagKey.create(
                    net.minecraft.core.registries.Registries.ITEM,
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("c", "chains")
                )
            )
            .pattern("C")
            .pattern("C")
            .pattern("C")
            .into(2, AlienItems.CAPTURE_CHAIN);

        // Anchor: an iron ingot centred over a row of three iron blocks -> 8 anchors.
        builder.shaped()
            .withCategory(RecipeCategory.MISC)
            .define('I', Items.IRON_INGOT)
            .define('B', Items.IRON_BLOCK)
            .pattern(" I ")
            .pattern("BBB")
            .into(8, AlienItems.ANCHOR);

        // Tracker and tracking PDA are human tech, gated on avp_human like other AVPHuman content: emits
        // fabric:load_conditions and neoforge:conditions.
        var humanTech = builder.withCondition(AVPHumanFabric.IS_LOADED);

        // Tracker tag: redstone + amethyst shard + glowstone dust + iron ingot.
        humanTech.shapeless()
            .withCategory(RecipeCategory.TOOLS)
            .requires(1, Items.REDSTONE)
            .requires(1, Items.AMETHYST_SHARD)
            .requires(1, Items.GLOWSTONE_DUST)
            .requires(1, Items.IRON_INGOT)
            .into(1, AlienItems.TRACKER);

        // Tracking PDA: redstone, amethyst shard, observer stacked in a column.
        humanTech.shaped()
            .withCategory(RecipeCategory.TOOLS)
            .define('R', Items.REDSTONE)
            .define('A', Items.AMETHYST_SHARD)
            .define('O', Items.OBSERVER)
            .pattern("R")
            .pattern("A")
            .pattern("O")
            .into(1, AlienItems.TRACKING_PDA);

        builder.shapeless()
            .withCategory(RecipeCategory.MISC)
            .requires(9, AlienItems.ALIEN_MUSIC_DISC_1_FRAGMENT)
            .into(1, AlienItems.ALIEN_MUSIC_DISC_1);

        // Head trophy + vanilla shield -> head shield, one way. Trophy-only castes (burster, boiler) have no shield.
        AlienXenomorphHeadItems.ALL.stream()
            .filter(AlienXenomorphHeadItems.Entry::hasShield)
            .forEach(
                entry -> builder.shapeless()
                    .withCategory(RecipeCategory.COMBAT)
                    .requires(1, entry.head())
                    .requires(1, Items.SHIELD)
                    .into(1, entry.headShield())
            );
    }

    private static void provideMiscellaneousNetherRecipes(RecipeBuilder builder) {
        builder.smelt(AlienItems.NETHER_RESIN_BALL)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.VERY_COMMON_SMELT_EXPERIENCE)
            .into(Items.SLIME_BALL);
    }

    private static void provideMiscellaneousAberrantRecipes(RecipeBuilder builder) {
        builder.smelt(AlienItems.ABERRANT_RESIN_BALL)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.VERY_COMMON_SMELT_EXPERIENCE)
            .into(Items.SLIME_BALL);
    }

    private static void provideMiscellaneousIrradiatedRecipes(RecipeBuilder builder) {
        builder.blast(AlienItems.IRRADIATED_CHITIN)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.UNCOMMON_MATERIAL_SMELT_EXPERIENCE)
            .into(AlienItems.CHITIN);

        builder.blast(AlienItems.PLATED_IRRADIATED_CHITIN)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.UNCOMMON_MATERIAL_SMELT_EXPERIENCE)
            .into(AlienItems.PLATED_CHITIN);

        builder.smelt(AlienItems.IRRADIATED_RESIN_BALL)
            .withCategory(RecipeCategory.MISC)
            .withExperience(RecipeConstants.VERY_COMMON_SMELT_EXPERIENCE)
            .into(Items.SLIME_BALL);
    }
}
