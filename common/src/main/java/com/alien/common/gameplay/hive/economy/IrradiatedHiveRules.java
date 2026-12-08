package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienEntityTypeTags;

/**
 * The one place that answers "is this hive irradiated, and what does that forbid", so the subsystems a conversion
 * switches off don't each check the variant. A converted hive's jelly is never topped up; biomass still comes from
 * kills. It cannot make new members (its entry castes need chestbursters), so every purchase is a promotion at a flat
 * cost and headcount only falls.
 */
public final class IrradiatedHiveRules {

    /** Promoting a reserve member costs 1 biomass + 1 jelly, whatever the caste. */
    public static final int PROMOTION_BIOMASS_COST = 1;

    public static final int PROMOTION_JELLY_COST = 1;

    private IrradiatedHiveRules() {
        throw new UnsupportedOperationException();
    }

    public static boolean isIrradiated(HiveLocation location) {
        return location.lineageVariantOrNull() == AlienVariant.IRRADIATED;
    }

    /**
     * Whether this alien belongs to the irradiated strain. The entity-side companion to {@link #isIrradiated}, for the
     * queen rules where there may be no location to ask.
     */
    public static boolean isIrradiated(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        return alien.getVariant() == AlienVariant.IRRADIATED;
    }

    /**
     * How many harbingers a hive may hold: one per raid chamber (a base hive has one; an empress-influenced blueprint
     * adds a second). Applies to every hive, not just irradiated ones.
     */
    public static int harbingerCap(HiveLocation location) {
        var chambers = 0;

        for (var piece : location.structurePieceByChunk().values()) {
            if (piece.contains("chamber_raid")) {
                chambers++;
            }
        }

        return Math.max(1, chambers);
    }

    /**
     * Whether a converted hive may make this purchase: promotions only. Purchases that consume an ovomorph or nothing
     * are births, which this strain cannot have, and allowing them would pour a finite jelly pool into an unbounded
     * population.
     */
    public static boolean allowsPurchase(HiveUnitPurchase purchase) {
        if (purchase.inputEntities().isEmpty()) {
            return false;
        }

        for (var input : purchase.inputEntities()) {
            if (input.entity().is(AlienEntityTypeTags.OVOMORPHS)) {
                return false;
            }
        }

        return true;
    }
}
