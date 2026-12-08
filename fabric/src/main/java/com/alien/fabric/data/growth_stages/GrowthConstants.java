package com.alien.fabric.data.growth_stages;

import java.util.concurrent.TimeUnit;

public class GrowthConstants {

    /**
     * Chestburster stage: 2.5 minutes (3000 ticks). This stage is shared by every embryo from any host; castes only
     * diverge at the adolescent step, so every caste pays it. A drone reaches adulthood in 3000 + 3000 = 6000 ticks.
     */
    public static final int CHESTBURSTER_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) / 2 * 20;

    /**
     * The drone's adolescent stage, 2.5 minutes (3000 ticks): the fallback for any host that isn't a runner host or a
     * llama. Runners and spitters take {@code / 2} of this (1500), so they stay proportionally faster when it is
     * retuned.
     */
    public static final int ADOLESCENT_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) / 2 * 20;

    /**
     * The predalien grows on its own clock: 5 minutes a stage. Separate so retuning the xenomorph ladder doesn't retune
     * it.
     */
    public static final int PREDALIEN_CHESTBURSTER_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) * 20;

    public static final int PREDALIEN_ADOLESCENT_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) * 20;

    public static final int DRONE_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(10) * 20;

    public static final int WARRIOR_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(15) * 20;

    public static final int PRAETORIAN_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(20) * 20;

    public static final int ROYAL_ADOLESCENT_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) * 20;

    public static final int ROYAL_CHESTBURSTER_GROWTH_TIME_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(5) * 20;
}
