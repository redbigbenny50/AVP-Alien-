package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.anchor_break;

import com.alien.common.gameplay.block.entity.capture.anchor.AnchorIndex;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

/**
 * GOAP state for anchor demolition: is there a capture anchor in our own hive worth tearing down. Only the royal
 * defenders (praetorians and crushers) get this; the queen can't free herself, which is the point of a capture.
 */
public final class AnchorBreakSensors {

    private AnchorBreakSensors() {}

    /** How far a defender will go out of its way for an anchor. */
    public static final double ANCHOR_SEARCH_RADIUS = 32.0;

    /** How long a defender skips an anchor it could not path to, so it does not re-pick it on every re-plan. */
    private static final long UNREACHABLE_ANCHOR_COOLDOWN_TICKS = 200L;

    /**
     * Per defender: anchors it recently failed to reach, with the game time each may be tried again. Weak keys, so a
     * dead or unloaded defender drops out. Server thread only.
     */
    private static final java.util.Map<Xenomorph, java.util.Map<BlockPos, Long>> UNREACHABLE =
        new java.util.WeakHashMap<>();

    /** Called when a defender cannot path to an anchor: it skips that anchor for a while. */
    public static void noteUnreachable(Xenomorph xenomorph, BlockPos anchor) {
        UNREACHABLE.computeIfAbsent(xenomorph, key -> new java.util.HashMap<>())
            .put(anchor.immutable(), xenomorph.level().getGameTime() + UNREACHABLE_ANCHOR_COOLDOWN_TICKS);
    }

    private static boolean isRecentlyUnreachable(Xenomorph xenomorph, BlockPos anchor) {
        var failed = UNREACHABLE.get(xenomorph);
        if (failed == null) {
            return false;
        }
        var now = xenomorph.level().getGameTime();
        failed.values().removeIf(until -> now >= until);
        if (failed.isEmpty()) {
            UNREACHABLE.remove(xenomorph);
            return false;
        }
        return failed.containsKey(anchor);
    }

    public static final Sensor.Mono<Xenomorph, Boolean> HAS_TARGET_ANCHOR = Sensors.map(
        StateKey.sensed("has_target_anchor"),
        xenomorph -> findAnchor(xenomorph) != null
    );

    /**
     * The nearest loaded anchor inside this defender's own hive claim that it has not just failed to reach, or null.
     * Anchors out in the world are none of the hive's business; one planted in its territory threatens the queen.
     */
    @Nullable
    public static BlockPos findAnchor(Xenomorph xenomorph) {
        var level = xenomorph.level();
        if (level.isClientSide) {
            return null;
        }
        var dimension = level.dimension();
        var location = HiveLocationRegistry.INSTANCE.getByChunk(dimension, xenomorph.chunkPosition());
        if (location == null) {
            return null;
        }
        // Only its own lineage's claim: standing in a rival's territory (war, raid, migration) must not let it free
        // that hive's captured queen.
        var ownLineage = com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.lineageOf(xenomorph.getUUID());
        if (ownLineage == null || !ownLineage.equals(location.lineageFactionId())) {
            return null;
        }
        var claimed = location.claimedChunks();
        if (claimed.isEmpty()) {
            return null;
        }
        return AnchorIndex.nearest(
            level,
            xenomorph.blockPosition(),
            ANCHOR_SEARCH_RADIUS,
            pos -> claimed.contains(new ChunkPos(pos)) && !isRecentlyUnreachable(xenomorph, pos)
        );
    }
}
