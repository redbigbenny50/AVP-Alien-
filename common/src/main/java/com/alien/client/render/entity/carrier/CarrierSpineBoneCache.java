package com.alien.client.render.entity.carrier;

import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where each carrier's spine bones were on its last render, for the facehuggers riding it. The arrays are reused frame
 * to frame, and entries for carriers that are gone are swept out once a second.
 */
public class CarrierSpineBoneCache {

    public record SpineData(
        Vector3d[] modelPositions,
        Vector3f[] rotations
    ) {}

    private static final Map<Integer, SpineData> CACHE = new ConcurrentHashMap<>();

    private static long lastSweepTick = Long.MIN_VALUE / 2;

    private static java.lang.ref.WeakReference<net.minecraft.client.multiplayer.ClientLevel> sweptLevel =
        new java.lang.ref.WeakReference<>(null);

    /** This carrier's arrays to fill in place, made the first time; the vectors in them are reused too. */
    public static SpineData getOrCreate(int entityId, int count) {
        sweep();
        return CACHE.computeIfAbsent(entityId, $ -> new SpineData(new Vector3d[count], new Vector3f[count]));
    }

    public static @Nullable SpineData get(int entityId) {
        return CACHE.get(entityId);
    }

    public static void remove(int entityId) {
        CACHE.remove(entityId);
    }

    /** Drops entries for carriers no longer in the world (dead, unloaded), and everything when the world changes. */
    private static void sweep() {
        var level = net.minecraft.client.Minecraft.getInstance().level;

        if (level == null) {
            CACHE.clear();
            return;
        }

        if (sweptLevel.get() != level) {
            sweptLevel = new java.lang.ref.WeakReference<>(level);
            CACHE.clear();
            lastSweepTick = level.getGameTime();
            return;
        }

        var now = level.getGameTime();

        if (now - lastSweepTick < 20L && now >= lastSweepTick) {
            return;
        }

        lastSweepTick = now;
        CACHE.keySet().removeIf(id -> level.getEntity(id) == null);
    }
}
