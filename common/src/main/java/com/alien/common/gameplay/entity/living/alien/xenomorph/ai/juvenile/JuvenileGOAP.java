package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.juvenile;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.XenomorphGOAP;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;

/**
 * The juvenile's GOAP graph. The cocoon state machine is only advanced by the GOAP action {@code CocoonActions.COCOON}
 * (swapped in via {@code getActiveGOAPGraph}), so without an agent a juvenile that started a molt froze forever. The
 * base graph is sensors only, on purpose: its normal behaviour still lives in vanilla goals ({@code JuvenileMeleeGoal},
 * {@code AvoidEntityGoal}, {@code HuntPreyGoal}, {@code SettleToMoltGoal}); this just provides a live agent. Porting
 * those behaviours to GOAP is a possible next step.
 */
public class JuvenileGOAP {

    /**
     * Built per-caste rather than shared, because {@code GOAPUser<T>} wants a {@code Graph<T>} for the concrete class.
     * The contents are identical; only the type parameter differs.
     */
    public static <T extends Xenomorph> Graph<T> buildGraph() {
        return Graph.<T>builder()
            .apply(XenomorphGOAP::addSensorsPackage)
            .build();
    }

    /**
     * The same replan policy every adult caste uses. It reads {@code IS_ON_FIRE} and {@code HEALTH_RATIO}, both
     * registered by {@code addSensorsPackage}, so replans don't log "no sensor exists for key".
     */
    public static <T extends Xenomorph> Agent.Builder<T> applyAgentProperties(Agent.Builder<T> agentBuilder) {
        return XenomorphGOAP.applyBaseAgentProperties(agentBuilder);
    }

    private JuvenileGOAP() {
        throw new UnsupportedOperationException();
    }
}
