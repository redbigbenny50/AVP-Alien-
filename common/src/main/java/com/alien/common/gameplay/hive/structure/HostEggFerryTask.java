package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

import java.util.HashMap;
import java.util.Map;

/**
 * Host egg ferry. Carriers only haul loose ovomorphs that broadcast a pickup request, so a hive whose eggs are all
 * rooted never gets one to a webbed host. When a host awaits an egg and none is inbound, this un-roots one stored
 * nursery egg (or, in an early hive, one from the queen's clutch); a carrier collects it and {@code DropOffEggAction}
 * routes it to the host.
 */
public final class HostEggFerryTask {

    private HostEggFerryTask() {}

    /** How far around the queen to look for one of her rooted clutch eggs. */
    private static final double QUEEN_CLUTCH_RADIUS = 16.0;

    /**
     * After releasing an egg for a drop cell, don't release another for that cell for this long. Backstop for a carrier
     * that gives up and re-roots the egg (neither loose nor carried, so the gate would re-fire). Longer than a
     * plausible ferry, so a lost egg is eventually retried.
     */
    private static final long RELEASE_COOLDOWN_TICKS = 30L * 20L; // 30 seconds

    /** Per-drop-cell time of last release, so one cell cannot be served again within the cooldown. */
    private static final Map<BlockPos, Long> LAST_RELEASE = new HashMap<>();

    /** Called on the growth cadence. Releases at most one stored egg per call. */
    public static void run(ServerLevel level, HiveLocation location) {
        var awaiting = HostEggDelivery.findAwaitingHostEggDrop(level, location);
        if (awaiting.isEmpty()) {
            return;
        }
        var dropCell = awaiting.get();

        // Served this cell within the cooldown: stay out even if the gate still says it's waiting. See
        // RELEASE_COOLDOWN_TICKS.
        long now = level.getGameTime();
        var lastRelease = LAST_RELEASE.get(dropCell);
        if (lastRelease != null && now - lastRelease < RELEASE_COOLDOWN_TICKS) {
            return;
        }

        // findAwaitingHostEggDrop already skips hosts with a loose/carried egg inbound; the cooldown covers re-rooted
        // eggs.
        var released = releaseStoredEgg(level, location);
        if (released == null) {
            // No nursery egg (an early hive may not have built an egg chamber yet) - take one from the queen's
            // clutch instead, so the host arc works before the first nursery exists.
            released = releaseQueenClutchEgg(level, location);
        }
        if (released == null) {
            return; // no egg anywhere to ferry - the hive has to lay/restock first
        }

        // The stamp is the delivery: it names the drop cell and travels with the egg through pickups, drops and
        // reloads,
        // so whoever picks it up delivers it here.
        released.setHostDropTarget(dropCell);

        // Prune entries older than the cooldown so the map stays bounded.
        LAST_RELEASE.entrySet().removeIf(e -> now - e.getValue() >= RELEASE_COOLDOWN_TICKS);
        LAST_RELEASE.put(dropCell, now);
        Alien.LOGGER.info(
            "Hive at {}: released a stored egg to ferry to a waiting host at {}.",
            location.centerPos(),
            dropCell
        );
    }

    /**
     * Un-roots one rooted egg sitting in an egg chamber so it broadcasts for pickup. Returns the released egg, or null
     * when the nurseries hold none.
     */
    private static Ovomorph releaseStoredEgg(ServerLevel level, HiveLocation location) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (!entry.getValue().contains("chamber_egg")) {
                continue;
            }
            var chamber = entry.getKey();
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var bed : HiveChamberSlots.eggBedSlots(level, location, chamber)) {
                var box = new AABB(bed).inflate(1.0);
                for (var egg : level.getEntitiesOfClass(Ovomorph.class, box)) {
                    if (egg.isAlive() && egg.isRooted.get() && !egg.isPassenger()) {
                        egg.isRooted.set(false);
                        return egg;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Un-roots one rooted egg from the queen's clutch so it broadcasts for pickup. Used when the hive has no nursery
     * egg to spare - typically an early hive that has not built an egg chamber yet.
     */
    private static Ovomorph releaseQueenClutchEgg(ServerLevel level, HiveLocation location) {
        var queen = findQueen(level, location);
        if (queen == null) {
            return null;
        }
        var box = queen.getBoundingBox().inflate(QUEEN_CLUTCH_RADIUS);
        for (var egg : level.getEntitiesOfClass(Ovomorph.class, box)) {
            if (egg.isAlive() && egg.isRooted.get() && !egg.isPassenger()) {
                egg.isRooted.set(false);
                return egg;
            }
        }
        return null;
    }

    /** The hive's laying royal: a queen, or an empress (she lays like a queen, so her clutch can be ferried too). */
    private static net.minecraft.world.entity.LivingEntity findQueen(ServerLevel level, HiveLocation location) {
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (
                !entry.getKey().is(AlienEntityTypeTags.QUEENS) && !entry.getKey().is(AlienEntityTypeTags.EMPRESSES)
            ) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                var royal = level.getEntity(uuid);
                if (
                    (royal instanceof Queen
                        || royal instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress)
                        && royal.isAlive()
                ) {
                    return (net.minecraft.world.entity.LivingEntity) royal;
                }
            }
        }
        return null;
    }

    /**
     * Server stopped: forget everything. These are game times from this world; another single-player world with an
     * older clock would read them as live for hours.
     */
    public static void clear() {
        LAST_RELEASE.clear();
    }
}
