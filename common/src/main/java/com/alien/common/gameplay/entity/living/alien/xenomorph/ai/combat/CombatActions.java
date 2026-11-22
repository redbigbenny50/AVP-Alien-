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

        // Oct 8: a steady aim point - see ChaseTarget (the wobbling intercept re-ran the search every few ticks).
        var interceptPos = ChaseTarget.steady(xenomorph, attackTarget, computeInterceptPoint(xenomorph, attackTarget));

        // Nov 9 - a ceiling ambusher goes for its hold on the ceiling instead (the navigator is aiming at holds).
        var ambushHold = xenomorph.getCeilingAmbush().aimPoint();

        if (ambushHold != null) {
            interceptPos = ambushHold;
        }
        // ⚠ interceptPos is reassigned above, so it cannot be captured by a lambda directly.
        var interceptPosFinal = interceptPos;
        // Nov 10 - NO DIGGING FROM A WALL. A search that may break blocks always runs on the server thread, and every
        // re-plan of a chase asks for one - so every re-plan of a climb (the target moving on the roof, a stuck step)
        // was a full climbing search on the server thread, at half the climbing budget. A body hanging on a wall cannot
        // dig anyway, and the way on from there is a climb [stated priority: walk > leap > climb > dig]. While it holds
        // a
        // wall, or is in the air having just left one (a hop over the top, a drop), its searches go to the background
        // thread with the full budget; once it has landed it may dig as before. Landing is the one change of setting,
        // and it re-plans from where it landed - exactly when a fresh route is wanted (the yautja's climb asks for one
        // after every mantle). An ordinary jump on the ground changes nothing.
        //
        // 🚨 Nov 10 (perf report) - AND NOT WHILE THE TARGET IS UP WHERE A CLIMB GOES. [perf] server-thread searches
        // went
        // from 5.4 ms to 7.5 ms each on average, and one drone ran 18 searches in a minute, 14 of them failing: a
        // failed climbing search spends its whole budget, and every one of these ran on the server thread because a
        // chase on the ground still asked to dig. A target two or more blocks above a xenomorph that can climb is
        // reached by climbing [stated priority: walk > leap > climb > dig] - so that chase now never asks to dig, and
        // its searches, climbing ones included, all run on the background thread. A target level with it or below
        // keeps the dig, on the server thread, as before.
        //
        // ⚠ A FAILED CLIMB GIVES THE DIG BACK. A target sealed in above (a bunker, a closed tower) has no climbing
        // route
        // at all; before this change the chase would have dug up to it. So when a no-dig chase finds no route, the dig
        // is
        // allowed again for ten seconds - nothing it could do before is lost, the climb is simply tried first.
        var now = xenomorph.level().getGameTime();
        var climbFailedRecently = now < CLIMB_CHASE_FAILED_UNTIL.getOrDefault(xenomorph, Long.MIN_VALUE);
        // ⚠ Nov 10 (perf, 0.2.8v) - only for a target a dig could plausibly reach. 81 searches in one session ran on
        // the
        // server thread for targets twenty blocks up a temple - a walk that cannot arrive AND the climbing pass, ~16 ms
        // each - because one failed climbing search had handed the chase its dig back for ten seconds. Nothing digs
        // twenty blocks up a wall; the dig comes back only for a target within a few blocks' rise.
        var rise = attackTarget.getY() - xenomorph.getY();
        var targetAboveAClimber = xenomorph.isSurfaceClimbCapableNow()
            && rise >= CLIMB_TARGET_RISE
            && !(climbFailedRecently && rise <= DIG_FALLBACK_MAX_RISE);
        // 🚨 Nov 12 - A CLIMB THAT FOUND NOTHING GIVES THE DIG BACK ON THE WALL TOO. [tester] at the watchtower "even
        // when
        // sitting there it takes them a while to even consider breaking them to get inside". [log] the railing there
        // has the next floor half a block over its top - nothing goes over it - and a xenomorph holding it could not
        // ask
        // to dig while it held on: it only ever broke in after being judged stuck, letting go and landing on the rim
        // of the floor outside. (And from this build its searches no longer mistake that railing for a walk, so without
        // this it would simply hang there.) Holding a wall, with its climbing search just come back empty and its prey
        // no higher than a dig reaches: it may dig from where it hangs, for the same ten seconds.
        // ⚠ (second review pass) ...and its prey right there: within a few blocks across and no more than a block and a
        // half up - the far side of a railing, a window, a door. A search that may dig runs on the SERVER thread, and
        // a search that fails spends its whole allowance there; a pack hanging under a roof four blocks below its
        // prey must not all start doing that. Those keep their searches in the background, as before.
        var onSurface = xenomorph.blib$getSurfaceClimbState().isOnOrJustOffASurface();
        var preyAcross = xenomorph.getX() - attackTarget.getX();
        var preyAlong = xenomorph.getZ() - attackTarget.getZ();
        var digFromWall = climbFailedRecently
            && rise <= WALL_DIG_MAX_RISE
            && rise >= -WALL_DIG_MAX_RISE
            && preyAcross * preyAcross + preyAlong * preyAlong <= WALL_DIG_MAX_ACROSS * WALL_DIG_MAX_ACROSS;
        var mayDig = !targetAboveAClimber && (!onSurface || digFromWall);

        // 🚨 Nov 11 - ARRIVED, AND STILL CANNOT STRIKE. This action only runs while the prey is out of melee reach, so
        // a
        // route that has run out here ended somewhere the prey cannot be reached from. [log, 0.2.8w] a drone at the end
        // of its route under a marine asked for that same route again every other tick - "reached (1 steps)" ten times
        // a second, for as long as it stood there, and it stood there for good: an arrival is not a failure, so none
        // of the give-up rules ever saw it. Two things, while neither it nor its prey has moved since it arrived:
        // - it waits half a second between searches instead of two ticks;
        // - every three seconds of that counts as one failed chase (ChaseGiveUp), exactly as a search that found no
        // route does - so a xenomorph nothing is hurting gives that prey up for a while and goes elsewhere, where
        // before it queued under it for ever.
        // Not for a ceiling ambusher: holding a spot out of reach is what an ambush is.
        var arrival = ambushHold == null ? ARRIVALS.get(xenomorph) : null;

        if (arrival != null) {
            if (
                xenomorph.position().distanceToSqr(arrival.at()) > ARRIVAL_MOVED_SQR
                    || attackTarget.position().distanceToSqr(arrival.targetAt()) > ARRIVAL_MOVED_SQR
            ) {
                ARRIVALS.remove(xenomorph);
            } else if (
                // Nov 12 - searches that may dig run on the server thread: two seconds apart, not half a second.
                now - arrival.lastSearch() < (mayDig ? ARRIVED_DIG_SEARCH_INTERVAL_TICKS : ARRIVED_SEARCH_INTERVAL_TICKS)
                    && xenomorph instanceof PathNavigatorUser user
                    && !user.getPathNavigator().getState().isNavigating()
            ) {
                return Action.Signal.CONTINUE;
            }
        }

        // Nov 12 - hanging over its prey with no route in hand: it drops on it (see tryDropOntoPrey).
        // ⚠ (review pass) only once a route has run out here, or a search has just come back with nothing - not in
        // the first ticks of a chase, while its first route is still being worked out.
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
                // A no-dig climbing chase that found nothing: let the next tries dig (see above) - on a wall as well.
                if (!mayDig) {
                    CLIMB_CHASE_FAILED_UNTIL.put(xenomorph, now + CLIMB_FAILED_DIG_TICKS);
                }

                // Oct 7: repeated failures to reach the same target give it up for a while - see ChaseGiveUp.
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

    /**
     * Nov 11 - xenomorphs standing at the end of a route that did not bring the prey into reach. Server thread only.
     */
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

        // Three seconds here and nothing has changed: one failed chase, and the count starts again.
        ARRIVALS.put(xenomorph, new Arrival(now, arrival.at(), arrival.targetAt(), now));

        // 🚨 Nov 12 - ...AND, WITH ITS PREY RIGHT THERE, THE DIG. [tester] at the plugged hatch "even that they don't
        // even
        // try to break". [log] a warrior under the plug: a two-step route to the top rung, "route=finished", eighty
        // ticks of holding still, the same two-step route again - for the rest of the session. A route that runs out
        // short of its prey is not "no route", so nothing ever handed it the dig (only a search that comes back EMPTY
        // did). Only for prey within reach of a dig from where it stands or hangs - a floor, a railing, a door away -
        // because these searches run on the server thread; see WALL_DIG_MAX_ACROSS.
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
     * 🚨 Nov 12 - DROPPING ON PREY FROM A WALL OR CEILING. [tester, cave] xenomorphs on the roof over a marine were
     * "getting confused on where to attempt to jump in order to make it onto the cave ground the marine was on". [log]
     * some twenty routes ended on the ceiling four to six blocks over him - and there they stayed: the pounce only ever
     * fires from the ground (LungeSensors asks for it), so a xenomorph hanging right over its prey had no way to come
     * down on it except a route, and no route came.
     * <p>
     * Holding a wall or ceiling with no route being followed, its prey below it and close by across, in plain sight,
     * with a clear fall on to where the prey stands: it lets go and falls on it, pushed across just far enough to land
     * there. Not while it still has a route (the route is the better way down), not twice within five seconds, and
     * never further than it would let go and drop on a route.
     * </p>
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

        // Room for the whole body where the prey stands, all the way up to the height it falls from - and something
        // under that to land on.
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

        // How long the fall lasts under the game's own gravity and drag, then the push that covers the distance
        // across in that time (speed across decays by 0.91 a tick in the air).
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

    /** Nov 12 - when each xenomorph last dropped on its prey from a hold. Server thread only. */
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

    /**
     * Nov 10 - xenomorphs whose climbing chase just found no route, and the game time until which they may dig again.
     */
    private static final java.util.Map<Xenomorph, Long> CLIMB_CHASE_FAILED_UNTIL = new java.util.WeakHashMap<>();

    /** The most prey may be above or below a xenomorph holding a wall for it to dig from where it hangs, in blocks. */
    // Nov 12 - 3, from 1.5: [tester] xenomorphs hung under the hatch of the platform their prey stood on, two blocks
    // below its feet, and could not ask to dig. Three covers a floor and the body hanging under it.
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
        var targetVelocity = target.getDeltaMovement();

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
