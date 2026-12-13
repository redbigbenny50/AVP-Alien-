package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Snapshot of a location's reliable per-caste population: currently loaded location members + local reserves, summed by
 * entity-type tag. Persisted known members are intentionally excluded because unloaded UUIDs can become stale and
 * should not keep a location alive or block new reserve materialization.
 */
public final class CastePopulation {

    /** All castes the buy task considers when computing deficits. Iterate in this order for stable tiebreaks. */
    public static final TagKey<EntityType<?>>[] TRACKED_CASTES = new TagKey[] {
        AlienEntityTypeTags.QUEENS,
        AlienEntityTypeTags.DRONES,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.RAVAGERS,
        AlienEntityTypeTags.RAZOR_CLAWS,
        AlienEntityTypeTags.BURSTERS,
        AlienEntityTypeTags.CARRIERS,
        AlienEntityTypeTags.CHRYSALISES,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.HARBINGERS
    };

    private CastePopulation() {}

    /** Per-caste population (loaded location members + reserves). Insertion-ordered for stable iteration. */
    public static Map<TagKey<EntityType<?>>, Integer> popByCaste(HiveLocation location) {
        var counts = new LinkedHashMap<TagKey<EntityType<?>>, Integer>();
        for (var caste : TRACKED_CASTES) {
            counts.put(caste, countCaste(location, caste));
        }
        return counts;
    }

    /** Sum of all tracked-caste counts in the location. Used as the gate against the population cap. */
    public static int totalTrackedPopulation(HiveLocation location) {
        var total = 0;
        for (var caste : TRACKED_CASTES) {
            total += countCaste(location, caste);
        }
        return total;
    }

    /** Count of one caste (loaded location members + reserves) in this location. */
    public static int countCaste(HiveLocation location, TagKey<EntityType<?>> caste) {
        return countLoadedCaste(location, caste) + location.localReserves().getReliableCountMatching(type -> type.is(caste));
    }

    /** Count of one caste from loaded location members only; reserve entries are intentionally excluded. */
    public static int countLoadedCaste(HiveLocation location, TagKey<EntityType<?>> caste) {
        var count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(caste)) {
                count += entry.getValue().size();
            }
        }
        return count;
    }

    /** Count of one concrete entity type (loaded location members + reserves) in this location. */
    public static int countEntity(HiveLocation location, EntityType<?> entityType) {
        var loaded = location.loadedMembersByType()
            .getOrDefault(entityType, java.util.Set.of())
            .size();
        return loaded + location.localReserves().getReliableCount(entityType);
    }

    /**
     * Xenomorph members that exist as entities in chunks not loaded now: known to the location but not loaded. A banked
     * member leaves the known set when it is discarded into the bank, so these are the ones still standing in their
     * chunks, mostly members a server stop left in place (the shutdown guard never banks). Counted only where reading
     * them as absent does harm: after a restart such a hive read as nearly empty, bought up to 50 extra workers, and a
     * queenless one could be killed as empty. Kept out of the population cap and the boss bar, which stay loaded plus
     * banked. Captured members are left out: no capture keeps a hive alive (see totalReliableXenomorphPopulation).
     */
    public static int awayXenomorphCount(HiveLocation location) {
        var captured = com.alien.common.gameplay.hive.location.HiveCaptives.capturedOf(location);
        var count = 0;

        for (var entry : location.knownMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }

            var loaded = location.loadedMembersByType().get(entry.getKey());

            for (var id : entry.getValue()) {
                if ((loaded == null || !loaded.contains(id)) && !captured.contains(id)) {
                    count++;
                }
            }
        }

        return count;
    }

    /** Count loaded xenomorphs plus reserve xenomorphs, matching the hive boss-bar source of truth. */
    public static int totalReliableXenomorphPopulation(HiveLocation location) {
        // No capture keeps a hive alive: a captured member (chain, lead, cord, net, carried off) is not counted.
        var captured = com.alien.common.gameplay.hive.location.HiveCaptives.capturedOf(location);
        var count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                if (captured.isEmpty()) {
                    count += entry.getValue().size();
                } else {
                    for (var id : entry.getValue()) {
                        if (!captured.contains(id)) {
                            count++;
                        }
                    }
                }
            }
        }
        return count + location.localReserves().getReliableCountMatching(type -> type.is(AlienEntityTypeTags.XENOMORPHS));
    }
}
