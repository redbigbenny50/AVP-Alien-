package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HiveRouter;

import net.minecraft.server.MinecraftServer;

/**
 * Keeps {@link HiveRouter}'s empress-influence set in step with the lineages. That flag drives the empress's larger
 * hive extent (footprint, second raid chamber, member and party caps, nuke scan). A reconcile rather than events: the
 * router's set is memory-only and must be re-asserted on load, and one rule covers election, death, exile and location
 * changes. Exiled remnants are excluded.
 */
public final class EmpressInfluenceSync {

    private EmpressInfluenceSync() {}

    /** Reconcile every location of every lineage, loaded or not. */
    public static void syncAll(MinecraftServer server) {
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            for (var location : lineage.locationsById().values()) {
                sync(location, lineage);
            }
        }
    }

    /**
     * Reconciles one location; cheap and idempotent. Writes both the router's set (which resets a finished hive so it
     * builds out to the larger footprint) and the location's read-hot mirror.
     */
    public static void sync(HiveLocation location, LineageFactionData lineage) {
        var shouldBeInfluenced = lineage.empressId() != null && !location.isExiled();
        // Compare against both stores: the router's set is empty after a restart while the saved mirror is true.
        if (
            location.isEmpressInfluenced() != shouldBeInfluenced
                || HiveRouter.isEmpressInfluenced(location) != shouldBeInfluenced
        ) {
            HiveRouter.setEmpressInfluence(location, shouldBeInfluenced);
            location.setEmpressInfluenced(shouldBeInfluenced);
        }
    }
}
