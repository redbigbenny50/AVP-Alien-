package com.alien.common.gameplay.hive.party;

import java.util.Objects;
import java.util.UUID;

/**
 * Stable per-party identifier wrapping a {@link UUID}. Separate from {@code ConvoyId}: parties are a hive-level
 * concept, apart from the empress convoy system (see {@code HiveParty}).
 */
public record HivePartyId(UUID value) {

    public HivePartyId {
        Objects.requireNonNull(value, "HivePartyId value");
    }

    public static HivePartyId fresh() {
        return new HivePartyId(UUID.randomUUID());
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
