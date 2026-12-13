package com.alien.fabric.data.gene_bonus_data;

import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityTypePredicate;
import com.human.common.gameplay.gene.Gene;
import com.human.common.gameplay.gene.GeneBonusData;
import com.human.common.gameplay.gene.GeneBonusDataEntry;
import com.human.common.gameplay.gene.GeneTier;
import com.human.common.gameplay.gene.Genes;
import com.just.core.functional.tuple.Tuple2;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;

import java.util.List;

/**
 * Xenomorph species gene data: every xeno shares a base set by strain and each caste adds its specialty, with values
 * derived from avp_human's gene caps via {@link GeneTier}. Facehuggers, chestbursters and eggs carry the base set;
 * queens and empresses also donate Fertility (Prime), through the queens file alone.
 */
public class GeneBonusDataSubProvider extends GeneBonusDataProvider {

    public GeneBonusDataSubProvider(FabricDataOutput output) {
        super(output);
    }

    @Override
    protected void generate() {
        add(
            AlienEntityTypeTags.ALIENS,
            List.of(
                gene(Genes.ACID_RESISTANCE, GeneTier.PRIME),
                gene(Genes.ACIDIC_BLOOD, GeneTier.PRIME),
                gene(Genes.KEEN_SENSES, GeneTier.STRONG),
                gene(Genes.NIGHT_VISION, GeneTier.STRONG),
                gene(Genes.REGENERATION, GeneTier.AVERAGE),
                gene(Genes.CORROSIVE_DAMAGE, GeneTier.STRONG)
            )
        );
        add(
            AlienEntityTypeTags.NETHER_ALIENS,
            List.of(
                gene(Genes.FIRE_RESISTANCE, GeneTier.STRONG),
                gene(Genes.COLD_RESISTANCE, GeneTier.WEAKNESS)
            )
        );
        add(
            AlienEntityTypeTags.IRRADIATED_ALIENS,
            List.of(
                gene(Genes.RADIATION_RESISTANCE, GeneTier.PRIME)
            )
        );
        add(
            AlienEntityTypeTags.ABERRANT_ALIENS,
            List.of(
                gene(Genes.RADIATION_RESISTANCE, GeneTier.WEAKNESS)
            )
        );
        add(
            AlienEntityTypeTags.DRONES,
            List.of(
                gene(Genes.STEALTH, GeneTier.STRONG)
            )
        );
        add(
            AlienEntityTypeTags.WARRIORS,
            List.of(
                gene(Genes.ATTACK_DAMAGE, GeneTier.AVERAGE),
                gene(Genes.ARMOR_PENETRATION, GeneTier.STRONG)
            )
        );
        add(
            AlienEntityTypeTags.RUNNERS,
            List.of(
                gene(Genes.MOVE_SPEED, GeneTier.STRONG)
            )
        );
        add(
            AlienEntityTypeTags.SPITTERS,
            List.of(
                topUp(Genes.CORROSIVE_DAMAGE, GeneTier.PRIME, GeneTier.STRONG)
            )
        );
        add(
            AlienEntityTypeTags.PRAETORIANS,
            List.of(
                gene(Genes.ARMOR_TOUGHNESS, GeneTier.PRIME),
                gene(Genes.ARMOR, GeneTier.AVERAGE)
            )
        );
        // The queens tag also holds the empresses, and matching files are summed, so empresses need no file of
        // their own: a second Fertility entry would give them double a Prime donor.
        add(
            AlienEntityTypeTags.QUEENS,
            List.of(
                gene(Genes.FERTILITY, GeneTier.PRIME)
            )
        );
        add(
            AlienEntityTypeTags.CRUSHERS,
            List.of(
                gene(Genes.ARMOR, GeneTier.STRONG),
                gene(Genes.KNOCKBACK_RESISTANCE, GeneTier.STRONG),
                gene(Genes.STURDINESS, GeneTier.STRONG),
                gene(Genes.KNOCKBACK, GeneTier.AVERAGE),
                gene(Genes.MAX_HEALTH, GeneTier.AVERAGE),
                gene(Genes.ARMOR_TOUGHNESS, GeneTier.AVERAGE)
            )
        );
        add(
            AlienEntityTypes.BOILER.get(),
            List.of(
                gene(Genes.ACID_VOLATILITY, GeneTier.PRIME)
            )
        );
        add(
            AlienEntityTypes.NETHER_BOILER.get(),
            List.of(
                gene(Genes.ACID_VOLATILITY, GeneTier.PRIME)
            )
        );
        add(
            AlienEntityTypes.ABERRANT_BOILER.get(),
            List.of(
                gene(Genes.ACID_VOLATILITY, GeneTier.PRIME)
            )
        );
    }

    private static Tuple2<Gene, Double> gene(Gene gene, GeneTier tier) {
        return new Tuple2<>(gene, tier.speciesValue(gene));
    }

    /**
     * Raises a gene a broader file already gives this mob up to {@code target}: files matching the same mob are summed,
     * so the narrower file carries only the difference.
     */
    private static Tuple2<Gene, Double> topUp(Gene gene, GeneTier target, GeneTier alreadyGiven) {
        return new Tuple2<>(gene, target.speciesValue(gene) - alreadyGiven.speciesValue(gene));
    }

    private void add(TagKey<EntityType<?>> entityTypeTagKey, List<Tuple2<Gene, Double>> genes) {
        add(entityTypeTagKey.location().getPath() + "_gene_bonuses", new EntityTypePredicate.Tag(entityTypeTagKey), genes);
    }

    private void add(EntityType<?> entityType, List<Tuple2<Gene, Double>> genes) {
        add(
            BuiltInRegistries.ENTITY_TYPE.getKey(entityType).getPath() + "_gene_bonuses",
            new EntityTypePredicate.Single(entityType),
            genes
        );
    }

    private void add(String name, EntityTypePredicate predicate, List<Tuple2<Gene, Double>> genes) {
        add(
            name,
            new GeneBonusData(
                predicate,
                genes.stream()
                    .map(tuple -> new GeneBonusDataEntry(tuple.v1().id(), Genes.operation(tuple.v1()), tuple.v2()))
                    .toList()
            )
        );
    }
}
