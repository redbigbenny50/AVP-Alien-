package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.vent;

import com.alien.common.gameplay.entity.living.alien.xenomorph.VentBuilder;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.vent.action.CreateVentAction;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.world.level.ChunkPos;

public class VentSensors {

    private static final int VENT_COOLDOWN_IN_TICKS = 15 * 20;

    private static final int VENT_TARGET_SEARCH_RETRY_COOLDOWN_IN_TICKS = 10 * 20;

    // Frontier-vent cap: one per this many claimed chunks, so builders fall through to hauling. Counts frontier vents
    // only; structure vents come with the templates and surface vents belong to surface parties.
    private static final int VENT_CLAIMED_CHUNKS_PER_VENT = 3;

    private static final int MIN_VENTS_PER_LOCATION = 4;

    public static final Sensor.Mono<Xenomorph, Boolean> CAN_CREATE_VENT = Sensors.map(
        StateKey.sensed("can_create_vent"),
        xenomorph -> {
            if (!(xenomorph instanceof VentBuilder ventBuilder)) {
                return false;
            }

            if (xenomorph.getTarget() != null) {
                return false;
            }

            if (xenomorph.isInWater() || xenomorph.isUnderWater()) {
                return false;
            }

            var lastVent = ventBuilder.getVentData().getLastVentCreationTick();
            // A mark from before the last load (tickCount restarts at 0) counts as long past, as for lunges.
            var ticksSinceLastVent = xenomorph.tickCount < lastVent ? Long.MAX_VALUE : xenomorph.tickCount - lastVent;

            if (ticksSinceLastVent < VENT_COOLDOWN_IN_TICKS) {
                return false;
            }

            // Only build vents inside a location's territory, and not while that location is angry.
            var chunk = new ChunkPos(xenomorph.blockPosition());
            var owningLocation = HiveLocationRegistry.INSTANCE.getByChunk(
                xenomorph.level().dimension(),
                chunk
            );
            if (owningLocation == null || !owningLocation.isAlive()) {
                return false;
            }

            // Frontier vents go outside the built structure; inside it the template already provides the ducts.
            if (owningLocation.structurePieceByChunk().containsKey(chunk)) {
                return false;
            }

            // Build-free vents inside the claim are structure vents, so the frontier cap never counted them; that mode
            // has its own spacing rule. This is only the cheap hive-wide ceiling; CreateVentAction checks the exact
            // spot.
            if (com.alien.common.gameplay.hive.vent.BuildFreeVents.applies(owningLocation)) {
                if (!com.alien.common.gameplay.hive.vent.BuildFreeVents.underHiveCap(owningLocation)) {
                    return false;
                }
                var angryBar = owningLocation.bossBar();
                return angryBar == null || !angryBar.isAngry();
            }

            int ventCap = Math.max(
                MIN_VENTS_PER_LOCATION,
                owningLocation.claimedChunks().size() / VENT_CLAIMED_CHUNKS_PER_VENT
            );
            if (owningLocation.ventManager().ventCountOfKind(VentKind.FRONTIER) >= ventCap) {
                return false;
            }
            var bossBar = owningLocation.bossBar();
            return bossBar == null || !bossBar.isAngry();
        }
    );

    public static final Sensor.Mono<Xenomorph, Boolean> HAS_VENT_TARGET = Sensors.map(
        StateKey.sensed("has_vent_target"),
        xenomorph -> {
            if (!(xenomorph instanceof VentBuilder ventBuilder)) {
                return false;
            }

            var ventData = ventBuilder.getVentData();

            if (!ventData.canRetryVentTargetSearch(xenomorph.tickCount, VENT_TARGET_SEARCH_RETRY_COOLDOWN_IN_TICKS)) {
                return false;
            }

            var hasVentTarget = CreateVentAction.hasVentTarget(xenomorph);

            if (!hasVentTarget) {
                ventData.recordVentTargetSearchFailure(xenomorph.tickCount);
            }

            return hasVentTarget;
        }
    );

    private VentSensors() {
        throw new UnsupportedOperationException();
    }
}
