package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.party.HiveParty;
import net.minecraft.server.level.ServerLevel;

/**
 * Whether a xenomorph is a drone sent out to fetch a host. Only members of an active {@link HiveParty.HostHunt} target
 * hosts for capture, so ordinary workers don't wander off dragging cows home. Once its party resolves it is off duty; a
 * host it is already carrying still gets delivered, because host delivery does not check this duty.
 */
public final class HostHuntDuty {

    private HostHuntDuty() {}

    public static boolean isOnHostHunt(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        var membership = xenomorph.partyMembership();
        if (membership == null) {
            return false;
        }
        var location = HiveLocationRegistry.INSTANCE.get(membership.sourceLocationId());
        if (location == null) {
            return false;
        }
        for (var party : location.parties()) {
            if (party instanceof HiveParty.HostHunt hostHunt && hostHunt.id().equals(membership.partyId())) {
                return true;
            }
        }
        return false;
    }
}
