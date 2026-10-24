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
 * [stated] Oct 20 - burnt resin becomes basalt and frozen nether resin becomes netherrack IN ITS OWN SHAPE: a stair
 * becomes a stair (same facing, half, corner shape), a slab a slab (top, bottom or double), a wall a wall (same
 * connections), and waterlogging carries over. Anything else - the full blocks, bricks, nodes, vents - becomes the full
 * block, as before. Every conversion path goes through here: fire, infernium, powder snow, irradiated blood, and
 * avp_human's cold (which does the same by name, since it cannot see these classes).
 */
public final class BurntResin {

    /**
     * Every block burnt or frozen resin can end up as - basalt and netherrack, and their stairs, slabs and walls. The
     * hive's repair cooldown (and anything else that must recognise a burnt piece) reads this tag.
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

    /** Every property the two blocks share (by the very same property object), carried across. */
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
