package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.lifecycle.growth.GrowthStage;
import com.alien.common.registry.GrowthStageRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Matures a queenless location's leader toward queen. Runs on the slow scan inside
 * {@link com.alien.common.gameplay.hive.faction.LineageInvariantTask#scanAllWithLifecycle}. Waits one interval after
 * the leader changes, then calls {@link com.alien.common.gameplay.entity.living.alien.GrowthManager#forceGrow} with the
 * queen-track stage every {@code protoHiveStageInterval}. Skips cocooning, juvenile, queen and empress leaders, and
 * ignores the metamorphosis-effect requirement: the trigger is the hive's social state.
 */
public final class QueenlessMaturationTask {

    private QueenlessMaturationTask() {}

    public static void scanAll(MinecraftServer server) {
        var currentTick = server.overworld().getGameTime();
        var stageInterval = HiveLocationRegistry.INSTANCE.config().protoHiveStageInterval();

        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            if (lineage.empressId() != null || lineage.pendingEmpressEmergence()) {
                continue;
            }

            var serverLevel = server.getLevel(lineage.dimension());
            if (serverLevel == null) {
                continue;
            }

            for (var location : new java.util.ArrayList<>(lineage.locationsById().values())) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: the End's succession is the regent
                              // praetorian
                }
                if (!location.isAlive()) {
                    continue;
                }
                advanceLocation(serverLevel, faction, lineage, factionId, location, currentTick, stageInterval);
            }
        }
    }

    /** Public entry point for the debug command. Forces an advance even if the interval hasn't elapsed. */
    public static int forceAdvance(MinecraftServer server, ResourceLocation lineageId) {
        var faction = Alien.MOD.factions().get(lineageId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return 0;
        }
        if (lineage.empressId() != null) {
            return 0;
        }
        var serverLevel = server.getLevel(lineage.dimension());
        if (serverLevel == null) {
            return 0;
        }
        var advanced = 0;
        for (var location : new java.util.ArrayList<>(lineage.locationsById().values())) {
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                continue; // End-style: the End's succession is the regent
                          // praetorian
            }
            if (!location.isAlive()) {
                continue;
            }
            // Force-advance: pretend the interval already elapsed.
            location.setQueenlessMaturationLastAdvanceTick(0L);
            advanceLocation(serverLevel, faction, lineage, lineageId, location, server.overworld().getGameTime(), 0L);
            advanced++;
        }
        return advanced;
    }

    private static void advanceLocation(
        net.minecraft.server.level.ServerLevel serverLevel,
        com.blib.api.common.faction.v1.Faction<?> faction,
        LineageFactionData lineage,
        ResourceLocation lineageId,
        HiveLocation location,
        long currentTick,
        long stageInterval
    ) {
        var leaderId = location.leadership().getLeaderIdOrNull();
        if (leaderId == null) {
            // Dormant; clear any stale snapshot so a fresh leader restarts the timer cleanly.
            if (location.queenlessLeaderSnapshot() != null) {
                location.setQueenlessLeaderSnapshot(null);
                location.setQueenlessMaturationLastAdvanceTick(Long.MIN_VALUE);
            }
            return;
        }
        if (CastePopulation.countCaste(location, AlienEntityTypeTags.QUEENS) > 0) {
            return;
        }

        // countCaste counts loaded and banked queens (a banked one is raised by QueenSuccessionTask). A queen saved
        // in an unloaded chunk is in neither, so trust founderId.
        if (location.founderId() != null) {
            return;
        }

        // Leader UUID changed since last observation (first time or after a molt). Reset and wait.
        if (!leaderId.equals(location.queenlessLeaderSnapshot())) {
            location.setQueenlessLeaderSnapshot(leaderId);
            location.setQueenlessMaturationLastAdvanceTick(currentTick);
            // After a molt, re-add the new entity (a fresh UUID) to the lineage's membership. Idempotent.
            var entity = serverLevel.getEntity(leaderId);
            if (entity != null && !faction.membership().hasMember(com.blib.api.common.faction.v1.FactionMember.entity(entity))) {
                faction.membership().addEntity(entity);
                Alien.LOGGER.info(
                    "Hive: queenless leader {} re-joined lineage {} after cocoon transition",
                    leaderId,
                    lineageId
                );
            }
            return;
        }

        var entity = serverLevel.getEntity(leaderId);
        if (!(entity instanceof Xenomorph xenomorph) || !entity.isAlive()) {
            return;
        }
        // Already a queen or empress: nothing to mature (EmpressEmergenceTask handles empresses). A juvenile leader
        // can't be promoted, so skip it rather than stall the hive.
        if (AlienPredicates.isJuvenile(entity)) {
            return;
        }

        if (entity.getType().is(AlienEntityTypeTags.QUEENS) || entity.getType().is(AlienEntityTypeTags.EMPRESSES)) {
            return;
        }
        // Currently cocooning — let the in-flight molt finish.
        if (xenomorph.getCocoonManager().getState() != com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState.NONE) {
            return;
        }

        if (currentTick - location.queenlessMaturationLastAdvanceTick() < stageInterval) {
            return;
        }

        // What the crowning charged, so a molt that never starts can be refunded below.
        var chargedJelly = 0;
        var chargedFund = false;
        var priorStableTicks = 0L;
        var priorSampleTick = 0L;
        var priorSampleValue = 0;

        var stage = pickQueenTrackStage(entity.getType());
        if (stage == null) {
            // No reachable next form — e.g., a non-xenomorph or a dead-end caste. Stop maturing this leader.
            return;
        }

        if (stage.to().is(AlienEntityTypeTags.QUEENS)) {
            // The crowning molt itself is gated; earlier queen-track stages never are. A fresh location's fund starts
            // available, so only a second loss before the fund refills is denied.
            var config = HiveLocationRegistry.INSTANCE.config();

            // No crowning while at war or after losing one. Then the rescue hold: no replacement while a rescue
            // campaign for the captured queen is still running.
            if (com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.isExcludedFromQueenReplacement(location)) {
                Alien.LOGGER.info(
                    "Hive: crowning denied for leader {} (lineage {}) — {}",
                    leaderId,
                    lineageId,
                    location.hasLostAWar()
                        ? "the hive lost its war and is left to die rather than waste a slot"
                        : "the hive is at war - the fund and the jelly are needed for the fighting"
                );
                return;
            }

            if (location.rescueCampaign() != null) {
                Alien.LOGGER.info(
                    "Hive: crowning held for leader {} (lineage {}) — rescue campaign still active for the lost queen",
                    leaderId,
                    lineageId
                );
                return;
            }

            // An empress may refill a spent fund from a healthy sibling's (see EmpressRescueService).
            if (!location.firewallFundAvailable()) {
                com.alien.common.gameplay.hive.empress.EmpressRescueService.tryRescue(
                    serverLevel,
                    location,
                    lineage,
                    config
                );
            }

            if (!location.firewallFundAvailable()) {
                Alien.LOGGER.info(
                    "Hive: crowning denied for leader {} (lineage {}) — firewall fund still spent, {}/{} stable ticks accrued",
                    leaderId,
                    lineageId,
                    location.firewallStableAccruedTicks(),
                    config.firewallCooldownTicks()
                );
                return;
            }

            var jellyCost = config.firewallCrowningJellyCost();
            // Crowning may tap the vat stores when the bank alone can't cover it.
            com.alien.common.gameplay.hive.economy.JellyVatDisplay.coverShortfall(serverLevel, location, jellyCost);
            if (location.royalJelly() < jellyCost) {
                Alien.LOGGER.info(
                    "Hive: crowning denied for leader {} (lineage {}) — insufficient royal jelly ({}/{})",
                    leaderId,
                    lineageId,
                    location.royalJelly(),
                    jellyCost
                );
                return;
            }

            chargedJelly = jellyCost;
            chargedFund = true;
            priorStableTicks = location.firewallStableAccruedTicks();
            priorSampleTick = location.firewallBiomassSampleTick();
            priorSampleValue = location.firewallBiomassSampleValue();
            location.setRoyalJelly(location.royalJelly() - jellyCost);
            location.setFirewallFundAvailable(false);
            location.setFirewallStableAccruedTicks(0L);
            location.setFirewallBiomassSampleTick(Long.MIN_VALUE);
            location.setFirewallBiomassSampleValue(0);
        }

        var result = xenomorph.getGrowthManager().forceGrow(stage);
        location.setQueenlessMaturationLastAdvanceTick(currentTick);
        // The molt did not start: give back the jelly and the fund, or a queenless hive (which cannot refill the fund
        // without a queen) would be stuck queenless for good.
        if (
            chargedFund
                && !(result instanceof com.alien.common.gameplay.entity.living.alien.GrowthManager.GrowthResult.Success)
                && !(result instanceof com.alien.common.gameplay.entity.living.alien.GrowthManager.GrowthResult.CocoonStarted)
        ) {
            location.setRoyalJelly(location.royalJelly() + chargedJelly);
            location.setFirewallFundAvailable(true);
            location.setFirewallStableAccruedTicks(priorStableTicks);
            location.setFirewallBiomassSampleTick(priorSampleTick);
            location.setFirewallBiomassSampleValue(priorSampleValue);
        }
        Alien.LOGGER.info(
            "Hive: queenless maturation advanced leader {} ({}) → {} (lineage {}); growth result {}",
            leaderId,
            entity.getType().builtInRegistryHolder().key().location(),
            stage.to().builtInRegistryHolder().key().location(),
            lineageId,
            result.getClass().getSimpleName()
        );
    }

    /**
     * Picks the growth stage closest to queen for {@code from}: queens, then praetorians/crushers, then
     * warriors/prowlers. Other paths are dead ends and only picked if nothing on the queen track is available.
     */
    private static @Nullable GrowthStage pickQueenTrackStage(EntityType<?> from) {
        var candidates = GrowthStageRegistry.getCandidates(null, from);
        if (candidates.isEmpty()) {
            return null;
        }
        return pickByPriority(
            candidates,
            AlienEntityTypeTags.QUEENS,
            AlienEntityTypeTags.PRAETORIANS,
            AlienEntityTypeTags.CRUSHERS,
            AlienEntityTypeTags.WARRIORS,
            AlienEntityTypeTags.PROWLERS
        );
    }

    @SafeVarargs
    private static @Nullable GrowthStage pickByPriority(java.util.List<GrowthStage> candidates, TagKey<EntityType<?>>... priority) {
        for (var tag : priority) {
            for (var stage : candidates) {
                if (stage.to().is(tag)) {
                    return stage;
                }
            }
        }
        // Fallback: any candidate.
        return candidates.get(0);
    }

    /** Used by the inspect debug command. */
    public static @Nullable Entity peekLeader(MinecraftServer server, HiveLocation location) {
        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return null;
        }
        var leaderId = location.leadership().getLeaderIdOrNull();
        if (leaderId == null) {
            return null;
        }
        return serverLevel.getEntity(leaderId);
    }
}
