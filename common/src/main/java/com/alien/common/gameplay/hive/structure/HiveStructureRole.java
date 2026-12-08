package com.alien.common.gameplay.hive.structure;

import org.jetbrains.annotations.Nullable;

/**
 * The structural role a claimed chunk plays in a hive's built layout, so the planner and placer can reason about the
 * layout without re-deriving it from blocks. Separate from {@code claimedChunks} (territory) and
 * {@code decoratedChunks} (resin spread): a chunk can be claimed long before a role is assigned. {@link #UNASSIGNED} is
 * the default.
 */
public enum HiveStructureRole {

    UNASSIGNED,
    QUEEN_CHAMBER_CENTER,
    QUEEN_CHAMBER_PART,
    ROYAL_HALLWAY,
    HALLWAY,
    CHAMBER,
    JUNCTION,
    JELLY_CHAMBER;

    /**
     * Null-safe lookup by name for NBT. Returns {@link #UNASSIGNED} for null or unknown names, so a newer save doesn't
     * crash the load.
     */
    public static HiveStructureRole byName(@Nullable String name) {
        if (name == null) {
            return UNASSIGNED;
        }
        for (var role : values()) {
            if (role.name().equals(name)) {
                return role;
            }
        }
        return UNASSIGNED;
    }
}
