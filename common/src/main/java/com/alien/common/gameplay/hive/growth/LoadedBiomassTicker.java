package com.alien.common.gameplay.hive.growth;

import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * Periodic biomass income for loaded locations, once a second ({@link #INTERVAL_TICKS}). Whole biomass is paid and the
 * fraction is carried to the next second, so small rates (the idle bonus, a single egg) are paid at their true rate.
 * Event income (kills, resin) lives elsewhere, and claims are handled by {@link CatchUpEngine}. Bumps
 * {@code lastGrowthTick} so the unloaded catch-up doesn't count the same time again at the lower rate; while this pays,
 * the loaded catch-up skips its income.
 */
public final class LoadedBiomassTicker {

    private static final long INTERVAL_TICKS = 20L;

    /** Unpaid fraction of loaded income per location. Weak keys: a removed location drops out by itself. */
    private static final java.util.Map<HiveLocation, Double> REMAINDER = new java.util.WeakHashMap<>();

    private LoadedBiomassTicker() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    /**
     * Pays the last second at the loaded rate (whole units, fraction carried) and moves {@code lastGrowthTick} to
     * {@code currentTick} so the time isn't counted again by the unloaded formula. Time before that second that no
     * catch-up has paid yet (a player just arrived) is settled first at the unloaded rate.
     */
    public static void run(HiveLocation location, LineageFactionData lineage, long currentTick) {
        var config = HiveLocationRegistry.INSTANCE.config();
        CatchUpEngine.payUnloadedIncome(location, lineage, currentTick - INTERVAL_TICKS, false);
        // Only the part of this second not already paid by a catch-up.
        var loadedTicks = Math.max(0L, Math.min(INTERVAL_TICKS, currentTick - location.lastGrowthTick()));
        var perSec = BiomassIncome.loadedPerSecond(location, lineage, config);
        var earned = Math.max(0.0, perSec) * loadedTicks / (double) INTERVAL_TICKS
            + REMAINDER.getOrDefault(location, 0.0);
        var income = (int) Math.floor(earned);
        REMAINDER.put(location, earned - income);

        if (income > 0) {
            // Never lowers a pool banked while unloaded.
            BiomassIncome.addUpToCap(location, income, BiomassIncome.biomassCap(location, config));
        }

        // Bump the growth tick even with no income, so this time isn't later treated as unloaded.
        location.setLastGrowthTick(currentTick);
    }
}
