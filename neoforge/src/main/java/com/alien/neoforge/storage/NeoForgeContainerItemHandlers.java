package com.alien.neoforge.storage;

import com.alien.Alien;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.items.wrapper.SidedInvWrapper;

/**
 * Nov 1 - NeoForge item access for this mod's item-holding block entities, so hoppers, Refined Storage and other mods'
 * pipes (avp_human's included) can reach them. NeoForge exposes nothing a mod does not register; Fabric's transfer API
 * already exposes any container block entity itself, so this is NeoForge only.
 * <p>
 * Every block entity type of this mod is covered: a sided container keeps its per-face rules (SidedInvWrapper asks its
 * canPlaceItemThroughFace / canTakeItemThroughFace), a plain container is offered whole, anything else gets nothing -
 * so a new item-holding block needs nothing added here.
 * </p>
 */
public final class NeoForgeContainerItemHandlers {

    private NeoForgeContainerItemHandlers() {}

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static void register(RegisterCapabilitiesEvent event) {
        for (var type : BuiltInRegistries.BLOCK_ENTITY_TYPE) {
            var key = BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(type);
            if (key == null || !Alien.MOD_ID.equals(key.getNamespace())) {
                continue;
            }
            event.registerBlockEntity(
                Capabilities.ItemHandler.BLOCK,
                (BlockEntityType) type,
                (blockEntity, side) -> handlerFor((BlockEntity) blockEntity, (net.minecraft.core.Direction) side)
            );
        }
    }

    private static IItemHandler handlerFor(BlockEntity blockEntity, net.minecraft.core.Direction side) {
        if (blockEntity instanceof WorldlyContainer worldly) {
            return side == null ? null : new SidedInvWrapper(worldly, side);
        }
        if (blockEntity instanceof Container container) {
            return new InvWrapper(container);
        }
        return null;
    }
}
