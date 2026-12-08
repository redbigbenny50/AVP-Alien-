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
 * avp_alien's additions to vanilla loot on NeoForge: pottery sherds in suspicious gravel and sand, and music disc
 * fragments in ancient city and dungeon chests. Fabric's {@code LootTableModifier} is Fabric-only, so this mirrors it.
 * Each sherd is one more weight-1 entry in the archaeology table's pool (brushing keeps only a roll's first item, so an
 * extra pool would be wrong): cold ocean ruins get ovoid and royalty, warm ocean ruins get parasite and vector.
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
        // Music disc fragments in ancient city and dungeon chests, as pools of their own (AlienVanillaLoot).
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
