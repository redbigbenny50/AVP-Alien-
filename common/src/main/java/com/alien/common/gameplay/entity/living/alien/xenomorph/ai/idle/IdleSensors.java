package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.idle;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;

public class IdleSensors {

    public static final Sensor.Mono<Xenomorph, Boolean> IS_BORED = Sensors.map(
        StateKey.sensed("is_bored"),
        // Not bored while submerged or with assigned work. Wander holds the MOVE mask, which blocks any other MOVE plan
        // (swimming, jobs); making this false invalidates a running wander so the other plan can start. Submerged, not
        // just isInWater(), so puddles don't stop wandering.
        xenomorph -> xenomorph.getXenomorphData().getTicksUntilBored() == 0
            && !com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.isSubmerged(xenomorph)
            && !hasAssignedWork(xenomorph)
    );

    /**
     * Whether this xenomorph has a concrete job, so it isn't idle however long it stands about. A running wander holds
     * the MOVE mask and blocks every job plan, so this keeps wander from being chosen at all (making it interruptible
     * caused constant re-plan churn). Party membership is left out on purpose: a mustering member has no task yet.
     */
    private static boolean hasAssignedWork(Xenomorph xenomorph) {
        if (com.alien.common.gameplay.hive.party.EggDutyGuard.isOnEggDuty(xenomorph)) {
            return true;
        }

        if (com.alien.common.gameplay.hive.party.HostCaptureTask.isCarryingHost(xenomorph)) {
            return true;
        }

        // Walking to a vent to fold into the reserve bank is leaving, not loitering.
        if (xenomorph.isMarkedForReserveReturn()) {
            return true;
        }

        // Carve crews are steered by CarveWorkers directly, not GOAP, so a wander would fight the site for the
        // navigator.
        var location = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver
            .reserveReturnLocation(xenomorph);

        if (location != null) {
            var site = location.activeCarveSite();

            if (site != null && site.hasWorker(xenomorph.getUUID())) {
                return true;
            }
        }

        return false;
    }

    private IdleSensors() {
        throw new UnsupportedOperationException();
    }
}
