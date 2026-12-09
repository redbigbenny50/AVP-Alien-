package com.alien.client.render;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-queen client cache of the three shackle bones' live world positions, published each frame by
 * {@code ShackleAnchorLayer} and read by {@code AnchorBlockEntityRenderer} so capture chains attach to the actual
 * animated shackle points and follow the queen through movement and attacks. Keyed by network entity id; values are
 * absolute world coordinates (BLib's {@code AzBone.getWorldPosition()} already folds in the entity position).
 */
public final class QueenShackleAnchorCache {

    public static final int LEFT_ARM = 0;

    public static final int RIGHT_ARM = 1;

    public static final int NECK = 2;

    /** A queen not drawn for this long (off screen, gone, or from another world) no longer anchors chains. */
    private static final long STALE_MILLIS = 1000L;

    private static final Map<Integer, Entry> CACHE = new ConcurrentHashMap<>();

    private static long lastPruneMillis;

    private static final class Entry {

        private final Vec3[] positions = new Vec3[3];

        private long drawnAtMillis;
    }

    private QueenShackleAnchorCache() {}

    /** Store {@code worldPos} for one shackle bone of the queen with this network id. */
    public static void put(int entityId, int boneIndex, Vec3 worldPos) {
        var now = net.minecraft.Util.getMillis();
        var entry = CACHE.computeIfAbsent(entityId, k -> new Entry());
        entry.positions[boneIndex] = worldPos;
        entry.drawnAtMillis = now;

        // Now and then, forget queens that stopped being drawn.
        if (now - lastPruneMillis > 10_000L) {
            lastPruneMillis = now;
            CACHE.values().removeIf(old -> now - old.drawnAtMillis > STALE_MILLIS);
        }
    }

    /** Latest world position of a shackle bone, or {@code null} if the queen has not been rendered recently. */
    @Nullable
    public static Vec3 get(int entityId, int boneIndex) {
        var entry = CACHE.get(entityId);

        if (entry == null || net.minecraft.Util.getMillis() - entry.drawnAtMillis > STALE_MILLIS) {
            return null;
        }

        return entry.positions[boneIndex];
    }

    public static void clear(int entityId) {
        CACHE.remove(entityId);
    }
}
