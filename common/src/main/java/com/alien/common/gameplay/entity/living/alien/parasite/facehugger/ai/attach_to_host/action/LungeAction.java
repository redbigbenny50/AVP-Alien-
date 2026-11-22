package com.alien.common.gameplay.entity.living.alien.parasite.facehugger.ai.attach_to_host.action;

import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import com.just.core.functional.option.Option;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.entity.LivingEntity;

public class LungeAction {

    private static final StateKey<Boolean> KEY_HAS_LUNGED = StateKey.sensed("has_lunged");

    private static final StateKey<Integer> KEY_WIND_UP_TICKS_REMAINING = StateKey.sensed("wind_up_ticks_remaining");

    private static final int LUNGE_WIND_UP_TICKS = 10;

    public static Action.Signal perform(Action.Context<? extends Facehugger> context) {
        var facehugger = context.getActor();
        var worldState = context.getWorldState();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var attackTargetOption = worldState.getOrDefault(GOAPSensors.NEAREST_ATTACKABLE_TARGET.key(), Option.<LivingEntity>none());

        if (attackTargetOption.isNone()) {
            return Action.Signal.ABORT;
        }

        var attackTarget = attackTargetOption.unwrap();

        if (!facehugger.onGround()) {
            return Action.Signal.ABORT;
        }

        // Look at the target.
        facehugger.lookAt(EntityAnchorArgument.Anchor.EYES, attackTarget.getEyePosition());
        facehugger.getLookControl().setLookAt(attackTarget);

        // Wind-up phase: pause before lunging.
        var windUpTicksRemaining = blackboard.getOrDefault(KEY_WIND_UP_TICKS_REMAINING, LUNGE_WIND_UP_TICKS);

        // If recently hurt or target is moving away, skip wind-up.
        if (facehugger.getLastHurtByMobTimestamp() > 0 && facehugger.tickCount - facehugger.getLastHurtByMobTimestamp() < 20) {
            windUpTicksRemaining = 0;
        }

        if (windUpTicksRemaining > 0) {
            windUpTicksRemaining--;
            blackboard.set(KEY_WIND_UP_TICKS_REMAINING, windUpTicksRemaining);
            facehugger.getNavigation().stop();
            return Action.Signal.CONTINUE;
        }

        // Perform the lunge.
        var hasLunged = blackboard.getOrDefault(KEY_HAS_LUNGED, false);

        if (!hasLunged) {
            // Nov 10 - a launch aimed to LAND on the target under gravity and drag (see LeapTrajectory), not a fifth of
            // the distance per tick straight at it, which flew far past - 50 blocks up a tower at its worst.
            var vectorDifference = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge.LeapTrajectory
                .launchVelocity(facehugger, attackTarget);

            // Nov 9 - a pounce from a wall or ceiling lets go first; otherwise the climb would hold it in place.
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(facehugger);
            // Nov 10 - /blib debug climbing: the leap is often what a "launch" really was.
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(
                facehugger,
                "LEAP launched (velocity " + String.format("%.2f,%.2f,%.2f", vectorDifference.x, vectorDifference.y, vectorDifference.z)
                    + ")"
            );
            facehugger.setDeltaMovement(vectorDifference.x, vectorDifference.y, vectorDifference.z);

            facehugger.isLunging.set(true);
            blackboard.set(KEY_HAS_LUNGED, true);
        }

        return Action.Signal.CONTINUE;
    }
}
