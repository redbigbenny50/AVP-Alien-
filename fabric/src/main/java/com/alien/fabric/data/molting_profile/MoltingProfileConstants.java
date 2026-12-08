package com.alien.fabric.data.molting_profile;

import com.alien.common.model.lifecycle.growth.MoltPhase;

import java.util.List;

public class MoltingProfileConstants {

    // Chestbursters grow from 100% to 125% scale in 3 phases. Molting gates growth (a stage lasts max(growth, molt)),
    // so 3 x (25s + 10s) = 2100 ticks keeps it inside the 3000-tick chestburster stage. Molts only advance while the
    // alien is calm, so a burster under attack overruns its timer.
    public static final float CHESTBURSTER_START_SCALE = 1.0F;

    public static final float CHESTBURSTER_END_SCALE = 1.25F;

    public static final List<MoltPhase> CHESTBURSTER_PHASES = uniformPhases(3, 25, 10);

    // Drones start at 90% of full size and grow to 100% over 1 minute in 3 phases.
    public static final float DRONE_START_SCALE = 0.9F;

    public static final float DRONE_END_SCALE = 1.0F;

    public static final List<MoltPhase> DRONE_PHASES = uniformPhases(3, 10, 10);

    // Adolescents grow from 100% to 125% scale in 3 phases, sized to the shortest branch (1500 ticks to a runner or
    // spitter): 3 x (12s + 5s) = 1020 ticks.
    public static final float ADOLESCENT_START_SCALE = 1.0F;

    public static final float ADOLESCENT_END_SCALE = 1.25F;

    public static final List<MoltPhase> ADOLESCENT_PHASES = uniformPhases(3, 12, 5);

    // Royal and predalien keep 3 x (40s + 20s) = 3600 ticks; their 6000-tick stages aren't gated by it. Separate so
    // retuning the xenomorph ladder doesn't change them.
    public static final List<MoltPhase> ROYAL_CHESTBURSTER_PHASES = uniformPhases(3, 40, 20);

    public static final List<MoltPhase> ROYAL_ADOLESCENT_PHASES = uniformPhases(3, 40, 20);

    public static final List<MoltPhase> PREDALIEN_CHESTBURSTER_PHASES = uniformPhases(3, 40, 20);

    public static final List<MoltPhase> PREDALIEN_ADOLESCENT_PHASES = uniformPhases(3, 40, 20);

    // Praetorians start at 66% of full size and grow to 100% over 10 minutes in 3 phases.
    public static final float PRAETORIAN_START_SCALE = 0.66F;

    public static final float PRAETORIAN_END_SCALE = 1.0F;

    public static final List<MoltPhase> PRAETORIAN_PHASES = uniformPhases(3, 140, 60);

    // Queens start at 85% of full size and grow to 100% over 15 minutes in 3 phases.
    public static final float QUEEN_START_SCALE = 0.85F;

    public static final float QUEEN_END_SCALE = 1.0F;

    public static final List<MoltPhase> QUEEN_PHASES = uniformPhases(3, 220, 80);

    private static List<MoltPhase> uniformPhases(int count, int idleSeconds, int moltSeconds) {
        var phase = new MoltPhase(idleSeconds * 20, moltSeconds * 20);
        var phases = new java.util.ArrayList<MoltPhase>(count);

        for (int i = 0; i < count; i++) {
            phases.add(phase);
        }

        return List.copyOf(phases);
    }
}
