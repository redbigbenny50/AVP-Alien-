package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import org.jetbrains.annotations.Nullable;

/**
 * Sensors for a founding queen walking to and holding near her hive {@link HiveLocation#centerPos()} while her biomass
 * fills, so the commit's snap-to-center teleport becomes a no-op backstop. {@link #IS_FOUNDING} is the on/off switch;
 * {@link #IS_AT_CENTER} uses a small radius that still lands inside the commit's 3x3-chunk {@code isNearHiveCenter}
 * gate. The location is found by founder UUID, not chunk, so she can find her way home after being knocked out of her
 * claim.
 */
public final class FoundingMoveSensors {

    /**
     * Master toggle. When false, {@link #foundingLocationOrNull} always returns null, so the goal and action drop out
     * of GOAP and the snap-to-center backstop still fires.
     */
    private static final boolean ENABLED = true;

    /** Horizontal distance (blocks) from {@code centerPos} that counts as "at center". */
    private static final double AT_CENTER_RADIUS = 2.5;

    private static final double AT_CENTER_RADIUS_SQ = AT_CENTER_RADIUS * AT_CENTER_RADIUS;

    public static final Sensor.Mono<Xenomorph, Boolean> IS_FOUNDING = Sensors.map(
        StateKey.sensed("founding_move_is_founding"),
        xenomorph -> foundingLocationOrNull(xenomorph) != null
    );

    public static final Sensor.Mono<Xenomorph, Boolean> IS_AT_CENTER = Sensors.map(
        StateKey.sensed("founding_move_at_center"),
        FoundingMoveSensors::isAtFoundingCenter
    );

    /** Whether the navigate-to-center behaviour is active at all. Single hook for a future config/condition gate. */
    public static boolean isEnabled() {
        return ENABLED;
    }

    /**
     * The location this entity is founding (it is the founder and the location is not yet reproductive), or null.
     * Looked up by founder UUID so it works outside her claim; null when the behaviour is disabled.
     */
    public static @Nullable HiveLocation foundingLocationOrNull(Xenomorph xenomorph) {
        if (!isEnabled()) {
            return null;
        }

        // A chained or inhibited queen doesn't found; a captive whose chains broke stays inhibited until freed.
        if (xenomorph instanceof Queen queen && com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)) {
            return null;
        }

        var dimension = xenomorph.level().dimension();
        var founderId = xenomorph.getUUID();

        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(founderId)) {
            if (
                location.isAlive()
                    && founderId.equals(location.founderId())
                    && (!location.reproductiveEstablished() || isSacklessBuildFreeRuler(xenomorph, location))
                    && location.dimension().equals(dimension)
            ) {
                return location;
            }
        }
        return null;
    }

    /**
     * Build-free: a seated queen with no eggsack walks home to her throne. The ovipositor only forms within one chunk
     * of the hive centre, and in build-free a queen can take an empty throne from anywhere in the claim (see
     * {@code BuildFreeVacantThrone}). The goal reading this stands down whenever she has a target.
     */
    private static boolean isSacklessBuildFreeRuler(Xenomorph xenomorph, HiveLocation location) {
        // The location being checked, not foundingLocationOrNull: that calls back here, which recursed without end
        // (a server crash) for any established queen without her sack.
        return xenomorph instanceof Queen queen
            && !queen.hasOvipositor()
            && com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
    }

    private static boolean isAtFoundingCenter(Xenomorph xenomorph) {
        var location = foundingLocationOrNull(xenomorph);
        if (location == null) {
            return false;
        }

        var center = location.centerPos();
        var dx = xenomorph.getX() - (center.getX() + 0.5);
        var dz = xenomorph.getZ() - (center.getZ() + 0.5);
        return (dx * dx + dz * dz) <= AT_CENTER_RADIUS_SQ;
    }

    private FoundingMoveSensors() {
        throw new UnsupportedOperationException();
    }
}
