package com.alien.neoforge.loot;

import com.alien.common.registry.init.item.AlienItems;
import com.alien.neoforge.mixin.LootPoolEntriesAccessor;
import com.alien.neoforge.mixin.LootTablePoolsAccessor;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.entries.LootPoolEntryContainer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.LootTableLoadEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * avp_alien's additions to vanilla loot on NeoForge: the pottery sherds in suspicious gravel and sand, and (Oct 24) the
 * music disc fragments in ancient city and dungeon chests.
 * <p>
 * 🚨 Oct 24 - [stated] "potterysherds should be in suspicious sand and gravel." They are on Fabric: its
 * {@code LootTableModifier} adds them to the ocean ruins' archaeology tables through Fabric's loot event. That class is
 * Fabric-only, and NeoForge had nothing in its place - so on NeoForge the four sherds could never be found at all.
 * </p>
 * <p>
 * This is the same change, made the same way: each sherd is added as one more weight-1 entry in the table's pools, so
 * brushing finds it exactly as often as on Fabric - one entry among the table's own, never an extra item (brushing
 * keeps only the first item a roll gives, so an extra pool would have been wrong). Cold ocean ruins (suspicious
 * gravel): the ovoid and royalty sherds. Warm ocean ruins (suspicious sand): the parasite and vector sherds.
 * </p>
 */
public final class NeoForgeArchaeologyLoot {

    private NeoForgeArchaeologyLoot() {}

    public static void register() {
        NeoForge.EVENT_BUS.addListener(NeoForgeArchaeologyLoot::onLoad);
    }

    private static void onLoad(LootTableLoadEvent event) {
        var key = event.getKey();
        if (key == null) {
            return;
        }
        // Oct 24 - the music disc fragments in ancient city and dungeon chests: pools of their own (AlienVanillaLoot).
        var table = event.getTable();
        if (table != null && !table.isFrozen()) {
            for (var pool : com.alien.common.data.loot.AlienVanillaLoot.extraPools(key)) {
                try {
                    table.addPool(pool.build());
                } catch (RuntimeException exception) {
                    com.alien.Alien.LOGGER.warn("avp_alien: could not add a pool to {}", key.location(), exception);
                }
            }
        }

        if (key.equals(BuiltInLootTables.OCEAN_RUIN_COLD_ARCHAEOLOGY)) {
            add(event, AlienItems.OVOID_POTTERY_SHERD.get(), AlienItems.ROYALTY_POTTERY_SHERD.get());
        } else if (key.equals(BuiltInLootTables.OCEAN_RUIN_WARM_ARCHAEOLOGY)) {
            add(event, AlienItems.PARASITE_POTTERY_SHERD.get(), AlienItems.VECTOR_POTTERY_SHERD.get());
        }
    }

    private static void add(LootTableLoadEvent event, Item... sherds) {
        var table = event.getTable();
        if (table == null || table.isFrozen()) {
            return;
        }
        for (var pool : ((LootTablePoolsAccessor) table).avp_alien$pools()) {
            var accessor = (LootPoolEntriesAccessor) pool;
            List<LootPoolEntryContainer> entries = new ArrayList<>(accessor.avp_alien$entries());
            for (var sherd : sherds) {
                entries.add(LootItem.lootTableItem(sherd).build());
            }
            accessor.avp_alien$setEntries(List.copyOf(entries));
        }
    }
}
