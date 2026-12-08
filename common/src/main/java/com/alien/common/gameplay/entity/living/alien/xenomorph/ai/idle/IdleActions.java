package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.idle;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class IdleActions {

    private static final StateKey<Vec3> KEY_WANDER_TARGET = StateKey.sensed("wander_target");

    private static final int WANDER_HORIZONTAL_RANGE = 10;

    private static final int WANDER_VERTICAL_RANGE = 7;

    private static final double WANDER_SPEED = 0.5;

    private static final int WANDER_TARGET_ATTEMPTS = 12;

    /**
     * Wait after a failed target pick (12 LandRandomPos attempts) before trying again, so a xeno in a cramped spot
     * doesn't rerun the whole search every tick.
     */
    private static final int WANDER_PICK_RETRY_TICKS = 40;

    private static final StateKey<Integer> KEY_WANDER_PICK_RETRY_TICK = StateKey.sensed("wander_pick_retry_tick");

    /**
     * How far a cached wander target may be from the actor before it is re-rolled: four times the roll range, so it
     * only catches an actor that was moved (vehicle, teleport), not one that walked.
     */
    private static final double MAX_WANDER_TARGET_DISTANCE_SQR =
        (WANDER_HORIZONTAL_RANGE * 4.0) * (WANDER_HORIZONTAL_RANGE * 4.0);

    public static final Action<Xenomorph> WANDER = BLibAction.<Xenomorph>builder("WanderAction")
        .addMasks(ActionMasks.MOVE)
        // Interruptible wander is disabled while testing whether it causes movement churn; IdleSensors keeps wander
        // from blocking jobs instead.
        // .markInterruptible()
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addPrecondition(IdleSensors.IS_BORED.key(), Expressions.Boolean.isTrue())
        .addEffect(IdleSensors.IS_BORED.key().asDerived(), false)
        .withPerformCallback(context -> {
            return performWander(context);
        })
        .withFinishCallback(context -> {
            NeoMoveToPosAction.onFinish(context);
            context.getBlackboard(Blackboard.Scope.ACTION).clear();
        })
        .build();

    /**
     * Heartbeat for re-issuing a wander path while the actor is still walking it. A finished or lost path is re-issued
     * straight away; this only limits pointless re-asks.
     */
    private static final int WANDER_REPATH_INTERVAL_TICKS = 20;

    /** Squared distance an actor must cover in a heartbeat to count as moving at all. */
    private static final double STUCK_DISTANCE_SQR = 0.25D;

    /**
     * Minimum ticks between two path requests from the same actor. Small so arriving flows straight into the next
     * stroll, but caps a navigator that reports done every tick (wall grinding) at about 7 requests a second.
     */
    private static final int MIN_TICKS_BETWEEN_WANDER_PATHS = 3;

    /** Where the actor was at the previous beat, for the no-progress test. */
    private static final com.just.ai.goap.StateKey<Vec3> KEY_WANDER_LAST_POS =
        com.just.ai.goap.StateKey.sensed("wander_last_pos");

    /** When that position sample was taken, so progress is only judged over a full heartbeat. */
    private static final com.just.ai.goap.StateKey<Integer> KEY_WANDER_LAST_POS_TICK =
        com.just.ai.goap.StateKey.sensed("wander_last_pos_tick");

    /** When this actor last asked for a wander path. Per-actor, so the hive does not move in lockstep. */
    private static final com.just.ai.goap.StateKey<Integer> KEY_WANDER_LAST_PATH_TICK =
        com.just.ai.goap.StateKey.sensed("wander_last_path_tick");

    private static Action.Signal performWander(Action.Context<? extends Xenomorph> context) {
        var actor = context.getActor();

        // A passenger doesn't wander: its vehicle owns its position, and a moving vehicle breaks the distance guard.
        if (actor.isPassenger()) {
            actor.getXenomorphData().resetTicksUntilBored();
            context.getBlackboard(Blackboard.Scope.ACTION).set(KEY_WANDER_TARGET, null);
            return Action.Signal.ABORT;
        }

        var location = resolveHiveBoundWanderLocation(actor);

        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var target = blackboard.getOrDefault(KEY_WANDER_TARGET, (Vec3) null);
        if (target == null || !isValidWanderTarget(actor, location, target)) {
            if (actor.tickCount < blackboard.getOrDefault(KEY_WANDER_PICK_RETRY_TICK, 0)) {
                return Action.Signal.CONTINUE;
            }

            target = pickWanderTarget(actor, location);
            if (target == null) {
                actor.getXenomorphData().resetTicksUntilBored();
                blackboard.set(KEY_WANDER_PICK_RETRY_TICK, actor.tickCount + WANDER_PICK_RETRY_TICKS);
                blackboard.set(KEY_WANDER_TARGET, null);
                return Action.Signal.CONTINUE;
            }
            blackboard.set(KEY_WANDER_TARGET, target);
        }

        // Don't re-issue the path every tick: this was the mod's biggest pathing cost. Each actor has its own cooldown
        // (a shared tickCount beat made whole groups re-path in lockstep), re-paths immediately when the navigator is
        // done, and otherwise only on the heartbeat. The minimum gap also caps the stuck case, where isDone() is true
        // every tick.
        var navigation = actor.getNavigation();
        var now = actor.tickCount;
        var lastPathTick = blackboard.getOrDefault(KEY_WANDER_LAST_PATH_TICK, 0);
        var sinceLastPath = now - lastPathTick;

        if (sinceLastPath < MIN_TICKS_BETWEEN_WANDER_PATHS) {
            return Action.Signal.CONTINUE;
        }

        if (!navigation.isDone() && sinceLastPath < WANDER_REPATH_INTERVAL_TICKS) {
            return Action.Signal.CONTINUE; // still walking and asked recently
        }

        blackboard.set(KEY_WANDER_LAST_PATH_TICK, now);

        // Drop a target it isn't reaching: no ground covered over a full heartbeat means it's stuck against something.
        // Only judged over a full heartbeat, since samples can now be a few ticks apart.
        var here = actor.position();
        var lastSeen = blackboard.getOrDefault(KEY_WANDER_LAST_POS, (Vec3) null);
        var lastSeenTick = blackboard.getOrDefault(KEY_WANDER_LAST_POS_TICK, 0);
        var measuredOverFullBeat = now - lastSeenTick >= WANDER_REPATH_INTERVAL_TICKS;

        blackboard.set(KEY_WANDER_LAST_POS, here);
        blackboard.set(KEY_WANDER_LAST_POS_TICK, now);

        if (measuredOverFullBeat && lastSeen != null && here.distanceToSqr(lastSeen) < STUCK_DISTANCE_SQR) {
            actor.getXenomorphData().resetTicksUntilBored();
            blackboard.set(KEY_WANDER_TARGET, null);
            blackboard.set(KEY_WANDER_LAST_POS, null);
            blackboard.set(KEY_WANDER_LAST_POS_TICK, 0);
            navigation.stop();
            return Action.Signal.ABORT;
        }

        // Effectively-final copy for the lambda below.
        var wanderTarget = target;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/IdleActions",
            () -> NeoMoveToPosAction.perform(context, wanderTarget, WANDER_SPEED)
        );
        return switch (result) {
            case FINISHED -> {
                actor.getXenomorphData().resetTicksUntilBored();
                blackboard.set(KEY_WANDER_TARGET, null);
                blackboard.set(KEY_WANDER_LAST_POS, null);
                blackboard.set(KEY_WANDER_LAST_POS_TICK, 0);
                yield Action.Signal.CONTINUE;
            }
            case MOVING -> Action.Signal.CONTINUE;
            case NO_PATH -> {
                actor.getXenomorphData().resetTicksUntilBored();
                blackboard.set(KEY_WANDER_TARGET, null);
                yield Action.Signal.ABORT;
            }
            default -> {
                actor.getXenomorphData().resetTicksUntilBored();
                blackboard.set(KEY_WANDER_TARGET, null);
                yield Action.Signal.ABORT;
            }
        };
    }

    private static @Nullable Vec3 pickWanderTarget(Xenomorph actor, @Nullable HiveLocation location) {
        // Several tries: LandRandomPos often fails for large mobs (especially queens), and hive-bound wanderers need
        // a spot inside their claimed chunks.
        var attempts = WANDER_TARGET_ATTEMPTS;

        for (var attempt = 0; attempt < attempts; attempt++) {
            var candidate = LandRandomPos.getPos(actor, WANDER_HORIZONTAL_RANGE, WANDER_VERTICAL_RANGE);
            if (candidate != null && isValidWanderTarget(location, candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Hive-bound wanderers (queens, empresses, harbingers) must stay inside their hive's claimed chunks. */
    private static boolean isValidWanderTarget(@Nullable HiveLocation location, Vec3 pos) {
        return location == null || isInsideLocation(location, pos);
    }

    /**
     * As {@link #isValidWanderTarget(HiveLocation, Vec3)} plus a distance cap. The pathfinder preloads every chunk
     * between actor and target on the server thread, so a cached target left far behind (vehicle, teleport) caused
     * multi-second ticks; the cap ({@link #MAX_WANDER_TARGET_DISTANCE_SQR}) keeps that box bounded.
     */
    private static boolean isValidWanderTarget(Xenomorph actor, @Nullable HiveLocation location, Vec3 pos) {
        return isValidWanderTarget(location, pos) && actor.position().distanceToSqr(pos) <= MAX_WANDER_TARGET_DISTANCE_SQR;
    }

    private static boolean isHiveBoundIdleWanderer(Xenomorph actor) {
        return actor.getType().is(AlienEntityTypeTags.QUEENS)
            || actor.getType().is(AlienEntityTypeTags.EMPRESSES)
            || actor.getType().is(AlienEntityTypeTags.HARBINGERS);
    }

    private static @Nullable HiveLocation resolveHiveBoundWanderLocation(Xenomorph actor) {
        if (!isHiveBoundIdleWanderer(actor)) {
            return null;
        }

        var location = HiveLocationRegistry.INSTANCE.getByChunk(actor.level().dimension(), actor.chunkPosition());
        return location != null && location.isAlive() ? location : null;
    }

    private static boolean isInsideLocation(HiveLocation location, Vec3 pos) {
        return location.claimedChunks().contains(new ChunkPos((int) Math.floor(pos.x) >> 4, (int) Math.floor(pos.z) >> 4));
    }

    private IdleActions() {
        throw new UnsupportedOperationException();
    }
}
