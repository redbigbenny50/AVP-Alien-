package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.data.AlienAdvancements;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LineageRemovalReason;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;

/**
 * Lineage death check, run from {@link com.alien.common.gameplay.hive.location.HiveLocationRegistry#tick} with no grace
 * period. A lineage with no members kills its owned locations that also have no reliable population (loaded xenos plus
 * local reserves, as on the boss bar); with no members and no locations it is removed
 * ({@link LineageRemovalReason.NoLocationsRemain}). Reserves count, so a memberless lineage with banked population
 * lives.
 */
public final class LineageDeathHandler {

    private LineageDeathHandler() {}

    /**
     * Each lineage is evaluated once per this many ticks, bucketed by id hash so work spreads across ticks; about once
     * a second is enough here.
     */
    private static final int LINEAGE_BUCKET_TICKS = 20;

    /** Offset within the bucket window, distinct per scan, so one lineage's economy tasks land on different ticks. */
    private static final int BUCKET_PHASE = 13;

    /** Reused snapshot buffer for the per-tick faction scan (server thread only), so the scan allocates nothing. */
    private static final java.util.List<net.minecraft.resources.ResourceLocation> SCAN_SCRATCH =
        new java.util.ArrayList<>();

    public static void scanAndKill(MinecraftServer server) {
        var deathQueue = new ArrayList<ResourceLocation>();
        var currentTick = server.overworld().getGameTime();

        SCAN_SCRATCH.clear();
        SCAN_SCRATCH.addAll(Alien.MOD.factions().getAllIds());
        for (var factionId : SCAN_SCRATCH) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            // Noticing an empty lineage a second later changes nothing; dormancy still runs first (see
            // HiveLocationRegistry).
            if (Math.floorMod(currentTick - factionId.hashCode(), LINEAGE_BUCKET_TICKS) != BUCKET_PHASE) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }

            if (!faction.membership().getMembers().isEmpty()) {
                continue;
            }

            if (!lineage.locationsById().isEmpty()) {
                // Kill all owned locations; the now locationless lineage dies on the next check.
                killOwnedLocations(server, factionId, lineage);
            }

            // After location cleanup (or if locations were already empty), the lineage is dead.
            if (lineage.locationsById().isEmpty()) {
                deathQueue.add(factionId);
            }
        }

        for (var lineageId : deathQueue) {
            kill(server, lineageId);
        }
    }

    private static void killOwnedLocations(
        MinecraftServer server,
        ResourceLocation lineageId,
        LineageFactionData lineage
    ) {
        var serverLevel = server.getLevel(lineage.dimension());
        if (serverLevel == null) {
            Alien.LOGGER.warn(
                "Hive: lineage {} has 0 members but its dimension {} is not loaded — skipping owned-location cleanup",
                lineageId,
                lineage.dimension().location()
            );
            return;
        }

        var killable = new ArrayList<HiveLocation>();
        for (var location : new ArrayList<>(lineage.locationsById().values())) {
            // Same rule as LocationDormancyTask: an unloaded hive's headcount reads zero because its members are saved
            // in unloaded chunks, and a hive whose queen lives is never "empty".
            if (
                location.isAlive()
                    && location.founderId() == null
                    && LocationDormancyTask.anyClaimedChunkLoaded(serverLevel, location)
                    && CastePopulation.totalReliableXenomorphPopulation(location) + CastePopulation.awayXenomorphCount(location) == 0
            ) {
                killable.add(location);
            }
        }

        if (killable.isEmpty()) {
            return;
        }

        Alien.LOGGER.info(
            "Hive: lineage {} has 0 members; killing {} owned location(s) with no reliable population",
            lineageId,
            killable.size()
        );

        for (var location : killable) {
            LocationDeathHandler.killNaturalDecay(serverLevel, location, lineage);
        }
    }

    /**
     * Forces lineage death now: sets the removal reason and removes it from BLib. Returns false if it was already dead.
     */
    public static boolean kill(MinecraftServer server, ResourceLocation lineageId) {
        var faction = Alien.MOD.factions().get(lineageId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
            return false;
        }

        grantKillLineageAdvancement(server, lineage);
        lineage.setRemovalReason(new LineageRemovalReason.NoLocationsRemain());
        Alien.MOD.factions().remove(lineageId);

        Alien.LOGGER.info(
            "Hive: lineage {} dead (no locations remain); faction removed",
            lineageId
        );
        return true;
    }

    private static void grantKillLineageAdvancement(MinecraftServer server, LineageFactionData lineage) {
        var playerId = lineage.lineageKillCreditPlayerId();
        if (playerId == null) {
            return;
        }

        var player = server.getPlayerList().getPlayer(playerId);
        if (player != null) {
            AlienAdvancements.KILL_A_LINEAGE.grant(player);
        }
    }

}
