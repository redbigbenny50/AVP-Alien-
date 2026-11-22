package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge.action;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge.LungeSensors;
import com.alien.common.registry.init.AlienSoundEvents;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import com.just.core.functional.option.Option;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.entity.LivingEntity;

public class XenomorphLungeAction {

    private static final StateKey<Boolean> KEY_HAS_LUNGED = StateKey.sensed("xeno_has_lunged");

    private static final StateKey<Integer> KEY_WIND_UP_TICKS_REMAINING = StateKey.sensed("xeno_wind_up_ticks_remaining");

    private static final int LUNGE_WIND_UP_TICKS = 10;

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var worldState = context.getWorldState();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var attackTargetOption = worldState.getOrDefault(GOAPSensors.NEAREST_ATTACKABLE_TARGET.key(), Option.<LivingEntity>none());

        if (attackTargetOption.isNone()) {
            return Action.Signal.ABORT;
        }

        var attackTarget = attackTargetOption.unwrap();

        if (!xenomorph.onGround() || !LungeSensors.hasRequiredLegs(xenomorph)) {
            return Action.Signal.ABORT;
        }

        xenomorph.lookAt(EntityAnchorArgument.Anchor.EYES, attackTarget.getEyePosition());
        xenomorph.getLookControl().setLookAt(attackTarget);

        var windUpTicksRemaining = blackboard.getOrDefault(KEY_WIND_UP_TICKS_REMAINING, LUNGE_WIND_UP_TICKS);

        if (xenomorph.getLastHurtByMobTimestamp() > 0 && xenomorph.tickCount - xenomorph.getLastHurtByMobTimestamp() < 20) {
            windUpTicksRemaining = 0;
        }

        if (windUpTicksRemaining > 0) {
            windUpTicksRemaining--;
            blackboard.set(KEY_WIND_UP_TICKS_REMAINING, windUpTicksRemaining);
            xenomorph.getNavigation().stop();
            return Action.Signal.CONTINUE;
        }

        var hasLunged = blackboard.getOrDefault(KEY_HAS_LUNGED, false);

        if (!hasLunged) {
            // Nov 10 - a launch aimed to LAND on the target under gravity and drag (see LeapTrajectory), not a fifth of
            // the distance per tick straight at it, which flew far past - 50 blocks up a tower at its worst.
            var vectorDifference = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge.LeapTrajectory
                .launchVelocity(xenomorph, attackTarget);

            // Nov 9 - a lunge from a wall or ceiling lets go first; otherwise the climb would hold it in place.
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(xenomorph);
            // Nov 10 - /blib debug climbing: a lunge is often what a "launch" or a body "crawling on air" really was.
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(
                xenomorph,
                "LUNGE launched (velocity " + String.format("%.2f,%.2f,%.2f", vectorDifference.x, vectorDifference.y, vectorDifference.z)
                    + ")"
            );
            xenomorph.setDeltaMovement(vectorDifference.x, vectorDifference.y, vectorDifference.z);

            xenomorph.playSound(
                AlienSoundEvents.ENTITY_XENOMORPH_LUNGE.get(),
                1.0F,
                (xenomorph.getRandom().nextFloat() - xenomorph.getRandom().nextFloat()) * 0.2F + 1.0F
            );
            xenomorph.isLunging.set(true);
            xenomorph.getXenomorphData().setLastLungeTick(xenomorph.tickCount);
            blackboard.set(KEY_HAS_LUNGED, true);
        }

        return Action.Signal.CONTINUE;
    }

    private XenomorphLungeAction() {
        throw new UnsupportedOperationException();
    }
}
