package com.alien.common.gameplay.arena;

import net.minecraft.world.entity.Entity;

/**
 * Nov 8 - mobs fighting in an avp_predator arena. [stated] "For alien specifically any kind of hive mechanics are
 * disabled for the spawned enemies that means queens can try to make hives or egg sacks praetorians dont try to evolve
 * etc."
 * <p>
 * avp_predator marks every arena mob with the plain entity tag {@code avp_arena}; reading it here needs nothing from
 * avp_predator, so this works (and costs nothing) with or without it installed. The gates that read it:
 * {@code LocationMembership.join} (no hive membership of any kind), {@code HiveManager.tick} (no settling to found),
 * {@code MoltingManager.tick} (no molting or evolving, valve included), {@code IsolatedRoyalAscension.tick} (no
 * self-crowning), {@code QueenLifecyclePhaseManager.tick} (no developing, locating or digging) and the queen and
 * empress {@code OvipositorManager.tick} (no egg sack, no founding chamber).
 */
public final class ArenaMobs {

    public static final String TAG = "avp_arena";

    private ArenaMobs() {}

    public static boolean isArenaMob(Entity entity) {
        return entity.getTags().contains(TAG);
    }
}
