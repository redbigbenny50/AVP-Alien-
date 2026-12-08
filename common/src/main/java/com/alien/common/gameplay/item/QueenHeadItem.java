package com.alien.common.gameplay.item;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Equipable;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * Wearable, placeable queen head trophy. As a {@link StandingAndWallBlockItem} with {@link Direction#DOWN} (like
 * vanilla skulls), clicking a side places the wall block, a floor places the standing block, and ceilings are refused.
 * {@link Equipable} puts it in the helmet slot.
 */
public class QueenHeadItem extends StandingAndWallBlockItem implements Equipable {

    public QueenHeadItem(Block standingBlock, Block wallBlock, Properties properties) {
        super(standingBlock, wallBlock, properties, Direction.DOWN);
    }

    @Override
    public @NotNull EquipmentSlot getEquipmentSlot() {
        return EquipmentSlot.HEAD;
    }
}
