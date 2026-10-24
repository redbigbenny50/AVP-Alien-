package com.alien.common.registry.init.item.block;

import com.alien.Alien;
import com.alien.common.registry.init.block.BurntResinBlocks;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

import java.util.function.Supplier;

/** The items for {@link BurntResinBlocks}. */
public final class BurntResinBlockItems {

    private static final BLibRegistry<Item> REGISTRY = Alien.MOD.registries().create(BuiltInRegistries.ITEM);

    public static final BLibHolder<BlockItem> BASALT_STAIRS = create("basalt_stairs", BurntResinBlocks.BASALT_STAIRS);

    public static final BLibHolder<BlockItem> BASALT_SLAB = create("basalt_slab", BurntResinBlocks.BASALT_SLAB);

    public static final BLibHolder<BlockItem> BASALT_WALL = create("basalt_wall", BurntResinBlocks.BASALT_WALL);

    public static final BLibHolder<BlockItem> NETHERRACK_STAIRS = create("netherrack_stairs", BurntResinBlocks.NETHERRACK_STAIRS);

    public static final BLibHolder<BlockItem> NETHERRACK_SLAB = create("netherrack_slab", BurntResinBlocks.NETHERRACK_SLAB);

    public static final BLibHolder<BlockItem> NETHERRACK_WALL = create("netherrack_wall", BurntResinBlocks.NETHERRACK_WALL);

    private BurntResinBlockItems() {}

    private static BLibHolder<BlockItem> create(String id, Supplier<? extends Block> block) {
        return REGISTRY.createHolder(id, () -> new BlockItem(block.get(), new Item.Properties()));
    }

    public static void initialize() {
        REGISTRY.registerAll();
    }
}
