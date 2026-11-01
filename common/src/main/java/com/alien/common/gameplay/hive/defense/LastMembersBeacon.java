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
 * A dying hive's last members can always be found ([stated] Oct 29).
 * <p>
 * When a hive that has been bigger than 10 is down to 10 or fewer (free members, captives excluded - see
 * {@code HiveCaptives}) and a player is in its territory (any game mode - this is about FINDING them, not about
 * provoking the hive):
 * <ul>
 * <li><b>The bank comes out.</b> [stated] "A yes": every member still banked in the reserves is let out through the
 * hive's vents, a few a second, so nothing that keeps the hive alive is hidden in the bank.</li>
 * <li><b>They glow.</b> [stated] "everyone in the territory": the loaded, free members are outlined through walls for
 * each player inside the claim, and only for them - sent as a list the client glow mixin reads, so nobody outside the
 * territory sees it and nothing is applied to the mobs.</li>
 * </ul>
 * Once a second per loaded hive; costs one count when the hive is above 10.
 */
public final class LastMembersBeacon {

    public static final int THRESHOLD = 10;

    private static final int RELEASED_PER_BEAT = 4;

    private static final int VENT_SEARCH_CHUNKS = 8;

    private LastMembersBeacon() {}

    public static void tick(ServerLevel level, HiveLocation location) {
        var claim = location.claimedChunks();
        var total = CastePopulation.totalReliableXenomorphPopulation(location);
        // "Down to" 10: only a hive that has been bigger than 10. A young hive founding with a handful of drones is not
        // dying, and lighting it up for the first player to wander past would give every new hive away.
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

        // Sent every beat while it applies; the client lets the outline lapse a few seconds after the last one, so a
        // player who walks out of the territory, logs out or changes world needs no "clear" message.
        // [stated] Oct 30: the outline is the hiveMemberLocator game rule (on by default); the bank release above is
        // not.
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
                    // A blocked mouth or a refused draw: try again next beat rather than spinning here.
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
