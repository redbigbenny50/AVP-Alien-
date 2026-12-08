package com.alien.common.gameplay.entity.living.alien.xenomorph.empress.ai;

import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.XenomorphGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;

public class EmpressGOAP {

    public static final Graph<Empress> GRAPH = Graph.<Empress>builder()
        .apply(XenomorphGOAP::applyBaseGraph)
        .apply(XenomorphGOAP::addResinPackage)
        .apply(XenomorphGOAP::addEggLayingPackage)
        .apply(EmpressGOAP::addFoundingMovePackage)
        .build();

    /**
     * Founding walk-to-centre, the queen's own package (QueenGOAP.addFoundingMovePackage). It finds the hive by
     * founder, so it works unchanged for an empress: while founding she walks to the centre and holds there. Normal
     * graph only; once her sack forms she is reproductive and it goes quiet.
     * EmpressOvipositorManager.seatAtFoundingCentre is the backstop.
     */
    public static Graph.Builder<Empress> addFoundingMovePackage(Graph.Builder<Empress> graphBuilder) {
        graphBuilder.addGoal(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveGoals.BE_AT_CENTER
        );

        graphBuilder.addAction(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveActions.GO_TO_CENTER
        );

        graphBuilder.addSensor(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveSensors.IS_FOUNDING
        );
        graphBuilder.addSensor(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move.FoundingMoveSensors.IS_AT_CENTER
        );

        return graphBuilder;
    }

    public static final Graph<Empress> OVIPOSITOR_GRAPH = Graph.<Empress>builder()
        .apply(XenomorphGOAP::applyEggLayingOnlyGraph)
        .build();

    public static Agent.Builder<Empress> applyAgentProperties(Agent.Builder<Empress> agentBuilder) {
        return XenomorphGOAP.applyBaseAgentProperties(agentBuilder);
    }

    private EmpressGOAP() {
        throw new UnsupportedOperationException();
    }
}
