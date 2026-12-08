package com.alien.common.gameplay.block.resin;

import com.alien.common.registry.init.block.BurntResinBlocks;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

/**
 * Turns burnt resin into basalt and frozen nether resin into netherrack in its own shape: stairs, slabs and walls keep
 * their properties, and waterlogging carries over. Anything else becomes the full block. Every conversion goes through
 * here: fire, infernium, powder snow, irradiated blood (avp_human's cold does the same by name).
 */
public final class BurntResin {

    /**
     * Every block burnt or frozen resin can end up as: basalt, netherrack, and their stairs, slabs and walls. The
     * hive's repair cooldown reads this tag.
     */
    public static final TagKey<Block> BURNT_RESIN = TagKey.create(
        Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("avp_alien", "burnt_resin")
    );

    private BurntResin() {}

    /** Resin (not nether) that burns: basalt in the same shape. */
    public static BlockState burnt(BlockState resin) {
        return shaped(
            resin,
            Blocks.BASALT,
            BurntResinBlocks.BASALT_STAIRS.get(),
            BurntResinBlocks.BASALT_SLAB.get(),
            BurntResinBlocks.BASALT_WALL.get()
        );
    }

    /** Nether resin that freezes: netherrack in the same shape. */
    public static BlockState frozen(BlockState netherResin) {
        return shaped(
            netherResin,
            Blocks.NETHERRACK,
            BurntResinBlocks.NETHERRACK_STAIRS.get(),
            BurntResinBlocks.NETHERRACK_SLAB.get(),
            BurntResinBlocks.NETHERRACK_WALL.get()
        );
    }

    private static BlockState shaped(BlockState from, Block full, Block stairs, Block slab, Block wall) {
        var block = from.getBlock();

        if (block instanceof StairBlock) {
            return copyProperties(from, stairs.defaultBlockState());
        }

        if (block instanceof SlabBlock) {
            return copyProperties(from, slab.defaultBlockState());
        }

        if (block instanceof WallBlock) {
            return copyProperties(from, wall.defaultBlockState());
        }

        return full.defaultBlockState();
    }

    /** Copies every property the two blocks share (the same property object) across. */
    public static BlockState copyProperties(BlockState from, BlockState to) {
        var result = to;

        for (var property : from.getProperties()) {
            if (result.hasProperty(property)) {
                result = copy(from, result, property);
            }
        }

        return result;
    }

    private static <T extends Comparable<T>> BlockState copy(BlockState from, BlockState to, Property<T> property) {
        return to.setValue(property, from.getValue(property));
    }
}
