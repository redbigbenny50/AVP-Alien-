package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai;

import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.XenomorphGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveActions;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveGoals;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveSensors;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.hibernation.HibernationActions;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.hibernation.HibernationGoals;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.hibernation.HibernationSensors;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move.LocationMoveActions;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move.LocationMoveGoals;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move.LocationMoveSensors;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;

public class QueenGOAP {

    public static final Graph<Queen> GRAPH = Graph.<Queen>builder()
        .apply(XenomorphGOAP::applyBaseGraph)
        .apply(XenomorphGOAP::addResinPackage)
        .apply(XenomorphGOAP::addEggLayingPackage)
        .apply(QueenGOAP::addLocationMovePackage)
        .apply(QueenGOAP::addHibernationPackage)
        .apply(QueenGOAP::addFoundingMovePackage)
        .build();

    public static final Graph<Queen> OVIPOSITOR_GRAPH = Graph.<Queen>builder()
        // The shared queen replan policy reads is_on_fire / health_ratio, so this graph registers the base sensors too;
        // otherwise BLib warns "no sensor exists for key" each replan and those replan triggers never fire.
        .apply(XenomorphGOAP::addSensorsPackage)
        .apply(XenomorphGOAP::applyEggLayingOnlyGraph)
        .build();

    /**
     * Location-phase dig-to-anchor. Attached only to {@link #GRAPH}, never {@link #OVIPOSITOR_GRAPH}, and active only
     * for a never-founded queen in LOCATION with a committed anchor ({@link LocationMoveSensors#locationAnchorOrNull}
     * is null when the front-end is off).
     */
    public static Graph.Builder<Queen> addLocationMovePackage(Graph.Builder<Queen> graphBuilder) {
        graphBuilder.addGoal(LocationMoveGoals.BE_AT_ANCHOR);

        graphBuilder.addAction(LocationMoveActions.DIG_TO_ANCHOR);

        graphBuilder.addSensor(LocationMoveSensors.IS_LOCATING);
        graphBuilder.addSensor(LocationMoveSensors.IS_AT_ANCHOR);

        return graphBuilder;
    }

    /**
     * Hibernation behaviours, attached only to {@link #GRAPH}. {@link HibernationActions#HIBERNATE_HOLD} keeps her
     * asleep at the anchor and {@link HibernationActions#HIBERNATE_RETURN} walks her back after a disturbance. The
     * sub-state sensors are false when the front-end is off, so the package drops out with it.
     */
    public static Graph.Builder<Queen> addHibernationPackage(Graph.Builder<Queen> graphBuilder) {
        graphBuilder.addGoal(HibernationGoals.HIBERNATE);
        graphBuilder.addGoal(HibernationGoals.RETURN_TO_ANCHOR);

        graphBuilder.addAction(HibernationActions.HIBERNATE_HOLD);
        graphBuilder.addAction(HibernationActions.HIBERNATE_RETURN);

        graphBuilder.addSensor(HibernationSensors.IS_ASLEEP);
        graphBuilder.addSensor(HibernationSensors.IS_RETURNING);

        return graphBuilder;
    }

    /**
     * Founding navigate-to-center, attached only to {@link #GRAPH} so it cannot interfere with laying. Gated by
     * {@link FoundingMoveSensors#isEnabled()}.
     */
    public static Graph.Builder<Queen> addFoundingMovePackage(Graph.Builder<Queen> graphBuilder) {
        graphBuilder.addGoal(FoundingMoveGoals.BE_AT_CENTER);

        graphBuilder.addAction(FoundingMoveActions.GO_TO_CENTER);

        graphBuilder.addSensor(FoundingMoveSensors.IS_FOUNDING);
        graphBuilder.addSensor(FoundingMoveSensors.IS_AT_CENTER);

        return graphBuilder;
    }

    public static Agent.Builder<Queen> applyAgentProperties(Agent.Builder<Queen> agentBuilder) {
        return XenomorphGOAP.applyBaseAgentProperties(agentBuilder);
    }

    private QueenGOAP() {
        throw new UnsupportedOperationException();
    }
}
