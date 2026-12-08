package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * Periodic biomass income for loaded locations, once a second ({@link #INTERVAL_TICKS}) so it rounds to whole biomass.
 * Event income (kills, resin) lives elsewhere, and claims are handled by {@link CatchUpEngine}. Bumps
 * {@code lastGrowthTick} so the unloaded catch-up doesn't count the same time again at the lower rate.
 */
public final class LoadedBiomassTicker {

    private static final long INTERVAL_TICKS = 20L;

    private LoadedBiomassTicker() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    /**
     * Adds one second of loaded income, rounded, and moves {@code lastGrowthTick} to {@code currentTick} so the time
     * isn't counted again by the unloaded formula.
     */
    public static void run(HiveLocation location, LineageFactionData lineage, long currentTick) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var perSec = BiomassIncome.loadedPerSecond(location, lineage, config);
        var income = (int) Math.round(perSec);

        if (income > 0) {
            // Never lowers a pool banked while unloaded.
            BiomassIncome.addUpToCap(location, income, BiomassIncome.biomassCap(location, config));
        }

        // Bump the growth tick even with no income, so this time isn't later treated as unloaded.
        location.setLastGrowthTick(currentTick);
    }
}
