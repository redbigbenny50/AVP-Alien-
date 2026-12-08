package com.alien.common.gameplay.hive.vent;

import org.jetbrains.annotations.Nullable;

/**
 * What a vent is for, recorded when it is placed rather than guessed from its Y against the heightmap (which misjudged
 * buried vents as "near the surface").
 */
public enum VentKind {

    /**
     * Part of the hive structure, stamped inside the slab: the internal duct network. Egg haulers shortcut through
     * these and defenders emerge from them; parties never use them as a door outside.
     */
    STRUCTURE,

    /**
     * Placed by a xenomorph beyond the structure slab, at cave mouths and openings next to the hive; biomass hunters
     * and attack parties launch from these. Defenders never emerge here, as they would strand themselves far from the
     * intruder.
     */
    FRONTIER,

    /**
     * Dropped by a surface party in the open: the hive's front door, and the only vent a host-hunt party uses to launch
     * or bring a captive back.
     */
    SURFACE,

    /**
     * A beachhead: placed by an invading hive on ground it bought inside a rival's territory, as a door for its attack
     * parties. A party door but never a defender emergence (same reason as FRONTIER). Never inferred:
     * {@code classifyUntagged} must not return it, so an untagged vent falls back to the positional rules.
     */
    INVADER;

    /** Parse a persisted name, tolerating anything unrecognised (returns null so the vent is re-classified). */
    public static @Nullable VentKind byName(String name) {
        for (var kind : values()) {
            if (kind.name().equals(name)) {
                return kind;
            }
        }
        return null;
    }

    /** Vents a party may launch from or return to. */
    public boolean isPartyDoor() {
        return this == SURFACE || this == FRONTIER || this == INVADER;
    }

    /** Vents a defender may safely emerge from: inside the hive, or at its front door. */
    public boolean isDefenderEmergence() {
        return this == STRUCTURE || this == SURFACE;
    }
}
