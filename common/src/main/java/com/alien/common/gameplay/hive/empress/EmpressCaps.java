package com.alien.common.gameplay.hive.empress;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * One rule for every ceiling an empress raises: a flat percentage on the base cap. Covers the member cap and every
 * per-caste {@code max_entity_count_in_location} purchase condition, so a cap added later scales for free. The
 * harbinger cap is not routed here: it is one per raid chamber, and an empress raises it by adding a chamber.
 */
public final class EmpressCaps {

    private EmpressCaps() {}

    /**
     * {@code baseCap} for an ordinary hive, or the raised ceiling under empress influence. Never less than the base.
     */
    public static int scale(HiveLocation location, int baseCap) {
        if (!location.isEmpressInfluenced()) {
            return baseCap;
        }
        var percent = HiveLocationRegistry.INSTANCE.config().empressCapPercent();
        return Math.max(baseCap, (int) Math.round(baseCap * (percent / 100.0D)));
    }

    /**
     * A party's size ceiling: {@code baseCap} for an ordinary hive. Under empress influence, {@code empressCap} when it
     * is set (above 0), else the base raised by {@code empressCapPercent} as {@link #scale} does. Never less than the
     * base.
     */
    public static int partyCap(HiveLocation location, int baseCap, int empressCap) {
        if (!location.isEmpressInfluenced()) {
            return baseCap;
        }
        return empressCap > 0 ? Math.max(baseCap, empressCap) : scale(location, baseCap);
    }
}
