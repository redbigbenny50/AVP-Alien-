package com.alien.common.gameplay.hive.structure;

import net.minecraft.world.level.ChunkPos;

import java.util.List;

/**
 * A hive's intended layout, decided at founding before any corridors are routed: spaced room {@link Goal}s (a room type
 * at a target chunk) plus per-side {@link #exits} on the footprint edge. The router carves corridors from the core to
 * each goal and exit. Derived deterministically from a per-location seed, so the same spot regenerates the same plan.
 */
public record HiveBlueprint(
    List<Goal> goals,
    List<ChunkPos> exits
) {

    /** One planned room: a type (e.g. chamber_host, chamber_egg, hub_2x2_4way) at a target chunk in the footprint. */
    public record Goal(
        String roomType,
        ChunkPos chunk
    ) {}
}
