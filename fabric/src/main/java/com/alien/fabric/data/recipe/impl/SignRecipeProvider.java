package com.alien.fabric.data.recipe.impl;

import com.alien.common.registry.init.AlienSigns;
import com.alien.common.registry.init.item.block.AberrantAlienResinBlockItems;
import com.alien.common.registry.init.item.block.AlienChitinBlockItems;
import com.alien.common.registry.init.item.block.AlienResinBlockItems;
import com.alien.common.registry.init.item.block.IrradiatedAlienResinBlockItems;
import com.alien.common.registry.init.item.block.NetherAlienResinBlockItems;
import com.blib.fabric.data.recipe.builder.RecipeBuilder;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.recipes.RecipeCategory;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;

import java.util.function.Supplier;

/**
 * [stated] Oct 23 - resin and chitin signs, on vanilla's patterns with the block for planks: six blocks over a stick
 * make three signs; two chains over six blocks make six hanging signs. Any chain will do (the shared {@code c:chains}
 * tag, which vanilla's chain and avp_human's metal chains are in).
 */
public final class SignRecipeProvider {

    private static final TagKey<Item> CHAINS = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("c", "chains"));

    private SignRecipeProvider() {}

    public static void provide(RecipeBuilder builder) {
        signRecipes(builder, AlienSigns.RESIN, AlienResinBlockItems.RESIN);
        signRecipes(builder, AlienSigns.ABERRANT_RESIN, AberrantAlienResinBlockItems.ABERRANT_RESIN);
        signRecipes(builder, AlienSigns.IRRADIATED_RESIN, IrradiatedAlienResinBlockItems.IRRADIATED_RESIN);
        signRecipes(builder, AlienSigns.NETHER_RESIN, NetherAlienResinBlockItems.NETHER_RESIN);
        signRecipes(builder, AlienSigns.CHITIN, AlienChitinBlockItems.CHITIN_BLOCK);
    }

    private static void signRecipes(RecipeBuilder builder, AlienSigns.SignSet set, Supplier<? extends ItemLike> material) {
        builder.shaped()
            .withCategory(RecipeCategory.DECORATIONS)
            .define('M', material)
            .define('S', Items.STICK)
            .pattern("MMM")
            .pattern("MMM")
            .pattern(" S ")
            .into(3, set.signItem());

        builder.shaped()
            .withCategory(RecipeCategory.DECORATIONS)
            .define('C', CHAINS)
            .define('M', material)
            .pattern("C C")
            .pattern("MMM")
            .pattern("MMM")
            .into(6, set.hangingSignItem());
    }
}
