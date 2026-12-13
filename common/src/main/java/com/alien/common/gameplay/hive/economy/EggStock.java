package com.alien.common.gameplay.hive.economy;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

/**
 * Stored eggs in the egg chambers (or a build-free hive's egg clusters) back the ovomorph reserve as a last resort,
 * like the jelly vats back the jelly bank: the hive spends them only when it has no egg layer (queen dead or removed;
 * an inhibited hive buys nothing at all). Only HiveBalanceTask's queenless worker top-up reaches this with no layer.
 * Eggs around the queen are her clutch and never taken, so raiding nurseries starves a queenless hive's growth.
 */
public final class EggStock {

    private EggStock() {}

    /**
     * Covers a purchase-input shortfall of {@code type} (an ovomorph variant) by consuming rooted eggs from the hive's
     * egg chambers into the reserve. No-op for non-egg inputs, absent shortfalls, or unloaded chambers.
     */
    public static void coverInputShortfall(MinecraftServer server, HiveLocation location, EntityType<?> type, int needed) {
        if (!type.is(AlienEntityTypeTags.OVOMORPHS)) {
            return;
        }
        int missing = needed - location.localReserves().getCount(type);
        if (missing <= 0) {
            return;
        }
        // Last resort only: while a queen lays she keeps the reserve funded, and an unfunded egg purchase waits for her
        // next lay instead of eating the stored eggs.
        if (hasFunctionalEggLayer(location)) {
            return;
        }
        var level = server.getLevel(location.dimension());
        if (level == null) {
            return;
        }
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
        int covered = 0;
        for (var chamber : nurseryChunks(location, buildFree)) {
            if (covered >= missing) {
                break;
            }
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            // A build-free cluster sits on its own measured floor; a built chamber on the hive floor.
            int floorY = buildFree
                ? com.alien.common.gameplay.hive.config.BuildFreeClusters.clusterFloorY(level, location, chamber)
                : location.hiveFloorY();
            if (floorY == HiveLocation.NO_GROUND) {
                continue;
            }
            var box = new AABB(
                chamber.getMinBlockX(),
                floorY - 1,
                chamber.getMinBlockZ(),
                chamber.getMaxBlockX() + 1,
                floorY + 6,
                chamber.getMaxBlockZ() + 1
            );
            for (
                var egg : level.getEntitiesOfClass(
                    Ovomorph.class,
                    box,
                    e -> e.getType() == type && e.isRooted.get() && e.isAlive()
                )
            ) {
                if (covered >= missing) {
                    break;
                }
                if (location.localReserves().addReturningMember(type, 1)) {
                    egg.discard();
                    covered++;
                }
            }
        }
        if (covered > 0) {
            Alien.LOGGER.info(
                "Hive at {}: consumed {} stored egg(s) from the nurseries to fund a purchase.",
                location.centerPos(),
                covered
            );
        }
    }

    /**
     * The chunks holding egg beds: built egg chambers, or the egg clusters in build-free mode (as
     * {@code EggRestockTask.eggBedChunks}).
     */
    private static java.util.List<ChunkPos> nurseryChunks(HiveLocation location, boolean buildFree) {
        if (buildFree) {
            return com.alien.common.gameplay.hive.config.BuildFreeClusters
                .eggClusterChunks(location, new ChunkPos(location.centerPos()));
        }
        var chambers = new java.util.ArrayList<ChunkPos>();
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (entry.getValue().contains("chamber_egg")) {
                chambers.add(entry.getKey());
            }
        }
        return chambers;
    }

    /**
     * A living, un-inhibited queen keeps banking reserve eggs; without one the reserve dries up and the nursery pays. A
     * seated founder counts even while her chunk is unloaded.
     */
    private static boolean hasFunctionalEggLayer(HiveLocation location) {
        return !location.isInhibited()
            && (CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.QUEENS) > 0 || location.founderId() != null);
    }
}
