package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.gameplay.hive.dimension.EndStyleHiveRules;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

import java.util.List;

/**
 * When two different empires go to war, each empress tops her hives up to half their member cap, once, on both sides.
 * The bolster goes into the reserve bank; the war's mobilisation decides when bodies come out, avoiding a lag spike.
 */
public final class EmpressWarBolster {

    /** Bolster target: half the member cap. */
    private static final double TARGET_CAP_FRACTION = 0.5D;

    /** Grants are spread across castes in this order, one at a time, for a balanced army. Elites first. */
    private static final List<TagKey<EntityType<?>>> SPREAD = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.DRONES
    );

    /** Hard ceiling on one bolster: a safety rail, not a design number. */
    private static final int MAX_GRANTED = 240;

    private EmpressWarBolster() {}

    /** Tops {@code location} up to half its population cap, only if both sides answer to different empresses. */
    public static void tryBolster(ServerLevel level, HiveLocation location, HiveLocation enemy) {
        // End-style: the End bank is the player's hand-fed stock, outside the apex economy.
        if (EndStyleHiveRules.forbidsApexEconomy(level)) {
            return;
        }
        var ourEmpress = empressOf(location);
        var theirEmpress = empressOf(enemy);
        if (ourEmpress == null || theirEmpress == null || ourEmpress.equals(theirEmpress)) {
            return; // Not an empire war: the ordinary hive economy handles it.
        }

        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }

        int cap = HiveLocationRegistry.INSTANCE.config().populationPerChunk() * location.claimedChunks().size();
        int target = (int) Math.floor(cap * TARGET_CAP_FRACTION);
        int current = CastePopulation.totalTrackedPopulation(location);
        int shortfall = Math.min(target - current, MAX_GRANTED);
        if (shortfall <= 0) {
            return; // Already at half strength or better.
        }

        int granted = 0;
        int index = 0;
        while (granted < shortfall) {
            var caste = SPREAD.get(index % SPREAD.size());
            index++;
            var type = CasteResolver.entityTypeForCaste(variant, caste);
            if (type != null && location.localReserves().addBrood(type, 1)) {
                granted++;
            } else if (index % SPREAD.size() == 0 && granted == 0) {
                break; // A full pass produced nothing this variant can field: stop.
            }
        }

        if (granted > 0) {
            // Mark the lineage dirty, or an unloaded hive's grant is never saved.
            var faction = Alien.MOD.factions().get(location.lineageFactionId());
            if (faction != null && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage) {
                lineage.markDirty();
            }
            Alien.LOGGER.info(
                "Empress war: bolstered hive {} with {} member(s) toward half its cap of {} ({} -> {}).",
                location.id(),
                granted,
                cap,
                current,
                current + granted
            );
        }
    }

    /** The empress this hive answers to, or null when its lineage has none. */
    private static java.util.UUID empressOf(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction == null
                || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
        ) {
            return null;
        }
        return lineage.empressId();
    }
}
