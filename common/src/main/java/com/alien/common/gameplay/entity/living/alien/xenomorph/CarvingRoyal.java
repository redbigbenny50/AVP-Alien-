package com.alien.common.gameplay.entity.living.alien.xenomorph;

import net.minecraft.world.entity.Mob;

/**
 * A royal that digs out her own founding chamber (the queen, and an empress forced in early). CarveSiteWork works
 * through this instead of casting to {@code Queen}, and asks {@link #canCarve()} instead of checking restraints.
 */
public interface CarvingRoyal {

    boolean isStandDigging();

    void setStandDigging(boolean value);

    /** Whether she is free to carve now. The queen checks her inhibitor and chains; the empress always can. */
    boolean canCarve();

    /** Spawns the small crew that digs alongside her, so a founding does not stall on one royal. */
    void spawnFoundingCrewForCarve();

    /** Lets CarveSiteWork move and navigate her without casting to a concrete royal type. */
    Mob asMob();
}
