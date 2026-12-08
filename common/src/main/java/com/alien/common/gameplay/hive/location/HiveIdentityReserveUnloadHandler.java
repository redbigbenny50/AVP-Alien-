package com.alien.common.gameplay.hive.location;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.faction.v1.FactionMember;

import java.util.ArrayList;

public final class HiveIdentityReserveUnloadHandler {

    private HiveIdentityReserveUnloadHandler() {}

    public static boolean returnUnloaded(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        // A queen still walking to found (LOCATION phase) is handed to her mother hive's abstract spread attempt when
        // she unloads, so the hive still gets founded while no player is around.
        if (tryHandOffTravellingQueen(alien)) {
            return true;
        }

        // Never virtualize queens and empresses: a founder carries the lineage and may ride an ovipositor that would be
        // orphaned, so she must survive unload as a real entity.
        if (
            !alien.getType().is(AlienEntityTypeTags.XENOMORPHS)
                || alien.getType().is(AlienEntityTypeTags.QUEENS)
                || alien.isRemoved()
                || alien.convoyMembership() != null
                || isSomeonesSpecimen(alien)
        ) {
            return false;
        }

        // Last gate, since it is the most expensive (a chunk-store lookup per surrounding chunk): a caged specimen?
        if (
            alien.level() instanceof net.minecraft.server.level.ServerLevel containmentLevel
                && com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(containmentLevel, alien)
        ) {
            return false;
        }

        var returnLocation = HiveMemberLocationResolver.reserveReturnLocation(alien);
        if (returnLocation == null || !returnLocation.isAlive()) {
            removeHiveOwnership(alien);
            return false;
        }

        // Host-born xenos (and persistent ones) carry unique genes, so they bank as identity entries; an abstract entry
        // is only a type and a count. Reserve-made xenos take the royal's genes on spawning, so they stay fungible.
        // isHostBorn survives molts (see BroodBankTask).
        var carriesUniqueGenes = alien.isPersistenceRequired() || alien.isHostBorn();

        var returned = carriesUniqueGenes
            ? returnLocation.localReserves().addReturningIdentityMember(alien)
            : returnLocation.localReserves().addReturningMember(alien.getType(), 1);
        // A marked returner (crawl retreat, disbanded carve worker) refused by a full reserve joins the uncapped brood
        // bank instead.
        if (!returned && alien.isMarkedForReserveReturn()) {
            returned = returnLocation.localReserves().addBrood(alien.getType(), 1);
        }
        if (!returned) {
            return false;
        }

        // Mark the owning lineage dirty: BLib only saves faction data marked dirty, and this runs at chunk unload,
        // after the location stops ticking (which normally marks it). Without this the entity is discarded but the
        // deposit is never saved, so workers vanish on relog. ConvoyMemberTracker.returnToReserves does the same.
        markOwningLineageDirty(returnLocation);

        removeHiveOwnership(alien);

        // Untrack from its party, or the party banks it a second time when it resolves and finds no loaded entity.
        com.alien.common.gameplay.hive.party.PartyMemberDeath.untrack(alien);
        alien.clearPartyMembership();
        return true;
    }

    /**
     * Marks the lineage that owns this location dirty so BLib saves the deposit; mirrors
     * {@code ConvoyMemberTracker.markDirty}.
     */
    private static void markOwningLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction != null
                && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
        ) {
            lineage.markDirty();
        }
    }

    /**
     * Converts an unloading, still-travelling queen into an abstract spread attempt by her mother hive.
     *
     * @return true if she was handed over and should be discarded
     */
    private static boolean tryHandOffTravellingQueen(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        if (!(alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen)) {
            return false;
        }
        if (
            queen.getLifecyclePhaseManager()
                .getPhase() != com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase.LOCATION
        ) {
            return false; // seated, developing or hibernating: not travelling
        }
        // A LOCATION-phase queen shouldn't have a sack yet, but never discard one that does: it would strand the sack.
        if (queen.hasOvipositor()) {
            return false;
        }
        if (!(queen.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return false;
        }

        // Find her lineage by walking her faction ids, as every other abstract path does.
        com.alien.common.gameplay.hive.faction.LineageFactionData lineage = null;
        net.minecraft.resources.ResourceLocation lineageId = null;
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData found
            ) {
                lineage = found;
                lineageId = factionId;
                break;
            }
        }
        if (lineage == null) {
            return false;
        }

        // Her mother hive is the nearest live location of the lineage.
        com.alien.common.gameplay.hive.location.HiveLocation source = null;
        var bestDistance = Double.MAX_VALUE;
        for (var candidate : lineage.locationsById().values()) {
            if (!candidate.isAlive()) {
                continue;
            }
            var distance = candidate.centerPos().distSqr(queen.blockPosition());
            if (distance < bestDistance) {
                bestDistance = distance;
                source = candidate;
            }
        }
        if (source == null) {
            return false; // no hive to spread from; let her serialize as before
        }

        com.alien.common.gameplay.hive.growth.AbstractSpreadAttempt.tryRun(
            level.getServer(),
            lineageId,
            lineage,
            source,
            level.getGameTime()
        );
        lineage.markDirty();

        com.alien.Alien.LOGGER.info(
            "Hive: travelling queen {} unloaded - handed to abstract spread from {}",
            queen.getUUID(),
            source.id()
        );
        return true;
    }

    /**
     * Whether this xeno belongs to a player rather than a hive, so it must never be virtualized (which discards the
     * entity). A name tag or growth suppression marks it as a specimen.
     */
    private static boolean isSomeonesSpecimen(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        // Growth suppression (isPoisoned) is applied only deliberately, e.g. to zoo specimens, and the stray-adoption
        // fallback would otherwise drain a zoo built near a same-strain hive.
        return alien.hasCustomName() || alien.isPoisoned();
    }

    private static void removeHiveOwnership(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        var member = FactionMember.entity(alien);
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getFactionIds(alien.getUUID()))) {
            if (!HiveLocationIds.isHiveLocationId(factionId) && !LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction != null) {
                faction.membership().removeMember(member);
            }
        }
    }
}
