package com.alien.common.registry.init.block;

import com.alien.Alien;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

import java.util.function.Supplier;

/**
 * Shape-for-shape results for burnt and frozen resin: burnt resin becomes basalt, frozen nether resin becomes
 * netherrack, and stairs/slabs/walls keep their shape (see {@code BurntResin}). They are also ordinary building blocks
 * that copy basalt's and netherrack's properties.
 */
public final class BurntResinBlocks {

    private static final BLibRegistry<Block> REGISTRY = Alien.MOD.registries().create(BuiltInRegistries.BLOCK);

    public static final BLibHolder<Block> BASALT_STAIRS = create(
        "basalt_stairs",
        () -> new StairBlock(Blocks.BASALT.defaultBlockState(), BlockBehaviour.Properties.ofFullCopy(Blocks.BASALT))
    );

    public static final BLibHolder<Block> BASALT_SLAB = create(
        "basalt_slab",
        () -> new SlabBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.BASALT))
    );

    public static final BLibHolder<Block> BASALT_WALL = create(
        "basalt_wall",
        () -> new WallBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.BASALT).forceSolidOn())
    );

    public static final BLibHolder<Block> NETHERRACK_STAIRS = create(
        "netherrack_stairs",
        () -> new StairBlock(Blocks.NETHERRACK.defaultBlockState(), BlockBehaviour.Properties.ofFullCopy(Blocks.NETHERRACK))
    );

    public static final BLibHolder<Block> NETHERRACK_SLAB = create(
        "netherrack_slab",
        () -> new SlabBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.NETHERRACK))
    );

    public static final BLibHolder<Block> NETHERRACK_WALL = create(
        "netherrack_wall",
        () -> new WallBlock(BlockBehaviour.Properties.ofFullCopy(Blocks.NETHERRACK).forceSolidOn())
    );

    private BurntResinBlocks() {}

    private static BLibHolder<Block> create(String path, Supplier<Block> blockSupplier) {
        return REGISTRY.createHolder(path, blockSupplier);
    }

    public static void initialize() {
        REGISTRY.registerAll();
    }
}
