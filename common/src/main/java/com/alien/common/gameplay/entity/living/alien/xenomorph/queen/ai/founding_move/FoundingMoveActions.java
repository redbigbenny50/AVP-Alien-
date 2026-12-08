package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.world.phys.Vec3;

/**
 * Paths a founding queen to her {@code centerPos} with {@link NeoMoveToPosAction}, like {@code IdleActions}. A small
 * negative cost beats idle wandering, while the {@code HAS_ATTACK_TARGET == false} precondition lets combat take over.
 * The location is re-resolved every tick by founder UUID, so the action aborts cleanly once she becomes reproductive or
 * the location dies.
 */
public final class FoundingMoveActions {

    /** Purposeful but unhurried return pace (idle wander is 0.5; combat pursuit is 1.1). */
    private static final double MOVE_SPEED = 1.0;

    /** Negative so the planner prefers heading home over wandering; shallower than combat costs, so combat wins. */
    private static final float COST = -1.0F;

    public static final Action<Xenomorph> GO_TO_CENTER = BLibAction.<Xenomorph>builder("GoToFoundingCenterAction")
        .addMasks(ActionMasks.MOVE)
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addPrecondition(FoundingMoveSensors.IS_FOUNDING.key(), Expressions.Boolean.isTrue())
        .addPrecondition(FoundingMoveSensors.IS_AT_CENTER.key(), Expressions.Boolean.isFalse())
        .addEffect(FoundingMoveSensors.IS_AT_CENTER.key().asDerived(), true)
        .withCost(COST)
        .withPerformCallback(FoundingMoveActions::performGoToCenter)
        .withFinishCallback(context -> {
            NeoMoveToPosAction.onFinish(context);
            context.getBlackboard(Blackboard.Scope.ACTION).clear();
        })
        .build();

    /**
     * How far a founding queen may be from her hive centre and still try to walk there: 256 blocks, far past a
     * 19x19-chunk territory but small enough to keep the pathfinder's chunk preload bounded.
     */
    private static final double MAX_CENTER_PATH_DISTANCE_SQR = 256.0 * 256.0;

    private static Action.Signal performGoToCenter(Action.Context<? extends Xenomorph> context) {
        var actor = context.getActor();
        var location = FoundingMoveSensors.foundingLocationOrNull(actor);

        // No longer founding (became reproductive, location died, or behaviour disabled): let GOAP replan.
        if (location == null) {
            return Action.Signal.ABORT;
        }

        // Refuse to path across the world: findPathAsync preloads (and generates) every chunk on the way, on the server
        // thread. Aborting is safe, as with NO_PATH: the snap-to-centre backstop still places her when she commits.
        var center = location.centerPos();
        if (actor.blockPosition().distSqr(center) > MAX_CENTER_PATH_DISTANCE_SQR) {
            return Action.Signal.ABORT;
        }

        var target = Vec3.atBottomCenterOf(center);
        // target is reassigned above, so a lambda cannot capture it directly.
        var targetFinal = target;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/FoundingMoveActions",
            () -> NeoMoveToPosAction.perform(context, targetFinal, MOVE_SPEED)
        );

        return switch (result) {
            // FINISHED: arrived; IS_AT_CENTER flips next tick and satisfies the goal, so just yield.
            case FINISHED, MOVING -> Action.Signal.CONTINUE;
            // NO_PATH: can't reach the centre right now (mid-air, obstacle). Abort and replan; the snap-to-centre
            // backstop still
            // guarantees a correct founding position.
            case NO_PATH -> Action.Signal.ABORT;
            default -> Action.Signal.ABORT;
        };
    }

    private FoundingMoveActions() {
        throw new UnsupportedOperationException();
    }
}
