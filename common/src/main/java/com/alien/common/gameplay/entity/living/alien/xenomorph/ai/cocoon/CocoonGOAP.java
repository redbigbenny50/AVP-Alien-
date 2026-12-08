package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.cocoon;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.XenomorphGOAP;
import com.just.ai.goap.graph.Graph;

public class CocoonGOAP {

    public static final Graph<Xenomorph> GRAPH = Graph.<Xenomorph>builder()
        .addGoal(CocoonGoals.COCOON)
        .addAction(CocoonActions.COCOON)
        .addSensor(CocoonSensors.SHOULD_COCOON)
        // Base sensors only (no goals or actions): the shared replan policy reads is_on_fire / health_ratio, and
        // without them cocooning xenos log "no sensor exists for key" every replan.
        .apply(XenomorphGOAP::addSensorsPackage)
        .build();

    private CocoonGOAP() {
        throw new UnsupportedOperationException();
    }
}
