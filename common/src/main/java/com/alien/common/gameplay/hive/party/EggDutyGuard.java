package com.alien.common.gameplay.hive.party;

import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.world.entity.Entity;

/**
 * Guard for xenomorphs on egg or host duty. Party resolution refunds members and discards them, which would make a
 * carrier vanish mid-haul and drop its egg. A xenomorph carrying an egg is never drafted into a party or discarded by
 * one; it finishes the delivery and stays in the world as an ordinary member. It is not banked when the party returns
 * (PartyReturn skips it): banking it as well would duplicate it.
 */
public final class EggDutyGuard {

    private EggDutyGuard() {}

    /** True if this entity is carrying an ovomorph OR a captured host - either way, do not disturb it. */
    public static boolean isOnEggDuty(Entity entity) {
        for (var passenger : entity.getPassengers()) {
            if (passenger.getType().is(AlienEntityTypeTags.OVOMORPHS)) {
                return true;
            }
            // A captured host being carried to the chamber: discarding its captor would strand the capture.
            if (passenger.getType().is(AlienEntityTypeTags.HOSTS)) {
                return true;
            }
        }
        return false;
    }
}
