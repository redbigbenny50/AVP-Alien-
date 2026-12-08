package com.alien.common.data.loot;

import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.entries.LootItem;
import net.minecraft.world.level.storage.loot.functions.SetItemCountFunction;
import net.minecraft.world.level.storage.loot.predicates.LootItemRandomChanceCondition;
import net.minecraft.world.level.storage.loot.providers.number.ConstantValue;
import net.minecraft.world.level.storage.loot.providers.number.UniformGenerator;

import java.util.List;

/**
 * What avp_alien adds to vanilla chests, for both loaders: music disc fragments (nine make the disc), so a pack without
 * avp_human can still get them. Ancient city chests: a {@value #ANCIENT_CITY_CHANCE} chance of 1-3 fragments; dungeon
 * chests: a {@value #DUNGEON_CHANCE} chance of 1-2. Each is its own pool, so the chest's normal loot is untouched.
 */
public final class AlienVanillaLoot {

    public static final float ANCIENT_CITY_CHANCE = 0.15F;

    public static final float DUNGEON_CHANCE = 0.10F;

    private AlienVanillaLoot() {}

    /** The extra pools for this table, or none. */
    public static List<LootPool.Builder> extraPools(ResourceKey<LootTable> key) {
        if (key.equals(BuiltInLootTables.ANCIENT_CITY)) {
            return List.of(fragments(ANCIENT_CITY_CHANCE, 1, 3));
        }
        if (key.equals(BuiltInLootTables.SIMPLE_DUNGEON)) {
            return List.of(fragments(DUNGEON_CHANCE, 1, 2));
        }
        return List.of();
    }

    private static LootPool.Builder fragments(float chance, int min, int max) {
        return LootPool.lootPool()
            .setRolls(ConstantValue.exactly(1))
            .when(LootItemRandomChanceCondition.randomChance(chance))
            .add(
                LootItem.lootTableItem(AlienItems.ALIEN_MUSIC_DISC_1_FRAGMENT.get())
                    .apply(SetItemCountFunction.setCount(UniformGenerator.between(min, max)))
            );
    }
}
