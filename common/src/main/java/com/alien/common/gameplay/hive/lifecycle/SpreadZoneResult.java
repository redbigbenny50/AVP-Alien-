package com.alien.common.gameplay.hive.lifecycle;

import net.minecraft.resources.ResourceLocation;

/**
 * What {@link SpreadZoneCheck} decides for a queen at a position. Pure data until {@link HiveLocationFoundingService}
 * acts on it.
 */
public sealed interface SpreadZoneResult {

    /** Found a brand-new lineage here: fresh ground, her lineage is full, or she invades a full lineage's zone. */
    record NewLineage() implements SpreadZoneResult {}

    /** Add a location to this lineage: one of hers, or another same-variant lineage that adopts her. */
    record NewLocation(ResourceLocation lineageFactionId) implements SpreadZoneResult {}

    /**
     * Founding is refused here (the surface rule, existing territory, a sleeping legacy queen, ...), with a short
     * human-readable reason.
     */
    record Blocked(String reason) implements SpreadZoneResult {}
}
