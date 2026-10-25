package com.alien.neoforge.mixin;

import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.entries.LootPoolEntryContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Lets avp_alien add entries to an existing loot pool on NeoForge, the way Fabric's {@code modifyPools} does - see
 * NeoForgeArchaeologyLoot. The pool reads {@code entries} fresh on every roll, so swapping in a longer list is all it
 * takes; nothing is cached from it.
 */
@Mixin(LootPool.class)
public interface LootPoolEntriesAccessor {

    @Accessor("entries")
    List<LootPoolEntryContainer> avp_alien$entries();

    @Mutable
    @Accessor("entries")
    void avp_alien$setEntries(List<LootPoolEntryContainer> entries);
}
