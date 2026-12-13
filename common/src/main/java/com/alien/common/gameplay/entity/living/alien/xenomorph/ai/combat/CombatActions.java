package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.action.MeleeAttackAction;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.blib.api.common.goap.v1.action.impl.MoveToPosAction;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.state.Blackboard;
import com.just.core.functional.option.Option;

public class CombatActions {

    private static final StateKey<Double> KEY_LAST_DISTANCE_TO_TARGET = StateKey.sensed("move_last_distance");

    private static final StateKey<Integer> KEY_LAST_PROGRESS_TICK = StateKey.sensed("move_last_progress_tick");

    private static final int STUCK_THRESHOLD_IN_TICKS = 20;

    private static final double PROGRESS_THRESHOLD = 0.5;

    public static final Action<Xenomorph> MOVE_TO_TARGET = BLibAction.<Xenomorph>builder("MoveToTargetAction")
        .addMasks(ActionMasks.MOVE)
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isTrue())
        .addPrecondition(CombatSensors.IS_TARGET_IN_MELEE_RANGE.key(), Expressions.Boolean.isFalse())
        .addEffect(CombatSensors.IS_TARGET_IN_MELEE_RANGE.key().asDerived(), true)
        .withPerformCallback(CombatActions::performMoveToTarget)
        .withFinishCallback(CombatActions::finishMoveToTarget)
        .build();

    public static final Action<Xenomorph> MELEE_ATTACK = BLibAction.<Xenomorph>builder("MeleeAttackAction")
        .addMasks(ActionMasks.MOVE, ActionMasks.LOOK)
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isTrue())
        .addPrecondition(CombatSensors.IS_TARGET_IN_MELEE_RANGE.key(), Expressions.Boolean.isTrue())
        .addEffect(GOAPSensors.HAS_ATTACK_TARGET.key().asDerived(), false)
        .withPerformCallback(MeleeAttackAction::perform)
        .build();

    public static Action.Signal performMoveToTarget(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var worldState = context.getWorldState();
        var attackTargetOption = worldState.getOrDefault(GOAPSensors.NEAREST_ATTACKABLE_TARGET.key(), Option.none());

        if (attackTargetOption.isNone()) {
            return Action.Signal.ABORT;
        }

        var attackTarget = attackTargetOption.unwrap();

        xenomorph.getLookControl().setLookAt(attackTarget);

        if (xenomorph instanceof PathNavigatorUser) {
            return performWithBLibNav(context, attackTarget);
        }

        return performWithVanillaNav(context, attackTarget);
    }

    public static void finishMoveToTarget(Action.Context<? extends Xenomorph> context) {
        ChaseTarget.clear(context.getActor());
        ARRIVALS.remove(context.getActor());

        if (context.getActor() instanceof PathNavigatorUser) {
            NeoMoveToPosAction.onFinish(context);
        } else {
            MoveToPosAction.onFinish(context);
        }
    }

    private static final double MAX_PREDICTION_DISTANCE_SQUARED = 32.0 * 32.0;

    private static Action.Signal performWithBLibNav(
        Action.Context<? extends Xenomorph> context,
        net.minecraft.world.entity.LivingEntity attackTarget
    ) {
        var xenomorph = context.getActor();

        // A steady aim point (see ChaseTarget); a wobbling intercept re-ran the path search every few ticks.
        var interceptPos = ChaseTarget.steady(xenomorph, attackTarget, computeInterceptPoint(xenomorph, attackTarget));

        // A ceiling ambusher heads for its hold instead.
        var ambushHold = xenomorph.getCeilingAmbush().aimPoint();

        if (ambushHold != null) {
            interceptPos = ambushHold;
        }
        // Effectively-final copy for the lambda below.
        var interceptPosFinal = interceptPos;
        // Digging searches run on the server thread, so avoid them when climbing is the way (walk > leap > climb >
        // dig): no digging while holding or just off a wall, or when a climb-capable xeno's target is 2+ blocks above.
        // A no-dig search that fails gives the dig back for CLIMB_FAILED_DIG_TICKS, so sealed-in targets are still
        // reached.
        var now = xenomorph.level().getGameTime();
        var climbFailedRecently = now < CLIMB_CHASE_FAILED_UNTIL.getOrDefault(xenomorph, Long.MIN_VALUE);
        // ...but only for targets a dig could reach (within DIG_FALLBACK_MAX_RISE), not ones far up a wall.
        var rise = attackTarget.getY() - xenomorph.getY();
        var targetAboveAClimber = xenomorph.isSurfaceClimbCapableNow()
            && rise >= CLIMB_TARGET_RISE
            && !(climbFailedRecently && rise <= DIG_FALLBACK_MAX_RISE);
        // On a wall, a failed climb also allows digging from where it hangs, but only for prey close by (a railing,
        // window or door away: within WALL_DIG_MAX_RISE and WALL_DIG_MAX_ACROSS) so packs under a roof don't all run
        // server-thread searches.
        var onSurface = xenomorph.blib$getSurfaceClimbState().isOnOrJustOffASurface();
        var preyAcross = xenomorph.getX() - attackTarget.getX();
        var preyAlong = xenomorph.getZ() - attackTarget.getZ();
        var digFromWall = climbFailedRecently
            && rise <= WALL_DIG_MAX_RISE
            && rise >= -WALL_DIG_MAX_RISE
            && preyAcross * preyAcross + preyAlong * preyAlong <= WALL_DIG_MAX_ACROSS * WALL_DIG_MAX_ACROSS;
        var mayDig = !targetAboveAClimber && (!onSurface || digFromWall);

        // This action only runs while the prey is out of reach, so a finished route ended somewhere useless. While
        // neither has moved: search less often, and every ARRIVED_FAILURE_TICKS counts as a failed chase (ChaseGiveUp)
        // so it eventually gives that prey up. Not for ceiling ambushers, which hold out of reach on purpose.
        var arrival = ambushHold == null ? ARRIVALS.get(xenomorph) : null;

        if (arrival != null) {
            if (
                xenomorph.position().distanceToSqr(arrival.at()) > ARRIVAL_MOVED_SQR
                    || attackTarget.position().distanceToSqr(arrival.targetAt()) > ARRIVAL_MOVED_SQR
            ) {
                ARRIVALS.remove(xenomorph);
            } else if (
                // Searches that may dig run on the server thread, so they wait longer.
                now - arrival.lastSearch() < (mayDig ? ARRIVED_DIG_SEARCH_INTERVAL_TICKS : ARRIVED_SEARCH_INTERVAL_TICKS)
                    && xenomorph instanceof PathNavigatorUser user
                    && !user.getPathNavigator().getState().isNavigating()
            ) {
                return Action.Signal.CONTINUE;
            }
        }

        // Hanging over its prey with no route: drop on it (see tryDropOntoPrey). Only once a route has run out or a
        // search came back empty, not while the first route is still being worked out.
        if (ambushHold == null && (arrival != null || climbFailedRecently) && tryDropOntoPrey(xenomorph, attackTarget, now)) {
            ARRIVALS.remove(xenomorph);
            return Action.Signal.CONTINUE;
        }

        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/CombatActions",
            () -> NeoMoveToPosAction.perform(context, interceptPosFinal, 1.1, mayDig)
        );

        return switch (result) {
            case MOVING -> Action.Signal.CONTINUE;
            case FINISHED -> {
                if (ambushHold == null) {
                    noteArrival(xenomorph, attackTarget, now);
                }

                yield Action.Signal.CONTINUE;
            }
            case NO_PATH -> {
                // A no-dig chase that found nothing: allow digging for a while (see above), on a wall too.
                if (!mayDig) {
                    CLIMB_CHASE_FAILED_UNTIL.put(xenomorph, now + CLIMB_FAILED_DIG_TICKS);
                }

                // Repeated failures on the same target give it up for a while; see ChaseGiveUp.
                ChaseGiveUp.noteNoPath(xenomorph, attackTarget);
                yield Action.Signal.ABORT;
            }
            default -> Action.Signal.ABORT;
        };
    }

    /**
     * Where a chase's route ran out with the prey still out of reach.
     *
     * @param since      the game time it first arrived there
     * @param at         where the xenomorph was
     * @param targetAt   where its prey was
     * @param lastSearch the game time of the last route it asked for from there
     */
    private record Arrival(
        long since,
        net.minecraft.world.phys.Vec3 at,
        net.minecraft.world.phys.Vec3 targetAt,
        long lastSearch
    ) {}

    /** Xenomorphs standing at the end of a route that didn't bring the prey into reach. Server thread only. */
    private static final java.util.Map<Xenomorph, Arrival> ARRIVALS = new java.util.WeakHashMap<>();

    /** Further than this (squared, blocks) and the xenomorph or its prey has moved on: 1.2 blocks. */
    private static final double ARRIVAL_MOVED_SQR = 1.2 * 1.2;

    /** The least ticks between two searches from the same dead end: half a second. */
    private static final long ARRIVED_SEARCH_INTERVAL_TICKS = 10L;

    /** The same wait while its searches may dig (they run on the server thread): two seconds. */
    private static final long ARRIVED_DIG_SEARCH_INTERVAL_TICKS = 40L;

    /** How long at the same dead end counts as one failed chase: three seconds. */
    private static final long ARRIVED_FAILURE_TICKS = 60L;

    private static void noteArrival(Xenomorph xenomorph, net.minecraft.world.entity.LivingEntity target, long now) {
        var arrival = ARRIVALS.get(xenomorph);

        if (arrival == null) {
            ARRIVALS.put(xenomorph, new Arrival(now, xenomorph.position(), target.position(), now));
            return;
        }

        if (now - arrival.since() < ARRIVED_FAILURE_TICKS) {
            ARRIVALS.put(xenomorph, new Arrival(arrival.since(), arrival.at(), arrival.targetAt(), now));
            return;
        }

        // Three seconds here with nothing changed: one failed chase, and the count restarts.
        ARRIVALS.put(xenomorph, new Arrival(now, arrival.at(), arrival.targetAt(), now));

        // A route that runs out short of prey isn't "no route", so also hand it the dig if the prey is within dig reach
        // (WALL_DIG_MAX_RISE / WALL_DIG_MAX_ACROSS), e.g. under a plugged hatch. Limited because these searches run on
        // the server thread.
        var across = xenomorph.getX() - target.getX();
        var along = xenomorph.getZ() - target.getZ();

        if (
            Math.abs(target.getY() - xenomorph.getY()) <= WALL_DIG_MAX_RISE
                && across * across + along * along <= WALL_DIG_MAX_ACROSS * WALL_DIG_MAX_ACROSS
        ) {
            CLIMB_CHASE_FAILED_UNTIL.put(xenomorph, now + CLIMB_FAILED_DIG_TICKS);
        }

        ChaseGiveUp.noteNoPath(xenomorph, target);
    }

    /**
     * Drops onto prey from a wall or ceiling. The pounce only fires from the ground, so a xeno hanging over its prey
     * with no route would never come down. Requires: holding a surface, no active route, prey 2-12 blocks below and
     * within 3.5 across, line of sight, room to fall and ground to land on, and no drop in the last five seconds.
     *
     * @return true when it dropped
     */
    private static boolean tryDropOntoPrey(Xenomorph xenomorph, net.minecraft.world.entity.LivingEntity target, long now) {
        if (!xenomorph.blib$getSurfaceClimbState().isAttached()) {
            return false;
        }

        if (xenomorph instanceof PathNavigatorUser user && user.getPathNavigator().getState().isNavigating()) {
            return false;
        }

        if (now - LAST_DROP_ONTO_PREY.getOrDefault(xenomorph, Long.MIN_VALUE / 2) < DROP_ONTO_PREY_COOLDOWN_TICKS) {
            return false;
        }

        var fall = xenomorph.getY() - target.getY();
        var dx = target.getX() - xenomorph.getX();
        var dz = target.getZ() - xenomorph.getZ();
        var across = Math.sqrt(dx * dx + dz * dz);

        if (fall < DROP_ONTO_PREY_MIN_FALL || fall > DROP_ONTO_PREY_MAX_FALL || across > DROP_ONTO_PREY_ACROSS) {
            return false;
        }

        if (!xenomorph.getSensing().hasLineOfSight(target)) {
            return false;
        }

        // Room for the whole body where the prey stands, up to the fall height, and something underneath to land on.
        var level = xenomorph.level();
        var standing = xenomorph.getType()
            .getDimensions()
            .scale(xenomorph.getScale())
            .makeBoundingBox(target.getX(), target.getY() + 0.05, target.getZ());

        if (
            !level.noCollision(xenomorph, standing.expandTowards(0.0, fall, 0.0)) || level.noCollision(
                xenomorph,
                standing.move(0.0, -1.0, 0.0)
            )
        ) {
            return false;
        }

        // Simulate the fall with vanilla gravity and drag, then push across far enough to land on the prey
        // (horizontal speed decays by 0.91 a tick in the air).
        var ticks = 0;
        var fallen = 0.0;
        var speed = -0.1;

        while (fallen < fall && ticks < 60) {
            fallen -= speed;
            speed = (speed - 0.08) * 0.98;
            ticks++;
        }

        var push = across < 1.0E-3 ? 0.0 : Math.min(DROP_ONTO_PREY_MAX_PUSH, across * 0.09 / (1.0 - Math.pow(0.91, ticks)));

        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.log(
            xenomorph,
            "dropping on its prey from its hold (" + String.format(java.util.Locale.ROOT, "%.1f", fall) + " down, "
                + String.format(java.util.Locale.ROOT, "%.1f", across) + " across)"
        );
        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(xenomorph);
        xenomorph.setDeltaMovement(across < 1.0E-3 ? 0.0 : dx / across * push, -0.1, across < 1.0E-3 ? 0.0 : dz / across * push);
        xenomorph.hasImpulse = true;
        LAST_DROP_ONTO_PREY.put(xenomorph, now);

        return true;
    }

    /** When each xenomorph last dropped on its prey from a hold. Server thread only. */
    private static final java.util.Map<Xenomorph, Long> LAST_DROP_ONTO_PREY = new java.util.WeakHashMap<>();

    /** The least ticks between two drops by the same xenomorph: five seconds. */
    private static final long DROP_ONTO_PREY_COOLDOWN_TICKS = 100L;

    /** Prey less than this far below (in blocks) is reached by climbing, not by letting go. */
    private static final double DROP_ONTO_PREY_MIN_FALL = 2.0;

    /** The furthest (in blocks) it lets go and falls on prey. */
    private static final double DROP_ONTO_PREY_MAX_FALL = 12.0;

    /** The furthest across (in blocks) prey below may be. */
    private static final double DROP_ONTO_PREY_ACROSS = 3.5;

    /** The hardest push across a drop is given, in blocks a tick. */
    private static final double DROP_ONTO_PREY_MAX_PUSH = 0.6;

    /** Xenomorphs whose climbing chase just found no route, and the game time until which they may dig. */
    private static final java.util.Map<Xenomorph, Long> CLIMB_CHASE_FAILED_UNTIL = new java.util.WeakHashMap<>();

    /** How far prey may be above or below a xeno holding a wall for it to dig from there, in blocks; covers a floor. */
    private static final double WALL_DIG_MAX_RISE = 3.0;

    /** The furthest across prey may be for a xenomorph holding a wall to dig from where it hangs, in blocks. */
    private static final double WALL_DIG_MAX_ACROSS = 4.5;

    /** The highest a target may be above the xenomorph for a failed climb to hand the dig back, in blocks. */
    private static final double DIG_FALLBACK_MAX_RISE = 6.0;

    /** How long a failed climbing chase lets the chase dig instead: ten seconds. */
    private static final long CLIMB_FAILED_DIG_TICKS = 200L;

    /** How far above a climbing xenomorph its target must be for the chase to be a climb (no digging), in blocks. */
    private static final double CLIMB_TARGET_RISE = 2.0;

    private static net.minecraft.world.phys.Vec3 computeInterceptPoint(
        Xenomorph xenomorph,
        net.minecraft.world.entity.LivingEntity target
    ) {
        var targetPos = target.position();
        // Known movement: for a player this is the last step their client sent (delta movement is near zero there).
        var targetVelocity = target.getKnownMovement();

        var horizontalVelocity = new net.minecraft.world.phys.Vec3(targetVelocity.x, 0, targetVelocity.z);
        var horizontalSpeed = horizontalVelocity.length();

        if (horizontalSpeed < 0.01) {
            return targetPos;
        }

        var distance = xenomorph.distanceTo(target);
        var xenomorphSpeed = xenomorph.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);

        if (xenomorphSpeed < 0.01) {
            return targetPos;
        }

        var estimatedTicksToArrive = distance / xenomorphSpeed;
        var predictedPos = targetPos.add(horizontalVelocity.scale(estimatedTicksToArrive));

        if (predictedPos.distanceToSqr(targetPos) > MAX_PREDICTION_DISTANCE_SQUARED) {
            var direction = predictedPos.subtract(targetPos).normalize();

            predictedPos = targetPos.add(direction.scale(32.0));
        }

        return predictedPos;
    }

    private static Action.Signal performWithVanillaNav(
        Action.Context<? extends Xenomorph> context,
        net.minecraft.world.entity.LivingEntity attackTarget
    ) {
        var xenomorph = context.getActor();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);

        var currentDistance = xenomorph.distanceToSqr(attackTarget);
        var lastDistance = blackboard.getOrDefault(KEY_LAST_DISTANCE_TO_TARGET, Double.MAX_VALUE);
        var lastProgressTick = blackboard.getOrDefault(KEY_LAST_PROGRESS_TICK, xenomorph.tickCount);

        if (currentDistance < lastDistance - PROGRESS_THRESHOLD) {
            blackboard.set(KEY_LAST_DISTANCE_TO_TARGET, currentDistance);
            blackboard.set(KEY_LAST_PROGRESS_TICK, xenomorph.tickCount);
        } else if (xenomorph.tickCount - lastProgressTick >= STUCK_THRESHOLD_IN_TICKS) {
            return Action.Signal.ABORT;
        }

        return switch (MoveToPosAction.perform(context, attackTarget.position(), 1.1)) {
            case FINISHED, MOVING -> Action.Signal.CONTINUE;
            case NO_PATH -> {
                ChaseGiveUp.noteNoPath(xenomorph, attackTarget);
                yield Action.Signal.ABORT;
            }
        };
    }

    private CombatActions() {
        throw new UnsupportedOperationException();
    }
}
