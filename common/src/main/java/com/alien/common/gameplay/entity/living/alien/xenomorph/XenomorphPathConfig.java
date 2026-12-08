package com.alien.common.gameplay.entity.living.alien.xenomorph;

public record XenomorphPathConfig(
    int entityWidth,
    int entityHeight,
    boolean canOpenDoors,
    int crawlHeight,
    WaterAffinity waterAffinity
) {

    /**
     * How a caste treats water: a three-way dial rather than a boolean, so an aquatic caste can prefer it. This is the
     * pathing half only (whether the navigator will route through water); actively leaving or returning to water is a
     * GOAP goal. With AVOID the navigator won't route a juvenile out of water, so the GOAP action is what rescues it.
     */
    public enum WaterAffinity {

        /**
         * Will not path through water at all, like the enderman's {@code PathType.WATER} malus. Used by chestbursters.
         */
        AVOID,

        /** Every caste that shipped before this dial existed. Full water pathing. */
        NEUTRAL,

        /**
         * Reserved for the aquatic caste. Paths through water like NEUTRAL; the preference itself belongs in its GOAP
         * graph and swim movement, not here.
         */
        PREFER
    }

    public XenomorphPathConfig(int entityWidth, int entityHeight, boolean canOpenDoors, int crawlHeight) {
        this(entityWidth, entityHeight, canOpenDoors, crawlHeight, WaterAffinity.NEUTRAL);
    }

    public XenomorphPathConfig(int entityWidth, int entityHeight, boolean canOpenDoors) {
        this(entityWidth, entityHeight, canOpenDoors, 1);
    }

    /** This config with a different water affinity, so a caste can reuse a preset and only change the water. */
    public XenomorphPathConfig withWaterAffinity(WaterAffinity affinity) {
        return new XenomorphPathConfig(entityWidth, entityHeight, canOpenDoors, crawlHeight, affinity);
    }

    public static final XenomorphPathConfig SMALL_DOOR = new XenomorphPathConfig(1, 1, true);

    public static final XenomorphPathConfig MEDIUM_DOOR = new XenomorphPathConfig(1, 2, true);

    public static final XenomorphPathConfig MEDIUM_TALL = new XenomorphPathConfig(1, 3, true);

    public static final XenomorphPathConfig LARGE = new XenomorphPathConfig(1, 4, false);

    public static final XenomorphPathConfig LARGE_DOOR = new XenomorphPathConfig(1, 4, true);

    public static final XenomorphPathConfig WIDE = new XenomorphPathConfig(2, 2, false);

    /**
     * Queen and empress only, sized to their shared 2.6 x 5.5 hitbox so the navigator doesn't drive their heads through
     * 4-high ceilings. crawlHeight 3: crawling scales height by {@code UNDERWATER_HEIGHT_SCALE} (0.4), so a crawling
     * royal is 2.2 tall and still gets through 3- or 4-high gaps in her own hive.
     */
    public static final XenomorphPathConfig WIDE_TALL = new XenomorphPathConfig(3, 6, false, 3);

    /**
     * The harbinger (2.6 x 2.6 x 5.5 hitbox) needs a 3-wide, 6-high column. crawlHeight is 3 rather than 1: a crawling
     * harbinger is still 2.2 tall ({@code ceil(height * 0.4)}), so she fits a 3-high doorway but not a 1-high gap.
     */
    public static final XenomorphPathConfig HUGE = new XenomorphPathConfig(3, 6, false, 3);
}
