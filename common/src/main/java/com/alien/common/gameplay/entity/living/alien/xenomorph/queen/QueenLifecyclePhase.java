package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

/**
 * Life-cycle phases an adult, never-founded queen passes through before the founding system takes over:
 * {@link #DEVELOPING}, {@link #LOCATION}, {@link #HIBERNATION}, then the inert {@link #FOUNDING_HANDOFF}. The first
 * three are driven by {@link QueenLifecyclePhaseManager}. Founding state lives on {@code HiveLocation}, and capture
 * states (incapacitated / inhibited) are separate flags that can apply in any phase.
 */
public enum QueenLifecyclePhase {

    /** First 5 minutes after adulting. No hive behaviour; she can fight, be downed, be captured. Timer only. */
    DEVELOPING,

    /** Picks a target Y from weighted bands and digs to a committed anchor. */
    LOCATION,

    /**
     * Clears a small pocket at the anchor and sleeps (3 days wild, 1 day hand-placed), waking to found if undisturbed.
     */
    HIBERNATION,

    /** Terminal, inert: the existing founding/established systems own the queen from here on. */
    FOUNDING_HANDOFF;

    public static QueenLifecyclePhase byNameOrDefault(String name, QueenLifecyclePhase fallback) {
        for (var phase : values()) {
            if (phase.name().equals(name)) {
                return phase;
            }
        }
        return fallback;
    }
}
