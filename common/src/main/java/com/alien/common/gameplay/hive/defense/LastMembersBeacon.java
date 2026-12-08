package com.alien.common.gameplay.hive.defense;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.location.HiveCaptives;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.network.payload.S2CLastMembersPayload;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;

/**
 * Makes a dying hive's last members findable. When a hive that has been bigger than {@link #THRESHOLD} is down to that
 * many free members (captives excluded) and a player is in its territory: banked reserves are let out through its vents
 * a few at a time, and the loaded free members glow through walls for players inside the claim only. Runs once a second
 * per loaded hive.
 */
public final class LastMembersBeacon {

    public static final int THRESHOLD = 10;

    private static final int RELEASED_PER_BEAT = 4;

    private static final int VENT_SEARCH_CHUNKS = 8;

    private LastMembersBeacon() {}

    public static void tick(ServerLevel level, HiveLocation location) {
        var claim = location.claimedChunks();
        var total = CastePopulation.totalReliableXenomorphPopulation(location);
        // Only a hive that has been bigger than the threshold: a young hive with a handful of drones isn't dying.
        var active = total > 0 && total <= THRESHOLD && location.peakXenomorphCount() > THRESHOLD;

        var inTerritory = new ArrayList<ServerPlayer>();
        if (active) {
            for (var player : level.players()) {
                if (claim.contains(new ChunkPos(player.blockPosition()))) {
                    inTerritory.add(player);
                }
            }
            if (inTerritory.isEmpty()) {
                active = false;
            }
        }

        var ids = "";
        if (active) {
            releaseBank(level, location);
            var list = new ArrayList<String>();
            var captured = HiveCaptives.capturedOf(location);
            for (var entry : location.loadedMembersByType().entrySet()) {
                if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                    continue;
                }
                for (var id : entry.getValue()) {
                    var entity = captured.contains(id) ? null : level.getEntity(id);
                    if (entity != null && entity.isAlive()) {
                        list.add(String.valueOf(entity.getId()));
                    }
                }
            }
            ids = String.join(",", list);
        }

        // Sent every beat; the client lets the outline lapse a few seconds after the last one, so no clear message is
        // needed. The outline follows the hiveMemberLocator game rule (on by default); the bank release doesn't.
        if (active && level.getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.HIVE_MEMBER_LOCATOR)) {
            var payload = new S2CLastMembersPayload(ids);
            for (var player : inTerritory) {
                Alien.MOD.networking().sendToClient(player, payload);
            }
        }
    }

    /** Lets banked members out at the vents nearest the hive centre, a few per beat, until the bank is empty. */
    private static void releaseBank(ServerLevel level, HiveLocation location) {
        var reserves = location.localReserves();
        if (reserves.getReliableCountMatching(type -> type.is(AlienEntityTypeTags.XENOMORPHS)) <= 0) {
            return;
        }
        var vents = HiveVents.ventsNear(location.ventManager(), location.centerPos(), VENT_SEARCH_CHUNKS, null);
        if (vents.isEmpty()) {
            return;
        }
        var released = 0;
        var ventIndex = 0;
        for (var type : reserves.getReliableAvailableEntityTypes()) {
            if (!type.is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            while (released < RELEASED_PER_BEAT && reserves.getReliableCount(type) > 0) {
                var vent = vents.get(ventIndex++ % vents.size());
                var emergence = HiveVents.emergencePosNear(level, vent);
                if (emergence == null || HiveLoadedSpawner.trySpawnFromReserves(level, location, type, emergence) == null) {
                    // A blocked mouth or refused draw: try again next beat.
                    return;
                }
                released++;
            }
            if (released >= RELEASED_PER_BEAT) {
                return;
            }
        }
    }

}
