package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.hive.id.HiveLocationId;

/**
 * Links a materialized entity to the {@link HiveParty} that spawned it, keyed by {@link HiveLocationId}. Not saved on
 * the entity: after a restart the member reloads as an ordinary reserve xenomorph. {@link HiveParty}'s persisted
 * {@code materializedMembers} stays the source of truth; this only drives party behaviour, currently the
 * biomass-hunting party's THREAT_2 bypass in {@code AlienPredicates}.
 */
public record PartyMembership(
    HiveLocationId sourceLocationId,
    HivePartyId partyId
) {}
