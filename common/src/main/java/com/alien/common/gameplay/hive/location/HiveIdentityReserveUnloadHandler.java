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

    /**
     * Put on a queen just before she is discarded for a hand-off (after her saved copy was taken), so the removal
     * diagnostic logs it as routine rather than as a vanished queen.
     */
    public static final String HANDED_OFF_TAG = "avp_alien.handed_off";

    public static boolean returnUnloaded(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        // A daughter still walking to her site (LOCATION phase) is handed to a founder convoy when she unloads, so her
        // hive still gets founded while no player is around (see AbstractSpreadAttempt.tryHandOffTravellingQueen).
        if (tryHandOffTravellingQueen(alien)) {
            return true;
        }

        // Never virtualize queens and empresses: a founder carries the lineage and may ride an ovipositor that would be
        // orphaned, so she must survive unload as a real entity.
        if (
            !alien.getType().is(AlienEntityTypeTags.XENOMORPHS)
                || alien.getType().is(AlienEntityTypeTags.QUEENS)
                || alien.isRemoved()
                // Carrying something (a captured host, a hauled egg, facehuggers): it saves with its chunk and keeps
                // its load, instead of being banked while its rider is dropped where it stood.
                || alien.isVehicle()
                || alien.convoyMembership() != null
                || isSomeonesSpecimen(alien)
                // Leashed, netted, frozen, chained, corded or carried: a player's captive stays a real entity and saves
                // with its chunk. Banked here, it was deleted the moment its chunk unloaded.
                || HiveCaptives.mustStayInWorld(alien)
                // Mid-molt (a heavy becoming a queen): banking her as a count would lose the molt, and its jelly and
                // daughter slot are already spent. She saves with her chunk and finishes when it loads.
                || alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph molting
                    && molting.getCocoonManager().shouldRunCocoonAction()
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

        // Mark the owning lineage dirty: BLib only saves faction data marked dirty. The location tick marks it too, but
        // marking it here means the deposit is saved even if the world saves before the next tick, so workers never
        // vanish on relog. ConvoyMemberTracker.returnToReserves does the same.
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
     * As the unload hand-off, for a daughter frozen in a chunk that is loaded but no longer simulated (see
     * {@code TravellingDaughters}). Discards her when she was handed over.
     *
     * @return true if she was handed over
     */
    public static boolean handOffFrozenDaughter(
        com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
    ) {
        if (queen.isRemoved() || !tryHandOffTravellingQueen(queen)) {
            return false;
        }
        queen.discard();
        return true;
    }

    /**
     * Sends an unloading, still-travelling daughter queen (raised by a hive, or adopted into one) on to her site as a
     * founder convoy. Nothing is charged: a raised daughter was paid for when she was promoted, and an adopted queen
     * was never part of the hive's reserves.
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
        // Only a daughter a hive raised (or adopted into one): a wild or player-placed queen keeps walking as herself.
        if (!queen.getLifecyclePhaseManager().isRaisedDaughter()) {
            return false;
        }
        // A queen fed a jelly block is digging to become an empress; a convoy founding would make her an ordinary
        // queen.
        if (queen.getLifecyclePhaseManager().isForcedEmpressPending()) {
            return false;
        }
        // Already delivered: a daughter who arrived by convoy is seated at her new hive and keeps her saved LOCATION
        // phase until her next tick hands her off. Sending her on again would mint a second hive for one queen.
        if (queen.getPendingDaughterLocationId() != null || foundsALiveHive(queen)) {
            return false;
        }
        // A LOCATION-phase queen shouldn't have a sack yet, but never discard one that does: it would strand the sack.
        if (queen.hasOvipositor()) {
            return false;
        }
        if (!(queen.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            return false;
        }
        // Someone's specimen, or held (chained, carried, leashed, riding): she is not travelling on her own, so she is
        // kept as she is. The cage check is the costly one, so it comes last.
        if (
            isSomeonesSpecimen(queen)
                || com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isHeld(queen)
                || queen.isInhibited()
                || queen.isPassenger()
                || queen.isLeashed()
                || com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, queen)
        ) {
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

        // The convoy leaves from the nearest live location of her lineage, usually her mother hive.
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

        // When no site is free (lineage caps, every candidate taken), she must not be discarded: return false so she
        // saves with her chunk and carries on walking when it loads again.
        var founded = com.alien.common.gameplay.hive.growth.AbstractSpreadAttempt.tryHandOffTravellingQueen(
            level.getServer(),
            lineageId,
            lineage,
            source,
            queen,
            queen.getLifecyclePhaseManager().getAnchor(),
            level.getGameTime()
        );

        if (founded == null) {
            return false;
        }

        // She is discarded next; drop her memberships so her lineage does not list a queen that no longer exists.
        removeHiveOwnership(queen);
        lineage.markDirty();
        queen.addTag(HANDED_OFF_TAG);
        return true;
    }

    private static boolean foundsALiveHive(com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen) {
        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(queen.getUUID())) {
            if (location.isAlive() && queen.getUUID().equals(location.founderId())) {
                return true;
            }
        }
        return false;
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
