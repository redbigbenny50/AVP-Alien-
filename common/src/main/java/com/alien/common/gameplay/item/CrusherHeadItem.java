package com.alien.common.gameplay.item;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * Wearable, placeable crusher head trophy. {@link StandingAndWallBlockItem} picks the floor or wall block from the
 * clicked face (passing {@link Direction#DOWN} as the disallowed face, so no ceilings); {@link Equipable} lets it go in
 * the helmet slot. Not a shield; that is {@code CrusherHeadShieldItem}.
 */
public class CrusherHeadItem extends StandingAndWallBlockItem implements Equipable {

    public CrusherHeadItem(Block standingBlock, Block wallBlock, Properties properties) {
        super(standingBlock, wallBlock, properties, Direction.DOWN);
    }

    @Override
    public @NotNull EquipmentSlot getEquipmentSlot() {
        return EquipmentSlot.HEAD;
    }
}
