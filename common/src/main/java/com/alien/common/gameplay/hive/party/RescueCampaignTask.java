package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.convoy.Convoy;
import com.alien.common.gameplay.hive.convoy.RaidDispatch;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;

/**
 * Recovery pipeline for captured queens, run on the slow lifecycle scan ({@code LineageInvariantTask}). A pending
 * {@link RescueCampaign} goes active once the queen is captive outside her hive's slab (inside it, kin work on her
 * chains via {@code QueenRescueManager}); active campaigns send rescue raids at the captor, and a raid that ends
 * without freeing her, or fails to form, is a failed attempt. When she is free the campaign clears (reseating her if
 * she is home and the seat is empty); at {@link RescueCampaign#MAX_ATTEMPTS} failures it clears and the firewall crowns
 * a replacement. Revenge on her death is handled in {@code Alien.die()}.
 */
public final class RescueCampaignTask {

    private RescueCampaignTask() {}

    public static void scanAll(MinecraftServer server) {
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            var serverLevel = server.getLevel(lineage.dimension());
            if (serverLevel == null) {
                continue;
            }
            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: no rescue campaigns; convoys of every type are off
                }
                var campaign = location.rescueCampaign();
                if (campaign != null) {
                    process(server, serverLevel, lineage, factionId, location, campaign);
                }
            }
        }
    }

    private static void process(
        MinecraftServer server,
        ServerLevel serverLevel,
        LineageFactionData lineage,
        net.minecraft.resources.ResourceLocation factionId,
        HiveLocation location,
        RescueCampaign campaign
    ) {
        var queen = serverLevel.getEntity(campaign.queenUuid()) instanceof Queen q ? q : null;

        // Lost-queen clock: a queen carried somewhere unloaded would otherwise never arm or fail her campaign, and
        // succession waits on open campaigns. See RescueCampaign.LOST_AFTER_UNSEEN_TICKS.
        var now = serverLevel.getGameTime();
        if (queen != null) {
            campaign.markSeen(now);
        } else if (
            campaign.markUnseen(
                now,
                serverLevel.isLoaded(location.centerPos()),
                // This runs once per lineage scan, so the cap on one counted gap must follow that interval; a fixed
                // value
                // would make the one-day limit take several days.
                2L * Math.max(
                    1L,
                    com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config()
                        .lineageScanIntervalTicks()
                )
            )
        ) {
            declareLost(server, lineage, factionId, location, campaign);
            return;
        }

        // Success: the queen is free (no chain and no inhibitor). Death is handled in die().
        if (queen != null && !com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)) {
            // Wait out any grace that actually blocks her (the 30 s kin grace anywhere, or the 5-minute one outside
            // every
            // slab), then give her seat back if she is home. Freed anywhere else she is her own queen and the campaign
            // clears.
            if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isGraceBlocking(queen)) {
                return;
            }
            var restored = location.withinSlab(queen.blockPosition().getY())
                && location.claimedChunks().contains(new ChunkPos(queen.blockPosition()))
                && com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.tryRestoreToOriginalHive(queen, location);
            if (!restored) {
                Alien.LOGGER.info(
                    "Hive: rescue succeeded — queen {} is free; clearing campaign at {}",
                    campaign.queenUuid(),
                    location.id()
                );
                location.setRescueCampaign(null);
            }
            lineage.markDirty();
            return;
        }

        if (!campaign.active()) {
            tryPromote(location, campaign, queen, lineage);
            return;
        }

        // Count a failure if the in-flight raid ended without success.
        if (campaign.hasActiveRaid()) {
            if (!raidStillActive(lineage, campaign)) {
                campaign.recordFailure();
                lineage.markDirty();
                Alien.LOGGER.info(
                    "Hive: rescue attempt failed ({}/{}) for queen {} at {}",
                    campaign.attemptsFailed(),
                    RescueCampaign.MAX_ATTEMPTS,
                    campaign.queenUuid(),
                    location.id()
                );
            } else {
                return; // raid still hunting; nothing to do this scan
            }
        }

        if (campaign.attemptsExhausted()) {
            Alien.LOGGER.info(
                "Hive: rescue exhausted for queen {} at {} — firewall may now crown a replacement",
                campaign.queenUuid(),
                location.id()
            );
            location.setRescueCampaign(null);
            lineage.markDirty();
            return;
        }

        // Attempts remain and no raid in flight: dispatch the next one.
        var captor = campaign.captorPlayerId() == null ? null : server.getPlayerList().getPlayer(campaign.captorPlayerId());
        if (captor == null) {
            // Captor offline or unknown: count it as a failed attempt.
            campaign.recordFailure();
            lineage.markDirty();
            return;
        }

        var raidId = RaidDispatch.dispatchRescue(server, lineage, factionId, location, captor);
        if (raidId == null) {
            // Failing to form a party counts as a failure.
            campaign.recordFailure();
        } else {
            campaign.setCurrentRaidId(raidId.value());
        }
        lineage.markDirty();
    }

    /**
     * Declares her lost, the same conversion her death runs: the captor (if known) becomes the hive's grudge, a revenge
     * raid goes after them if online, and the campaign closes so succession can crown in its usual order.
     */
    private static void declareLost(
        MinecraftServer server,
        LineageFactionData lineage,
        net.minecraft.resources.ResourceLocation factionId,
        HiveLocation location,
        RescueCampaign campaign
    ) {
        var captorId = campaign.captorPlayerId();
        if (captorId != null) {
            location.setGrudgePlayerId(captorId);
        }
        location.setRescueCampaign(null);
        lineage.markDirty();
        var captor = captorId == null ? null : server.getPlayerList().getPlayer(captorId);
        if (captor != null) {
            RaidDispatch.onQueenKilled(server, lineage, factionId, captor);
        }
        Alien.LOGGER.info(
            "Hive: queen {} counted as LOST by {} - unseen for {} ticks; {} - succession may now crown a replacement",
            campaign.queenUuid(),
            location.id(),
            campaign.unseenTicks(),
            captor != null ? "revenge raid sent at captor " + captorId : "no captor online, grudge stamped only"
        );
    }

    /** Promotes a pending campaign to active once the queen is captive AND outside this location's slab. */
    private static void tryPromote(HiveLocation location, RescueCampaign campaign, Queen queen, LineageFactionData lineage) {
        if (queen == null || !com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)) {
            return; // not captive (or not loaded)
        }
        var queenChunk = new ChunkPos(queen.blockPosition());
        if (location.claimedChunks().contains(queenChunk) && location.withinSlab(queen.blockPosition().getY())) {
            return; // still in her hive's slab, where her kin work on her chains
        }

        // Captive and outside her claim means lost. The captor is the nearest player right now; if nobody is nearby,
        // stay pending and retry next scan.
        var captor = nearestPlayer(queen);
        if (captor == null) {
            return;
        }

        campaign.activate(captor.getUUID());
        lineage.markDirty();
        Alien.LOGGER.info(
            "Hive: rescue campaign armed for lost queen {} (original hive {}), captor {}",
            campaign.queenUuid(),
            location.id(),
            captor.getUUID()
        );
    }

    private static net.minecraft.server.level.ServerPlayer nearestPlayer(Queen queen) {
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return null;
        }
        net.minecraft.server.level.ServerPlayer nearest = null;
        var nearestDistSqr = Double.MAX_VALUE;
        for (var player : serverLevel.players()) {
            if (player.isSpectator() || player.isCreative()) {
                continue;
            }
            var distSqr = player.distanceToSqr(queen);
            if (distSqr < nearestDistSqr) {
                nearestDistSqr = distSqr;
                nearest = player;
            }
        }
        return nearest;
    }

    private static boolean raidStillActive(LineageFactionData lineage, RescueCampaign campaign) {
        for (var convoy : lineage.convoys()) {
            if (
                convoy instanceof Convoy.Raid raid
                    && raid.id().value().equals(campaign.currentRaidId())
                    && !raid.returningHome()
            ) {
                return true;
            }
        }
        return false;
    }
}
