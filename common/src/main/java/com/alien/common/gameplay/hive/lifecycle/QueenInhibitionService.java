package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;

/**
 * The inhibitor's effect on a queen's place in the hive system. It no longer gives her a claim: applying it just severs
 * her from her hive, as the first chain does (see {@link QueenCaptivity}). Old worlds may still hold a personal
 * inhibited claim; {@link #tearDownLegacyPersonalClaim} removes it the first time its queen ticks.
 */
public final class QueenInhibitionService {

    private QueenInhibitionService() {}

    /** Called when the inhibitor is applied: sever her from any hive. No claim is minted. Idempotent. */
    public static void onInhibited(ServerLevel level, Queen queen) {
        // No effect on an irradiated queen: that strain's territory belongs to the location, not to her.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
            return;
        }
        tearDownLegacyPersonalClaim(level, queen);
        severFromHives(queen);
    }

    /**
     * Severs a queen from her hive (inhibitor or first chain): clears her founder link and drops her lineage and
     * location memberships. The old hive becomes a normal queenless hive ({@link QueenlessMaturationTask} crowns a
     * successor) and only dies via {@link LineageDeathHandler}'s usual rules. Her variant faction membership stays.
     */
    public static void severFromHives(Queen queen) {
        if (!belongsToLineage(queen)) {
            return;
        }
        var member = FactionMember.entity(queen);
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getFactionIds(queen.getUUID()))) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            // Locations first (keeps the location-subset-of-lineage invariant), clearing founder links as we go.
            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (queen.getUUID().equals(location.founderId())) {
                    location.setFounderId(null); // Null founder means queenless; the growth and economy tasks expect
                                                 // this.
                    // Record a pending rescue campaign on her original hive. It stays dormant while she is inside the
                    // hive's slab (kin claw at her chains directly) and arms once she is taken outside. It holds her
                    // seat until it ends. Not in end-style hives, which run no convoys, so the campaign would never
                    // resolve.
                    if (location.rescueCampaign() == null && !location.isEndStyleHive()) {
                        location.setRescueCampaign(
                            new com.alien.common.gameplay.hive.party.RescueCampaign(queen.getUUID())
                        );
                    }
                }
                var locationFaction = Alien.MOD.factions().get(location.id().value());
                if (locationFaction != null) {
                    locationFaction.membership().removeMember(member);
                }
            }
            faction.membership().removeMember(member);
            Alien.LOGGER.info(
                "Inhibition: severed queen {} from old lineage {}; left queenless-but-alive with {} location(s)",
                queen.getUUID(),
                factionId,
                lineage.locationsById().size()
            );
        }
    }

    /**
     * Called when the inhibitor is removed: only clears a legacy personal claim. Her release grace is started by
     * {@link QueenCaptivity#tick} when she stops being captive.
     */
    public static void onReleased(ServerLevel level, Queen queen) {
        tearDownLegacyPersonalClaim(level, queen);
    }

    /**
     * Removes the personal one-chunk inhibited claim an old save may hold for this queen (releases its chunks and
     * unregisters it). No-op when she has none.
     */
    public static void tearDownLegacyPersonalClaim(ServerLevel level, Queen queen) {
        var location = findInhibitedLocation(queen);
        if (location == null) {
            return;
        }
        for (var chunk : new ArrayList<>(location.claimedChunks())) {
            HiveLocationClaims.release(level, location, chunk);
        }
        HiveLocationRegistry.INSTANCE.unregister(location.id());
        Alien.LOGGER.info(
            "Inhibition: removed the legacy personal claim {} of queen {} - captives no longer hold claims",
            location.id(),
            queen.getUUID()
        );
    }

    /** Her personal inhibited location (founded by her, flagged inhibited), or {@code null} if she has none. */
    public static HiveLocation findInhibitedLocation(Queen queen) {
        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(queen.getUUID())) {
            if (location.isInhibited() && queen.getUUID().equals(location.founderId())) {
                return location;
            }
        }
        return null;
    }

    private static boolean belongsToLineage(Queen queen) {
        for (var factionId : Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (LineageIds.isLineageId(factionId)) {
                return true;
            }
        }
        return false;
    }
}
