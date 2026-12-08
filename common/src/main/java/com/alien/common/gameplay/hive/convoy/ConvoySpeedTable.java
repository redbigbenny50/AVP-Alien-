package com.alien.common.gameplay.hive.convoy;

import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.world.entity.EntityType;

/**
 * Convoy speed: {@link HiveConfig#convoySpeedBlocksPerSecond()} times the slowest unit's multiplier (drones/runners
 * 1.5, warriors/prowlers 1.0, praetorians/crushers 0.6, queens/empresses 0.5) times the convoy type's (reinforcement
 * 1.0, migration 0.7, raid 1.5). Castes are matched by tag.
 */
public final class ConvoySpeedTable {

    private ConvoySpeedTable() {}

    public static double blocksPerTick(Convoy convoy, HiveConfig config) {
        var slowestMultiplier = slowestContribution(convoy.composition());
        var typeMultiplier = typeMultiplier(convoy);
        var blocksPerSecond = config.convoySpeedBlocksPerSecond() * slowestMultiplier * typeMultiplier;
        return blocksPerSecond / 20.0;
    }

    private static double slowestContribution(EntityReserves composition) {
        var slowest = Double.MAX_VALUE;
        var seenAny = false;

        for (var entityType : composition.getAvailableEntityTypes()) {
            var contribution = contributionFor(entityType);
            if (contribution < slowest) {
                slowest = contribution;
                seenAny = true;
            }
        }

        return seenAny ? slowest : 1.0;
    }

    private static double contributionFor(EntityType<?> type) {
        if (type.is(AlienEntityTypeTags.EMPRESSES) || type.is(AlienEntityTypeTags.QUEENS)) {
            return 0.5;
        }
        if (type.is(AlienEntityTypeTags.PRAETORIANS) || type.is(AlienEntityTypeTags.CRUSHERS)) {
            return 0.6;
        }
        if (type.is(AlienEntityTypeTags.WARRIORS) || type.is(AlienEntityTypeTags.PROWLERS)) {
            return 1.0;
        }
        if (type.is(AlienEntityTypeTags.DRONES) || type.is(AlienEntityTypeTags.RUNNERS)) {
            return 1.5;
        }
        return 1.0;
    }

    private static double typeMultiplier(Convoy convoy) {
        if (convoy instanceof Convoy.Reinforcement) {
            return 1.0;
        }
        if (convoy instanceof Convoy.Migration) {
            return 0.7; // hauling everything, slower
        }
        if (convoy instanceof Convoy.Raid) {
            return 1.5; // chasing, faster
        }
        return 1.0;
    }
}
