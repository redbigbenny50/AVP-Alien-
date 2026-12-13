package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.threat;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.blib.api.common.threat.v1.ThreatBeacons;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.goal.Goal;
import com.just.ai.goap.graph.Graph;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Adult xenomorphs rush anything about to go off near them - a placed gauntlet counting down, a lit nuke - and tear it
 * apart before it blows. The owning mods list those things in BLib's {@link ThreatBeacons}; this reads the list.
 * <p>
 * While a threat is in reach the xeno runs a graph with nothing but this job (as a cocooning xeno does), so it drops
 * whatever it was doing, fighting included. Juveniles, queens and empresses never respond.
 */
public final class ThreatResponse {

    /** How far a xeno notices a threat. */
    public static final double RANGE = 32.0D;

    /** How often (ticks) a xeno looks at the list; in between it keeps its last answer. */
    private static final int CHECK_INTERVAL_TICKS = 10;

    /** Close enough to be tearing at it: a xeno's reach, with room for one standing a block lower or higher. */
    private static final double WORK_RANGE_SQR = 3.5D * 3.5D;

    /** Ticks of tearing before it gives way. Short: the gauntlet counts 20 s, a nuke 15 s. */
    private static final int WORK_TICKS = 15;

    /** How long a xeno skips a threat it could not path to. */
    private static final long UNREACHABLE_TICKS = 100L;

    /** Running speed toward a threat: the combat chase speed. */
    private static final double RUSH_SPEED = 1.1D;

    /** Per xeno: the last answer and when it was worked out. Weak keys, so unloaded xenos drop out. */
    private static final Map<Xenomorph, State> STATES = new WeakHashMap<>();

    private static final class State {

        /** Game time of the last look at the list; starts far enough back that the first tick looks. */
        private long checkedAt = -CHECK_INTERVAL_TICKS;

        private boolean responding;

        private final Map<UUID, Long> unreachableUntil = new java.util.HashMap<>();
    }

    private ThreatResponse() {}

    private static State state(Xenomorph xenomorph) {
        return STATES.computeIfAbsent(xenomorph, key -> new State());
    }

