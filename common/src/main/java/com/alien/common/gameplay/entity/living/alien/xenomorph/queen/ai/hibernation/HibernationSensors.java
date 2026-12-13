package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.hibernation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager.HibernationActivity;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;

/**
 * Sensors for hibernation. Of the three {@link HibernationActivity} sub-states, ASLEEP and RETURNING get a sensor;
 * DEFENDING has none, so her normal combat/idle AI runs. Both are false when the lifecycle system is disabled, she is
 * irradiated, or she is not a queen in HIBERNATION.
 */
public final class HibernationSensors {

    public static final Sensor.Mono<Xenomorph, Boolean> IS_ASLEEP = Sensors.map(
        StateKey.sensed("hibernation_is_asleep"),
        xenomorph -> isInActivity(xenomorph, HibernationActivity.ASLEEP)
    );

    public static final Sensor.Mono<Xenomorph, Boolean> IS_RETURNING = Sensors.map(
        StateKey.sensed("hibernation_is_returning"),
        xenomorph -> isInActivity(xenomorph, HibernationActivity.RETURNING)
    );

    public static boolean isInActivity(Xenomorph xenomorph, HibernationActivity activity) {
        if (!QueenLifecyclePhaseManager.isEnabled() || !(xenomorph instanceof Queen queen)) {
            return false;
        }
        // An irradiated queen has no front-end (QueenLifecyclePhaseManager.tick ends it), so she never sleeps.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
            return false;
        }
        var manager = queen.getLifecyclePhaseManager();
        return manager.getPhase() == QueenLifecyclePhase.HIBERNATION
            && manager.getHibernationActivity() == activity;
    }

    private HibernationSensors() {
        throw new UnsupportedOperationException();
    }
}
