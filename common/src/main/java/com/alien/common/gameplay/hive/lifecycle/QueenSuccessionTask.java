package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Replaces a killed queen from the hive's own bank once the killer has gone: no intruders in the claim and nobody
 * within {@link #WATCH_RADIUS_BLOCKS} of the throne for {@link #QUIET_TICKS}. Only when the bank holds a queen of the
 * hive's strain; otherwise {@link QueenlessMaturationTask} handles succession. End-style hives use {@link EndRegent}.
 */
public final class QueenSuccessionTask {

    /** Cadence: five seconds. Only does real work just after a hive loses its queen. */
    private static final long INTERVAL_TICKS = 100L;

    /** How close a player has to be to the throne to count as still standing over the body. */
    private static final double WATCH_RADIUS_BLOCKS = 64.0;

    /** How long the hive must be left alone before the successor comes up (ticks). */
    private static final long QUIET_TICKS = 200L;

    /** Minimum gap between attempts, so a hive that can't place her doesn't retry every cadence. */
    private static final long ATTEMPT_COOLDOWN_TICKS = 600L;

    /** Last game tick a player was seen watching this hive. Not saved: a restart re-arms the quiet timer. */
    private static final Map<HiveLocation, Long> LAST_WATCHED = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<HiveLocation, Long> LAST_ATTEMPT = Collections.synchronizedMap(new WeakHashMap<>());

    private QueenSuccessionTask() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAlive() || location.isInhibited() || location.isExiled()) {
            return;
        }
        // Her seat is held while she is a captive (the rescue campaign is open), as the other succession paths do.
        if (location.rescueCampaign() != null) {
            return;
        }
        if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level)) {
            return; // The End's answer to a dead royal is the regent praetorian.
        }
        // Only an established hive succeeds; a founding hive would end up with two founders.
        if (!location.reproductiveEstablished()) {
            return;
        }
        // A queen on the field, or saved in an unloaded chunk (founderId), still holds the throne. Banked queens are
        // deliberately not counted here: they are what this task raises.
        if (
            CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.QUEENS) > 0
                || location.founderId() != null
        ) {
            LAST_WATCHED.remove(location);
            return;
        }
        // An irradiated hive never regrows a queen, from the bank or otherwise.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(location)) {
            return;
        }
        // No ordinary queen replacement while two empires are at war; same gate QueenlessMaturationTask uses.
        if (com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.isExcludedFromQueenReplacement(location)) {
            return;
        }

        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }
        var queenType = Queen.getType(variant);
        if (queenType == null) {
            return; // No queen form registered for this strain.
        }
        if (location.localReserves().getReliableCount(queenType) <= 0) {
            return; // Nothing banked to promote; the slow maturation ladder handles it.
        }

        var now = level.getGameTime();
        if (isBeingWatched(level, location)) {
            LAST_WATCHED.put(location, now);
            return;
        }
        var lastWatched = LAST_WATCHED.get(location);
        if (lastWatched != null && now - lastWatched < QUIET_TICKS) {
            return; // They only just left: wait out the quiet period.
        }
        var lastAttempt = LAST_ATTEMPT.get(location);
        if (lastAttempt != null && now - lastAttempt < ATTEMPT_COOLDOWN_TICKS) {
            return;
        }
        LAST_ATTEMPT.put(location, now);

        var throne = thronePos(level, location);
        var successor = HiveLoadedSpawner.trySpawnFromReserves(level, location, queenType, throne);
        if (!(successor instanceof Queen queen)) {
            return;
        }

        queen.setPersistenceRequired();
        // She inherits a standing hive, rather than walking off to dig her own.
        queen.getLifecyclePhaseManager().assumeVacantThrone(location);
        if (location.founderId() == null) {
            location.setFounderId(queen.getUUID());
        }
        LAST_WATCHED.remove(location);

        Alien.LOGGER.info(
            "Hive at {}: the throne was empty and the bank was not - a successor queen has taken it.",
            location.centerPos()
        );
    }

    /**
     * Is anyone still near the hive? Checks intruders anywhere in the claim (creative/spectator already filtered) and
     * anyone near the throne from an unclaimed chunk.
     */
    private static boolean isBeingWatched(ServerLevel level, HiveLocation location) {
        if (!HiveTerritoryAggroTask.intrudersInTerritory(level, location).isEmpty()) {
            return true;
        }
        var throne = thronePos(level, location);
        var radiusSq = WATCH_RADIUS_BLOCKS * WATCH_RADIUS_BLOCKS;
        for (var player : level.players()) {
            if (player.isCreative() || player.isSpectator()) {
                continue;
            }
            if (player.blockPosition().distSqr(throne) <= radiusSq) {
                return true;
            }
        }
        return false;
    }

    /** Same throne the war's guard holds: hive centre, one block above the throne floor. */
    private static BlockPos thronePos(net.minecraft.world.level.Level level, HiveLocation location) {
        var centre = location.centerPos();
        // throneFloorY, not hiveFloorY: in build-free the latter is inside rock under the queen.
        return new BlockPos(centre.getX(), location.throneFloorY(level) + 1, centre.getZ());
    }
}
