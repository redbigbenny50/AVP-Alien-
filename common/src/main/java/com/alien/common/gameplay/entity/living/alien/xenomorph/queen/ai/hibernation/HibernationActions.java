package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.hibernation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import net.minecraft.world.phys.Vec3;

/**
 * Hibernation actions. {@link #HIBERNATE_HOLD} keeps her still at the anchor while asleep; the pose is played
 * client-side by {@code QueenAnimator} from the synced hibernating flag. {@link #HIBERNATE_RETURN} walks her back to
 * the anchor after a disturbance, re-anchoring where she stands if there is no route. Threats are handled by the phase
 * manager switching her to defend, which ends the return.
 */
public final class HibernationActions {

    /** Negative so the planner prefers the hibernation behaviours over idle wandering. */
    private static final float COST = -1.0F;

    /** Normal walking pace back to the anchor. */
    private static final double RETURN_WALK_SPEED = 1.0;

    public static final Action<Xenomorph> HIBERNATE_HOLD = BLibAction.<Xenomorph>builder("HibernateHoldAction")
        .addMasks(ActionMasks.MOVE, ActionMasks.LOOK)
        .addPrecondition(HibernationSensors.IS_ASLEEP.key(), Expressions.Boolean.isTrue())
        .addEffect(HibernationSensors.IS_ASLEEP.key().asDerived(), false)
        .withCost(COST)
        .withPerformCallback(context -> {
            var actor = context.getActor();
            actor.setDeltaMovement(Vec3.ZERO);
            actor.getNavigation().stop();
            actor.setTarget(null);
            // The pose is driven client-side from the synced flag; animation dispatch is client-only.
            return Action.Signal.CONTINUE;
        })
        .build();

    public static final Action<Xenomorph> HIBERNATE_RETURN = BLibAction.<Xenomorph>builder("HibernateReturnAction")
        .addMasks(ActionMasks.MOVE, ActionMasks.LOOK)
        .addPrecondition(HibernationSensors.IS_RETURNING.key(), Expressions.Boolean.isTrue())
        .addEffect(HibernationSensors.IS_RETURNING.key().asDerived(), false)
        .withCost(COST)
        .withPerformCallback(context -> {
            var actor = context.getActor();
            if (!(actor instanceof Queen queen)) {
                return Action.Signal.ABORT;
            }
            var anchor = queen.getLifecyclePhaseManager().getAnchor();
            if (anchor == null) {
                return Action.Signal.ABORT;
            }
            var navigation = actor.getNavigation();
            if (navigation.isDone()) {
                var path = navigation.createPath(anchor.getX(), anchor.getY(), anchor.getZ(), 0);
                // A blocked route gives a partial path to the nearest reachable spot, not null. Walk it while it
                // still gets her closer; once it ends where she already stands, she can get no nearer.
                var cannotGetCloser = path == null
                    || (!path.canReach()
                        && (path.getEndNode() == null
                            || path.getEndNode().asBlockPos().distManhattan(queen.blockPosition()) <= 2));
                if (cannotGetCloser || !navigation.moveTo(path, RETURN_WALK_SPEED)) {
                    // No route home: re-anchor where she stands and sleep there.
                    queen.getLifecyclePhaseManager().onReturnPathBlocked();
                }
            }
            return Action.Signal.CONTINUE;
        })
        .build();

    private HibernationActions() {
        throw new UnsupportedOperationException();
    }
}
