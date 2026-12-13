package com.alien.fabric.data.tag;

import com.alien.Alien;
import com.alien.common.registry.init.item.AlienArmorItems;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.init.item.block.IrradiatedAlienResinBlockItems;
import com.alien.common.registry.tag.AlienItemTags;
import com.blib.api.common.tag.v1.CommonItemTags;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.fabricmc.fabric.api.datagen.v1.provider.FabricTagProvider;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.HoeItem;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.ShovelItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.WallBlock;

import java.util.concurrent.CompletableFuture;

public class AlienItemTagProvider extends FabricTagProvider.ItemTagProvider {

    public AlienItemTagProvider(FabricDataOutput output, CompletableFuture<HolderLookup.Provider> completableFuture) {
        super(output, completableFuture);
    }

    @Override
    protected void addTags(HolderLookup.Provider wrapperLookup) {
        addArmors();

        // The resin and chitin signs in vanilla's sign item tags.
        var signItems = getOrCreateTagBuilder(net.minecraft.tags.ItemTags.SIGNS);
        var hangingSignItems = getOrCreateTagBuilder(net.minecraft.tags.ItemTags.HANGING_SIGNS);

        for (var set : com.alien.common.registry.init.AlienSigns.all()) {
            signItems.add(set.signItem().get());
            hangingSignItems.add(set.hangingSignItem().get());
        }
        addAutomatedTagItems();

        addCompatibilityTags();

        // A chiseled bookshelf only takes items in vanilla's bookshelf_books tag.
        getOrCreateTagBuilder(net.minecraft.tags.ItemTags.BOOKSHELF_BOOKS).add(AlienItems.FIELD_MANUAL.get());

        // Every strain's resin ball, so the field manual recipe accepts any variant.
        getOrCreateTagBuilder(AlienItemTags.RESIN_BALLS)
            .add(
                AlienItems.RESIN_BALL.get(),
                AlienItems.ABERRANT_RESIN_BALL.get(),
                AlienItems.IRRADIATED_RESIN_BALL.get(),
                AlienItems.NETHER_RESIN_BALL.get()
            );

        // Every avp_alien resin block with a full-cube collision cuts into Resin Facades, in every strain, read from
        // the real blocks so new ones join on their own. Block entities, facades and partial blocks are excluded.
        var facadeSources = getOrCreateTagBuilder(com.alien.common.registry.init.block.AlienFacades.FACADE_SOURCES);

        for (var block : BuiltInRegistries.BLOCK) {
            var key = BuiltInRegistries.BLOCK.getKey(block);

            if (
                key.getNamespace().equals(com.alien.Alien.MOD_ID)
                    && key.getPath().contains("resin")
                    && !(block instanceof net.minecraft.world.level.block.EntityBlock)
                    && !(block instanceof com.blib.api.common.block.v1.facade.FacadeBlock)
                    && block.asItem() != net.minecraft.world.item.Items.AIR
                    && net.minecraft.world.level.block.Block.isShapeFullBlock(
                        block.defaultBlockState()
                            .getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO)
                    )
            ) {
                facadeSources.add(block.asItem());
            }
        }
        // Acid-immune items