    /** Who responds at all: adults only. */
    private static boolean eligible(Xenomorph xenomorph) {
        return !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen)
            && !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress)
            && !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.chestburster.Chestburster)
            && !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent)
            && !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.predalien_chestburster.PredalienChestburster)
            && !(xenomorph instanceof com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent);
    }

    /** The threat this xeno should go for now, or null. */
    static @Nullable ThreatBeacons.Found find(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel level) || !ThreatBeacons.any(level)) {
            return null;
        }

        var state = state(xenomorph);
        var now = level.getGameTime();
        state.unreachableUntil.values().removeIf(until -> now >= until);
        return ThreatBeacons.nearest(level, xenomorph.position(), RANGE, id -> state.unreachableUntil.containsKey(id));
    }

    /**
     * Swaps in the threat graph while there is something to stop, and back when there is not. Called each tick from the
     * xeno's graph lookup; the list is only looked at every {@value #CHECK_INTERVAL_TICKS} ticks, and costs one map
     * lookup when nothing anywhere is counting.
     */
    public static <T extends Xenomorph> Graph<T> choose(Xenomorph xenomorph, Graph<T> graph) {
        if (xenomorph.level().isClientSide || !eligible(xenomorph)) {
            return graph;
        }

        if (!(xenomorph.level() instanceof ServerLevel level) || !ThreatBeacons.any(level)) {
            var existing = STATES.get(xenomorph);

            if (existing != null && existing.responding) {
                switchMode(xenomorph, existing, false);
            }

            return graph;
        }

        var state = state(xenomorph);
        var now = level.getGameTime();

        if (now - state.checkedAt >= CHECK_INTERVAL_TICKS) {
            state.checkedAt = now;
            var respond = find(xenomorph) != null;

            if (respond != state.responding) {
                switchMode(xenomorph, state, respond);
            }
        }

        @SuppressWarnings("unchecked")
        var threatGraph = (Graph<T>) GRAPH;
        return state.responding ? threatGraph : graph;
    }

    /** Entering or leaving: the old graph's plans are dropped so neither runs on into the other. */
    private static void switchMode(Xenomorph xenomorph, State state, boolean respond) {
        state.responding = respond;

        if (xenomorph instanceof GOAPUser<?> user) {
            var agent = user.blib$getGOAPAgentOrNull();

            if (agent != null) {
                agent.getBackingAgent().abandonPlan();
            }
        }

        if (respond) {
            xenomorph.setTarget(null);
        }
    }

    // ------------------------------------------------------------------------------------------------ the graph

    private static final StateKey<UUID> KEY_TARGET = StateKey.sensed("threat_target");

    private static final StateKey<Integer> KEY_WORK_START = StateKey.sensed("threat_work_started");

    public static final Sensor.Mono<Xenomorph, Boolean> HAS_THREAT = Sensors.map(
        StateKey.sensed("has_threat"),
        xenomorph -> find(xenomorph) != null
    );

    public static final Action<Xenomorph> STOP_THREAT = com.blib.api.common.goap.v1.action.BLibAction.<Xenomorph>builder("StopThreatAction")
        .addMasks(com.blib.api.common.goap.v1.action.ActionMasks.MOVE)
        .addPrecondition(HAS_THREAT.key(), Expressions.Boolean.isTrue())
        .addEffect(HAS_THREAT.key().asDerived(), false)
        .withPerformCallback(ThreatResponse::perform)
        .withFinishCallback(NeoMoveToPosAction::onFinish)
        .build();

    public static final Goal STOP_THREAT_GOAL = Goal.builder("StopThreatGoal")
        .addPrecondition(HAS_THREAT.key(), Expressions.Boolean.isTrue())
        .addDesiredCondition(HAS_THREAT.key().asDerived(), Expressions.Boolean.isFalse())
        .build();

    public static final Graph<Xenomorph> GRAPH = Graph.<Xenomorph>builder()
        .addGoal(STOP_THREAT_GOAL)
        .addAction(STOP_THREAT)
        .addSensor(HAS_THREAT)
        // The shared replan policy reads is_on_fire / health_ratio.
        .apply(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.XenomorphGOAP::addSensorsPackage)
        .build();

    private static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();

        if (!(xenomorph.level() instanceof ServerLevel level)) {
            return Action.Signal.ABORT;
        }

        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var found = find(xenomorph);

        if (found == null) {
            return Action.Signal.ABORT;
        }

        // A nearer one may have started: always go for the nearest; switching resets the tearing.
        if (!found.id().equals(blackboard.getOrDefault(KEY_TARGET, (UUID) null))) {
            blackboard.set(KEY_TARGET, found.id());
            blackboard.set(KEY_WORK_START, -1);
        }

        var target = found.threat().position();

        if (xenomorph.position().distanceToSqr(target) <= WORK_RANGE_SQR) {
            xenomorph.getLookControl().setLookAt(target);
            var started = blackboard.getOrDefault(KEY_WORK_START, -1);

            if (started < 0) {
                blackboard.set(KEY_WORK_START, xenomorph.tickCount);
                xenomorph.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                return Action.Signal.CONTINUE;
            }

            if (xenomorph.tickCount % 5 == 0) {
                xenomorph.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            }

            if (xenomorph.tickCount - started < WORK_TICKS) {
                return Action.Signal.CONTINUE;
            }

            found.threat().defuse(level, xenomorph);
            blackboard.set(KEY_TARGET, null);
            blackboard.set(KEY_WORK_START, -1);
            return Action.Signal.CONTINUE;
        }

        var result = NeoMoveToPosAction.perform(context, target, RUSH_SPEED, true);

        return switch (result) {
            case MOVING, FINISHED -> Action.Signal.CONTINUE;
            default -> {
                state(xenomorph).unreachableUntil.put(found.id(), level.getGameTime() + UNREACHABLE_TICKS);
                blackboard.set(KEY_TARGET, null);
                blackboard.set(KEY_WORK_START, -1);
                yield Action.Signal.ABORT;
            }
        };
    }
}
