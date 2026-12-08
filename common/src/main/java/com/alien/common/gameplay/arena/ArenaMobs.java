package com.alien.common.gameplay.arena;

import net.minecraft.world.entity.Entity;

/**
 * Mobs fighting in an avp_predator arena: all hive mechanics are off for them. avp_predator marks arena mobs with the
 * entity tag {@code avp_arena}, so this needs nothing from that mod. Read by LocationMembership.join, HiveManager.tick,
 * MoltingManager.tick, IsolatedRoyalAscension.tick, QueenLifecyclePhaseManager.tick and the queen/empress
 * OvipositorManager.tick.
 */
public final class ArenaMobs {

    public static final String TAG = "avp_arena";

    private ArenaMobs() {}

    public static boolean isArenaMob(Entity entity) {
        return entity.getTags().contains(TAG);
    }
}