        getOrCreateTagBuilder(AlienItemTags.ACID_IMMUNE)
            .addTag(AlienItemTags.CHITIN_ARMORS)
            .addTag(AlienItemTags.PLATED_CHITIN_ARMORS)
            .add(
                AlienItems.CHITIN.get(),
                AlienItems.NETHER_CHITIN.get(),
                AlienItems.ABERRANT_CHITIN.get(),
                AlienItems.IRRADIATED_CHITIN.get(),
                AlienItems.PLATED_CHITIN.get(),
                AlienItems.PLATED_NETHER_CHITIN.get(),
                AlienItems.PLATED_ABERRANT_CHITIN.get(),
                AlienItems.PLATED_IRRADIATED_CHITIN.get()
            )
            // AVP: Predator's veritanium set is fully acid-immune; only the feet slot is read today. Named by string:
            // avp_predator is only runtime-only on the datagen classpath, so a datagen run without its jar would throw
            // NoClassDefFoundError on its classes. addOptional drops unresolved ids, so this is harmless without it.
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "jungle_predator_helmet"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "jungle_predator_chestplate"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "jungle_predator_leggings"))
            .addOptional(ResourceLocation.fromNamespaceAndPath("avp_predator", "jungle_predator_boots"));

        // Vanilla's decorated_pot_sherds tag, which is what decorated pot crafting checks; BLib's constant is
        // deprecated.
        getOrCreateTagBuilder(ItemTags.DECORATED_POT_SHERDS)
            .add(
                AlienItems.OVOID_POTTERY_SHERD.get(),
                AlienItems.PARASITE_POTTERY_SHERD.get(),
                AlienItems.ROYALTY_POTTERY_SHERD.get(),
                AlienItems.VECTOR_POTTERY_SHERD.get()
            );

        // avp_human's tags, named by string and written without an isLoaded() guard: avp_human is only runtime-only on
        // the datagen classpath, so the tags are written whether or not its jar is there (see siblingEntityTag in
        // AlienEntityTypeTagProvider). The entries are this mod's own items; without avp_human they are never read.
        getOrCreateTagBuilder(siblingItemTag("avp_human", "radioactive_items"))
            .add(
                AlienItems.IRRADIATED_CHITIN.get(),
                AlienItems.PLATED_IRRADIATED_CHITIN.get(),
                AlienItems.IRRADIATED_RESIN_BALL.get(),
                IrradiatedAlienResinBlockItems.IRRADIATED_RESIN.get(),
                IrradiatedAlienResinBlockItems.IRRADIATED_RESIN_NODE.get(),
                IrradiatedAlienResinBlockItems.IRRADIATED_RESIN_VEIN.get(),
                IrradiatedAlienResinBlockItems.IRRADIATED_RESIN_WEB.get()
            );
        // What they are crafted into stays hot too: compressing irradiated chitin or resin into blocks and back was a
        // way to carry it safely. Building blocks and jelly only; armour, heads and facades are not raw material.
        var radioactive = getOrCreateTagBuilder(siblingItemTag("avp_human", "radioactive_items"));
        for (
            var path : java.util.List.of(
                "chiseled_irradiated_chitin_bricks",
                "chiseled_irradiated_chitin_bricks_embryo",
                "irradiated_chitin_block",
                "irradiated_chitin_block_slab",
                "irradiated_chitin_block_stairs",
                "irradiated_chitin_block_wall",
                "irradiated_chitin_bricks",
                "irradiated_chitin_brick_slab",
                "irradiated_chitin_brick_stairs",
                "irradiated_chitin_brick_wall",
                "polished_irradiated_chitin",
                "polished_irradiated_chitin_slab",
                "polished_irradiated_chitin_stairs",
                "polished_irradiated_chitin_wall",
                "raw_irradiated_jelly",
                "irradiated_jelly_block",
                "irradiated_resin_slab",
                "irradiated_resin_stairs",
                "irradiated_resin_bricks",
                "irradiated_resin_brick_slab",
                "irradiated_resin_brick_stairs",
                "irradiated_resin_brick_wall",
                "smooth_irradiated_resin",
                "smooth_irradiated_resin_slab",
                "smooth_irradiated_resin_stairs",
                "smooth_irradiated_resin_wall",
                "ribbed_irradiated_resin",
                "ribbed_irradiated_resin_slab",
                "ribbed_irradiated_resin_stairs",
                "irradiated_resin_bone",
                "irradiated_resin_bone_slab",
                "irradiated_resin_bone_stairs",
                "irradiated_resin_doorway",
                "irradiated_resin_etched",
                "irradiated_resin_spine",
                "irradiated_resin_stretched",
                "irradiated_resin_tendril",
                "irradiated_resin_etched_slab",
                "irradiated_resin_etched_stairs",
                "irradiated_resin_stretched_slab",
                "irradiated_resin_stretched_stairs",
                "irradiated_resin_tendril_slab",
                "irradiated_resin_tendril_stairs",
                "irradiated_resin_vent"
            )
        ) {
            radioactive.add(
                net.minecraft.resources.ResourceKey.create(
                    net.minecraft.core.registries.Registries.ITEM,
                    ResourceLocation.fromNamespaceAndPath("avp_alien", path)
                )
            );
        }
        getOrCreateTagBuilder(siblingItemTag("avp_human", "uranium_nugget_like"))
            .add(AlienItems.IRRADIATED_CHITIN.get());
    }

    private static net.minecraft.tags.TagKey<net.minecraft.world.item.Item> siblingItemTag(String namespace, String path) {
        return net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM,
            ResourceLocation.fromNamespaceAndPath(namespace, path)
        );
    }

    private void addAutomatedTagItems() {
        // Armor
        var headArmorTagProvider = getOrCreateTagBuilder(ItemTags.HEAD_ARMOR);
        var chestArmorTagProvider = getOrCreateTagBuilder(ItemTags.CHEST_ARMOR);
        var legArmorTagProvider = getOrCreateTagBuilder(ItemTags.LEG_ARMOR);
        var footArmorTagProvider = getOrCreateTagBuilder(ItemTags.FOOT_ARMOR);

        // Blocks
        var buttonTagProvider = getOrCreateTagBuilder(ItemTags.BUTTONS);
        var doorTagProvider = getOrCreateTagBuilder(ItemTags.DOORS);
        var fenceTagProvider = getOrCreateTagBuilder(ItemTags.FENCES);
        var slabTagProvider = getOrCreateTagBuilder(ItemTags.SLABS);
        var stairsTagProvider = getOrCreateTagBuilder(ItemTags.STAIRS);
        var trapdoorTagProvider = getOrCreateTagBuilder(ItemTags.TRAPDOORS);
        var wallTagBuilder = getOrCreateTagBuilder(ItemTags.WALLS);

        // Tools
        var axeTagProvider = getOrCreateTagBuilder(ItemTags.AXES);
        var hoeTagProvider = getOrCreateTagBuilder(ItemTags.HOES);
        var pickaxeTagProvider = getOrCreateTagBuilder(ItemTags.PICKAXES);
        var shovelTagProvider = getOrCreateTagBuilder(ItemTags.SHOVELS);

        // Weapons
        var swordTagProvider = getOrCreateTagBuilder(ItemTags.SWORDS);

        Alien.MOD.registries().getAllHolders(BuiltInRegistries.ITEM).forEach(deferredHolder -> {
            var item = deferredHolder.get();

            if (item instanceof ArmorItem armorItem) {
                switch (armorItem.getType()) {
                    case HELMET -> headArmorTagProvider.add(item);
                    case CHESTPLATE -> chestArmorTagProvider.add(item);
                    case LEGGINGS -> legArmorTagProvider.add(item);
                    case BOOTS -> footArmorTagProvider.add(item);
                    case BODY -> { /* NO-OP */ }
                }
            }

            if (item instanceof BlockItem blockItem) {
                var block = blockItem.getBlock();

                if (block instanceof ButtonBlock) {
                    buttonTagProvider.add(item);
                }

                if (block instanceof DoorBlock) {
                    doorTagProvider.add(item);
                }

                if (block instanceof FenceBlock) {
                    fenceTagProvider.add(item);
                }

                if (block instanceof SlabBlock) {
                    slabTagProvider.add(item);
                }

                if (block instanceof StairBlock) {
                    stairsTagProvider.add(item);
                }

                if (block instanceof TrapDoorBlock) {
                    trapdoorTagProvider.add(item);
                }

                if (block instanceof WallBlock) {
                    wallTagBuilder.add(item);
                }
            }

            if (item instanceof AxeItem) {
                axeTagProvider.add(item);
            }

            if (item instanceof HoeItem) {
                hoeTagProvider.add(item);
            }

            if (item instanceof PickaxeItem) {
                pickaxeTagProvider.add(item);
            }

            if (item instanceof ShovelItem) {
                shovelTagProvider.add(item);
            }

            if (item instanceof SwordItem) {
                swordTagProvider.add(item);
            }
        });
    }

    private void addArmors() {
        getOrCreateTagBuilder(AlienItemTags.NETHER_CHITIN_ARMOR)
            .add(
                AlienArmorItems.NETHER_CHITIN_BOOTS.get(),
                AlienArmorItems.NETHER_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.NETHER_CHITIN_HELMET.get(),
                AlienArmorItems.NETHER_CHITIN_LEGGINGS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.ABERRANT_CHITIN_ARMOR)
            .add(
                AlienArmorItems.ABERRANT_CHITIN_HELMET.get(),
                AlienArmorItems.ABERRANT_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.ABERRANT_CHITIN_LEGGINGS.get(),
                AlienArmorItems.ABERRANT_CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.NORMAL_CHITIN_ARMOR)
            .add(
                AlienArmorItems.CHITIN_HELMET.get(),
                AlienArmorItems.CHITIN_CHESTPLATE.get(),
                AlienArmorItems.CHITIN_LEGGINGS.get(),
                AlienArmorItems.CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.IRRADIATED_CHITIN_ARMOR)
            .add(
                AlienArmorItems.IRRADIATED_CHITIN_HELMET.get(),
                AlienArmorItems.IRRADIATED_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.IRRADIATED_CHITIN_LEGGINGS.get(),
                AlienArmorItems.IRRADIATED_CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.PLATED_ABERRANT_CHITIN_ARMOR)
            .add(
                AlienArmorItems.PLATED_ABERRANT_CHITIN_HELMET.get(),
                AlienArmorItems.PLATED_ABERRANT_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.PLATED_ABERRANT_CHITIN_LEGGINGS.get(),
                AlienArmorItems.PLATED_ABERRANT_CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.PLATED_NORMAL_CHITIN_ARMOR)
            .add(
                AlienArmorItems.PLATED_CHITIN_HELMET.get(),
                AlienArmorItems.PLATED_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.PLATED_CHITIN_LEGGINGS.get(),
                AlienArmorItems.PLATED_CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.PLATED_IRRADIATED_CHITIN_ARMOR)
            .add(
                AlienArmorItems.PLATED_IRRADIATED_CHITIN_HELMET.get(),
                AlienArmorItems.PLATED_IRRADIATED_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.PLATED_IRRADIATED_CHITIN_LEGGINGS.get(),
                AlienArmorItems.PLATED_IRRADIATED_CHITIN_BOOTS.get()
            );

        getOrCreateTagBuilder(AlienItemTags.PLATED_NETHER_CHITIN_ARMOR)
            .add(
                AlienArmorItems.PLATED_NETHER_CHITIN_HELMET.get(),
                AlienArmorItems.PLATED_NETHER_CHITIN_CHESTPLATE.get(),
                AlienArmorItems.PLATED_NETHER_CHITIN_LEGGINGS.get(),
                AlienArmorItems.PLATED_NETHER_CHITIN_BOOTS.get()
            );

        // Start composite tags

        getOrCreateTagBuilder(AlienItemTags.CHITIN_ARMORS)
            .addTag(AlienItemTags.ABERRANT_CHITIN_ARMOR)
            .addTag(AlienItemTags.IRRADIATED_CHITIN_ARMOR)
            .addTag(AlienItemTags.NETHER_CHITIN_ARMOR)
            .addTag(AlienItemTags.NORMAL_CHITIN_ARMOR);

        // BLibItemTags.FIRE_RESISTANT_ARMORS is deprecated and unread, so it is no longer populated. The nether chitin
        // armour items are still fireproof, and a full nether chitin or plated nether chitin set makes the wearer
        // immune to fire through MixinLivingEntity_FireproofArmor, not through any tag.

        getOrCreateTagBuilder(AlienItemTags.PLATED_CHITIN_ARMORS)
            .addTag(AlienItemTags.PLATED_ABERRANT_CHITIN_ARMOR)
            .addTag(AlienItemTags.PLATED_IRRADIATED_CHITIN_ARMOR)
            .addTag(AlienItemTags.PLATED_NETHER_CHITIN_ARMOR)
            .addTag(AlienItemTags.PLATED_NORMAL_CHITIN_ARMOR);
    }

    private void addCompatibilityTags() {
        getOrCreateTagBuilder(CommonItemTags.MUSIC_DISCS)
            .add(AlienItems.ALIEN_MUSIC_DISC_1.get());
    }
}
