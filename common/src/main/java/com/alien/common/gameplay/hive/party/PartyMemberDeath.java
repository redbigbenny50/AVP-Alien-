package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;

/**
 * Records the death of a party member, so resolution can tell "dead" from "not loaded": {@code getEntity(uuid)} is null
 * for both, and roaming members outside loaded chunks were being written off. A member that dies is untracked here, so
 * anything still tracked at resolution is alive and refunded.
 */
public final class PartyMemberDeath {

    private PartyMemberDeath() {}

    /** Called when an alien dies: if it was out with a party, remove it from that party's roster. */
    public static void onDeath(Alien alien) {
        untrack(alien);
    }

    /**
     * Removes {@code alien} from its party's member list, if it is in one. Also called when a member is virtualised on
     * chunk unload (which banks it), so resolution doesn't bank it twice.
     */
    public static void untrack(Alien alien) {
        var membership = alien.partyMembership();
        if (membership == null) {
            untrackUnmarked(alien);
            return;
        }
        var location = HiveLocationRegistry.INSTANCE.get(membership.sourceLocationId());
        if (location == null) {
            return;
        }
        for (var party : location.parties()) {
            if (!party.id().equals(membership.partyId())) {
                continue;
            }
            party.untrackMaterializedMember(alien.getUUID());
            return;
        }
    }

    /**
     * For parties that track members by id without stamping a membership (the surface party, and the internal host
     * party on purpose so its drone stays an interior sweeper). Without this a dead member stayed listed and was banked
     * as "unloaded". Searches its own hive's parties first, then every hive.
     */
    private static void untrackUnmarked(Alien alien) {
        var home = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver.reserveReturnLocation(alien);

        if (home != null && untrackFrom(home, alien)) {
            return;
        }

        // Home unresolved (its faction ties may already be gone): search every hive; party lists are short and this
        // only runs on a death or an unload.
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (location != home && untrackFrom(location, alien)) {
                return;
            }
        }
    }

    private static boolean untrackFrom(com.alien.common.gameplay.hive.location.HiveLocation location, Alien alien) {
        for (var party : location.parties()) {
            if (party.untrackMaterializedMember(alien.getUUID()) != null) {
                return true;
            }
        }

        return false;
    }
}
