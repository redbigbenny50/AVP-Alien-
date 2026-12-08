package com.alien.common.gameplay.entity.living.alien.xenomorph.ai;

import com.blib.mod.common.registry.init.BLibGameRules;
import net.minecraft.world.level.Level;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Supplier;

/**
 * A short-lived memo for the expensive part of a sensor (an entity query or block scan), never a whole sensor. Unlike
 * {@code Sensors.every}, the sensor's live guards still run every tick. Nothing here feeds a navigator, so a memoised
 * value can only delay a decision by its window. Follows BLib's {@code blibGoapSensingOptimizations} game rule (off =
 * always fresh). Keys are held weakly.
 */
public final class SensorMemo<K, V> {

    private record Entry<V>(
        long tick,
        V value
    ) {}

    private final Map<K, Entry<V>> entries = Collections.synchronizedMap(new WeakHashMap<>());

    private final int ticks;

    public SensorMemo(int ticks) {
        this.ticks = Math.max(1, ticks);
    }

    /** The value computed within the last {@code ticks} game ticks for {@code key}, or a fresh one. */
    public V get(K key, Level level, Supplier<V> compute) {
        if (!level.getGameRules().getBoolean(BLibGameRules.GOAP_SENSING_OPTIMIZATIONS)) {
            return compute.get();
        }
        var now = level.getGameTime();
        var entry = entries.get(key);
        if (entry != null && now - entry.tick() >= 0 && now - entry.tick() < ticks) {
            return entry.value();
        }
        var value = compute.get();
        entries.put(key, new Entry<>(now, value));
        return value;
    }
}
