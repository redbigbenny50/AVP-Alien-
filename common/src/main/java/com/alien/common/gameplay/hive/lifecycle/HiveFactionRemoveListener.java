package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.resources.ResourceLocation;

/**
 * Defensive cleanup when BLib removes a lineage faction: drops registry entries pointing at it. LineageDeathHandler
 * already does this normally; this catches admin removals, NBT-corruption recoveries and other paths. Wired via
 * {@code MOD.events().onFactionRemove().register(...)}.
 */
public final class HiveFactionRemoveListener {

    private HiveFactionRemoveListener() {}

    public static void onFactionRemoved(ResourceLocation factionId) {
        if (!LineageIds.isLineageId(factionId)) {
            return;
        }

        // Defensively unregister any lingering registry entries.
        var locationIds = new java.util.LinkedHashSet<>(HiveLocationRegistry.INSTANCE.byLineage(factionId));
        for (var locationId : locationIds) {
            HiveLocationRegistry.INSTANCE.unregister(locationId);
        }

        if (!locationIds.isEmpty()) {
            Alien.LOGGER.info(
                "Hive: faction-remove cleanup for {} — unregistered {} locations",
                factionId,
                locationIds.size()
            );
        }
    }
}
