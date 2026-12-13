package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.core.BlockPos;
import org.jetbrains.annotations.Nullable;

/**
 * Sensors for the location-phase dig to the anchor. Like {@code FoundingMoveSensors}, but before founding, so the
 * anchor comes from the queen's {@link QueenLifecyclePhaseManager} rather than a {@code HiveLocation}.
 * {@link #IS_LOCATING} is the on/off switch (a never-founded queen in {@link QueenLifecyclePhase#LOCATION} with an
 * anchor); {@link #IS_AT_ANCHOR} is true within a small 3D radius of it.
 */
public final class LocationMoveSensors {

    /** 3D arrival radius (blocks) around the committed anchor. */
    private static final double AT_ANCHOR_RADIUS = 2.0;

    private static final double AT_ANCHOR_RADIUS_SQ = AT_ANCHOR_RADIUS * AT_ANCHOR_RADIUS;

    public static final Sensor.Mono<Xenomorph, Boolean> IS_LOCATING = Sensors.map(
        StateKey.sensed("location_move_is_locating"),
        xenomorph -> locationAnchorOrNull(xenomorph) != null
    );

    public static final Sensor.Mono<Xenomorph, Boolean> IS_AT_ANCHOR = Sensors.map(
        StateKey.sensed("location_move_at_anchor"),
        LocationMoveSensors::isAtAnchor
    );

    /**
     * The queen's committed location-phase anchor, or null if it isn't a queen in the LOCATION phase (or the front-end
     * is disabled, or she is irradiated).
     */
    public static @Nullable BlockPos locationAnchorOrNull(Xenomorph xenomorph) {
        if (!QueenLifecyclePhaseManager.isEnabled() || !(xenomorph instanceof Queen queen)) {
            return null;
        }

        // A bound or inhibited queen does not locate or dig, nor during her release grace outside a hive's slab (5
        // minutes; QueenCaptivity).
        if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.blocksFrontEnd(queen)) {
            return null;
        }

        // An irradiated queen never locates or digs (QueenLifecyclePhaseManager.tick ends her front-end).
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
            return null;
        }

        var manager = queen.getLifecyclePhaseManager();
        if (manager.getPhase() != QueenLifecyclePhase.LOCATION) {
            return null;
        }
        return manager.getAnchor();
    }

    private static boolean isAtAnchor(Xenomorph xenomorph) {
        var anchor = locationAnchorOrNull(xenomorph);
        if (anchor == null) {
            return false;
        }

        var dx = xenomorph.getX() - (anchor.getX() + 0.5);
        var dy = xenomorph.getY() - anchor.getY();
        var dz = xenomorph.getZ() - (anchor.getZ() + 0.5);
        return (dx * dx + dy * dy + dz * dz) <= AT_ANCHOR_RADIUS_SQ;
    }

    private LocationMoveSensors() {
        throw new UnsupportedOperationException();
    }
}
