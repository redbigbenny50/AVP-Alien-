package com.alien.common.gameplay.block.entity.container;

import com.alien.common.gameplay.block.ResinContainerBlock;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;

/**
 * The resin container's inventory: a double chest's worth of slots in one block.
 * <p>
 * Reuses vanilla's 9x6 {@code ChestMenu}, so no menu type or screen is needed. Extends
 * {@code RandomizableContainerBlockEntity} for the loot-table hook and the component round-trip that lets a broken
 * container keep its contents on the dropped item, like a shulker.
 */
public class ResinContainerBlockEntity extends RandomizableContainerBlockEntity {

    /** Double-chest size: 9 wide, 6 tall. */
    public static final int CONTAINER_SIZE = 54;

    private NonNullList<ItemStack> items = NonNullList.withSize(CONTAINER_SIZE, ItemStack.EMPTY);

    public ResinContainerBlockEntity(BlockPos pos, BlockState state) {
        super(AlienBlockEntityTypes.RESIN_CONTAINER.get(), pos, state);
    }

    @Override
    protected @NotNull NonNullList<ItemStack> getItems() {
        return items;
    }

    @Override
    protected void setItems(@NotNull NonNullList<ItemStack> items) {
        this.items = items;
    }

    @Override
    public int getContainerSize() {
        return CONTAINER_SIZE;
    }

    @Override
    protected @NotNull Component getDefaultName() {
        return Component.translatable("container.avp_alien.resin_container");
    }

    @Override
    protected @NotNull AbstractContainerMenu createMenu(int containerId, @NotNull Inventory inventory) {
        return new ResinContainerMenu(containerId, inventory, this);
    }

    /**
     * Vanilla's 9x6 chest screen, except that the container's own slots ask {@link #canPlaceItem}: a plain chest slot
     * takes anything, so without this a container could be nested by hand. The client builds the generic chest menu;
     * the server's answer puts a refused item back.
     */
    private static final class ResinContainerMenu extends ChestMenu {

        private ResinContainerMenu(int containerId, Inventory inventory, ResinContainerBlockEntity container) {
            super(net.minecraft.world.inventory.MenuType.GENERIC_9x6, containerId, inventory, container, 6);
        }

        @Override
        protected net.minecraft.world.inventory.@NotNull Slot addSlot(net.minecraft.world.inventory.@NotNull Slot slot) {
            if (!(slot.container instanceof ResinContainerBlockEntity)) {
                return super.addSlot(slot);
            }

            return super.addSlot(new net.minecraft.world.inventory.Slot(slot.container, slot.getContainerSlot(), slot.x, slot.y) {

                @Override
                public boolean mayPlace(@NotNull ItemStack stack) {
                    return container.canPlaceItem(getContainerSlot(), stack);
                }
            });
        }
    }

    /**
     * Hive salvage entry point: destroyed ore blocks and looted chest contents come in here. Returns what didn't fit,
     * so the caller can try the chamber's next container. Stacks the container would refuse by hand (other resin
     * containers, filled shulkers and the like) come straight back, so salvage cannot nest containers either.
     */
    public ItemStack offerSalvage(ItemStack stack) {
        if (stack.isEmpty()) {
            return ItemStack.EMPTY;
        }

        if (!canPlaceItem(0, stack)) {
            return stack;
        }

        var remainder = stack.copy();

        // Merge into partial stacks first, so a container does not fill with half-empty slots of the same ore.
        for (var slot = 0; slot < CONTAINER_SIZE && !remainder.isEmpty(); slot++) {
            var existing = items.get(slot);

            if (existing.isEmpty() || !ItemStack.isSameItemSameComponents(existing, remainder)) {
                continue;
            }

            var room = Math.min(existing.getMaxStackSize(), getMaxStackSize()) - existing.getCount();

            if (room <= 0) {
                continue;
            }

            var moved = Math.min(room, remainder.getCount());
            existing.grow(moved);
            remainder.shrink(moved);
        }

        for (var slot = 0; slot < CONTAINER_SIZE && !remainder.isEmpty(); slot++) {
            if (!items.get(slot).isEmpty()) {
                continue;
            }

            items.set(slot, remainder.copy());
            remainder = ItemStack.EMPTY;
        }

        if (remainder.getCount() != stack.getCount()) {
            setChanged();
        }

        return remainder;
    }

    /**
     * No container inside a container, like shulkers. Covers both the GUI (the menu's slots ask this) and hoppers
     * ({@code
     * canPlaceItemInContainer}). Also refuses any stack with a non-empty {@code CONTAINER} component, so a filled
     * shulker can't be used to nest one indirectly. Resin containers are refused even when empty.
     */
    @Override
    public boolean canPlaceItem(int slot, @NotNull ItemStack stack) {
        if (Block.byItem(stack.getItem()) instanceof ResinContainerBlock) {
            return false;
        }

        var contents = stack.get(DataComponents.CONTAINER);

        return contents == null || contents.nonEmptyStream().findAny().isEmpty();
    }

    // Open state, for the animation.

    /** How many players have it open. Server-authoritative; the client learns of it through a block event. */
    private int openCount;

    /**
     * The animation's only input. Counted, not a flag, so one of two viewers closing it doesn't shut it on the other.
     */
    public boolean isOpen() {
        return openCount > 0;
    }

    @Override
    public void startOpen(@NotNull Player player) {
        if (player.isSpectator() || level == null) {
            return;
        }

        openCount = Math.max(0, openCount) + 1;
        broadcastOpenCount();
    }

    @Override
    public void stopOpen(@NotNull Player player) {
        if (player.isSpectator() || level == null) {
            return;
        }

        openCount = Math.max(0, openCount - 1);
        broadcastOpenCount();
    }

    /**
     * Uses a block event, like vanilla chest lids: a tiny message to chunk watchers instead of resending all 54 slots.
     */
    private void broadcastOpenCount() {
        if (level != null) {
            level.blockEvent(getBlockPos(), getBlockState().getBlock(), OPEN_COUNT_EVENT, openCount);
        }
    }

    @Override
    public boolean triggerEvent(int id, int param) {
        if (id == OPEN_COUNT_EVENT) {
            openCount = param;
            return true;
        }

        return super.triggerEvent(id, param);
    }

    /** Must be forwarded by the block's {@code triggerEvent} override, or the client never receives it. */
    public static final int OPEN_COUNT_EVENT = 1;

    public static Container asContainer(ResinContainerBlockEntity blockEntity) {
        return blockEntity;
    }

    /**
     * Saves and loads the item list, as {@code ChestBlockEntity} does: the base class only saves the custom name, so
     * without this the contents were lost on chunk unload. The loot-table check runs first so an unopened loot
     * container isn't overwritten or re-rolled.
     */
    @Override
    protected void loadAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.loadAdditional(tag, registries);
        this.items = NonNullList.withSize(CONTAINER_SIZE, ItemStack.EMPTY);

        if (!tryLoadLootTable(tag)) {
            ContainerHelper.loadAllItems(tag, this.items, registries);
        }
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag tag, HolderLookup.@NotNull Provider registries) {
        super.saveAdditional(tag, registries);

        if (!trySaveLootTable(tag)) {
            ContainerHelper.saveAllItems(tag, this.items, true, registries);
        }
    }
}
