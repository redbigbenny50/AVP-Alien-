package com.alien.common.data.loot;

import net.minecraft.core.HolderLookup;
import net.minecraft.world.level.storage.loot.LootTable;

/**
 * The ovipositor drops nothing: she regrows her eggsack, so a jelly drop here would be a renewable jelly source. The
 * empty table stays registered so {@code getDefaultLootTable()} points at a real table.
 */
public class OvipositorLootTable {

    public static LootTable.Builder create(HolderLookup.Provider provider) {
        return LootTable.lootTable();
    }

    private OvipositorLootTable() {
        throw new UnsupportedOperationException();
    }
}
