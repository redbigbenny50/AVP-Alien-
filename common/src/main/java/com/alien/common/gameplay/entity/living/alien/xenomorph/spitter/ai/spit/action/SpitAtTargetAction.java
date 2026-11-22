package com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.ai.spit.action;

import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.Spitter;
import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.SpitterSpitAttack;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import com.just.core.functional.option.Option;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.entity.LivingEntity;

public class SpitAtTargetAction {

    private static final int WIND_UP_TICKS = 10;

    /** Nov 13 - less than this far (squared, in blocks) in a tick, a spitter holding a wall or ceiling is still. */
    private static final double SURFACE_STILL_SQUARED = 0.0004;

    private static final StateKey<Integer> KEY_WIND_UP_REMAINING = StateKey.sensed("spit_wind_up_remaining");

    private static final StateKey<Boolean> KEY_HAS_FIRED = StateKey.sensed("spit_has_fired");

    private static final StateKey<Boolean> KEY_ANIMATION_STARTED = StateKey.sensed("spit_animation_started");

    public static Action.Signal perform(Action.Context<? extends Spitter> context) {
        var spitter = context.getActor();
        var worldState = context.getWorldState();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var attackTargetOption = worldState.getOrDefault(
            GOAPSensors.NEAREST_ATTACKABLE_TARGET.key(),
            Option.<LivingEntity>none()
        );

        if (attackTargetOption.isNone()) {
            return Action.Signal.ABORT;
        }

        var target = attackTargetOption.unwrap();
        var onSurface = spitter.isClimbingSurface();

        // Nov 13 - holding a wall or ceiling the BODY IS LEFT AS IT IS ([stated] "dont have them change their
        // orientation"): only the head turns, on the client, toward the target named here. See Spitter.aimFromSurface.
        if (onSurface) {
            spitter.aimFromSurface(target);
        } else {
            spitter.lookAt(EntityAnchorArgument.Anchor.EYES, target.getEyePosition());
            spitter.getLookControl().setLookAt(target);
        }

        spitter.getNavigation().stop();

        if (blackboard.getOrDefault(KEY_HAS_FIRED, false)) {
            return Action.Signal.ABORT;
        }

        // On a surface "still" is in every direction (a body still going up a wall has no sideways movement at all),
        // and is judged by where the body actually was a tick ago: a body holding a wall is kept pressed to it, so its
        // velocity is not always nothing while it is going nowhere.
        var isStationary = onSurface
            ? spitter.position().distanceToSqr(spitter.xo, spitter.yo, spitter.zo) < SURFACE_STILL_SQUARED
            : spitter.getDeltaMovement().horizontalDistanceSqr() < 0.001;

        if (!isStationary) {
            return Action.Signal.CONTINUE;
        }

        var windUpRemaining = blackboard.getOrDefault(KEY_WIND_UP_REMAINING, WIND_UP_TICKS);

        if (!blackboard.getOrDefault(KEY_ANIMATION_STARTED, false)) {
            spitter.startAttack(Spitter.SPIT, target);
            blackboard.set(KEY_ANIMATION_STARTED, true);
        }

        if (windUpRemaining > 0) {
            blackboard.set(KEY_WIND_UP_REMAINING, windUpRemaining - 1);
            return Action.Signal.CONTINUE;
        }

        SpitterSpitAttack.shootAtTarget(spitter, target);
        blackboard.set(KEY_HAS_FIRED, true);

        return Action.Signal.ABORT;
    }

    private SpitAtTargetAction() {
        throw new UnsupportedOperationException();
    }
}
