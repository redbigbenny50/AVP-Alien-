package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil;
import com.alien.common.registry.init.block.IrradiatedAlienResinBlocks;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

import java.util.ArrayList;

/**
 * Refills a converted (irradiated) hive in order: the core floor first, free (the nuke crater may have taken it), then
 * a queen, then the retinue. The crown goes to a banked queen if there is one. Otherwise the strongest banked guard (a
 * praetorian or crusher) is spawned, but it is never promoted: irradiated hives have no growth stages, so this hive is
 * only crowned again from a banked queen. Everything above the floor is rebuilt by the crew.
 */
public final class IrradiatedRepopulation {

    /** Radius of the free floor, in blocks either side of centre. One chunk's worth, centred on the throne. */
    private static final int CORE_FLOOR_RADIUS = 8;

    private IrradiatedRepopulation() {
        throw new UnsupportedOperationException();
    }

    public static void repopulate(ServerLevel level, HiveLocation location) {
        // The nuke converts hives up to 16 chunks out, loaded or not. Touching an unloaded core would load its chunks
        // just to drop the new members straight back to disk, so leave the queen and retinue banked: the hive's own
        // reserve release brings them out once a player is near enough to load it.
        var centre = location.centerPos();
        if (
            !level.hasChunksAt(
                centre.getX() - CORE_FLOOR_RADIUS,
                centre.getZ() - CORE_FLOOR_RADIUS,
                centre.getX() + CORE_FLOOR_RADIUS,
                centre.getZ() + CORE_FLOOR_RADIUS
            )
        ) {
            Alien.LOGGER.info("Nuke: hive {} core is unloaded - reserves stay banked until it loads", location.id().value());
            return;
        }

        layCoreFloor(level, location);

        var queenSpawned = spawnRoyalty(level, location);
        var retinue = spawnRetinue(level, location);

        Alien.LOGGER.info(
            "Nuke: hive {} repopulated - royalty {}, retinue {}",
            location.id().value(),
            queenSpawned ? "spawned" : "none available",
            retinue
        );
    }

    /**
     * Solid ground under the throne, free. Only fills empty space, so an intact core is untouched. Not in build-free
     * hives: nothing was carved there, and the band's floor Y is inside rock or across open caves.
     */
    private static void layCoreFloor(ServerLevel level, HiveLocation location) {
        if (location.isBuildFree()) {
            return;
        }

        var centre = location.centerPos();
        var floorY = location.hiveFloorY();
        var resin = IrradiatedAlienResinBlocks.IRRADIATED_RESIN.get().defaultBlockState();
        var cursor = new BlockPos.MutableBlockPos();
        var laid = 0;

        for (var dx = -CORE_FLOOR_RADIUS; dx <= CORE_FLOOR_RADIUS; dx++) {
            for (var dz = -CORE_FLOOR_RADIUS; dz <= CORE_FLOOR_RADIUS; dz++) {
                cursor.set(centre.getX() + dx, floorY, centre.getZ() + dz);

                if (level.getBlockState(cursor).isAir()) {
                    level.setBlockAndUpdate(cursor, resin);
                    laid++;
                }
            }
        }

        if (laid > 0) {
            Alien.LOGGER.info("Nuke: laid {} floor blocks under the throne of {}", laid, location.id().value());
        }
    }

    /** A banked queen if there is one, otherwise a praetorian or crusher as its strongest guard (never promoted). */
    private static boolean spawnRoyalty(ServerLevel level, HiveLocation location) {
        var throne = throneOf(level, location);

        for (
            var casteTag : new java.util.ArrayList<>(
                java.util.List.of(
                    AlienEntityTypeTags.QUEENS,
                    AlienEntityTypeTags.PRAETORIANS,
                    AlienEntityTypeTags.CRUSHERS
                )
            )
        ) {
            for (var type : location.localReserves().getAvailableEntityTypes()) {
                if (type.is(casteTag) && spawnFromReserves(level, location, type, throne)) {
                    return true;
                }
            }
        }

        return false;
    }

    /** The rest of the household, up to the loaded cap, scattered around her. */
    private static int spawnRetinue(ServerLevel level, HiveLocation location) {
        var cap = HiveLocationRegistry.INSTANCE.config().hiveSpawnerMinimumLoadedXenomorphs();
        var throne = throneOf(level, location);
        var spawned = 0;

        var types = new ArrayList<>(location.localReserves().getAvailableEntityTypes());
        var progressed = true;

        while (progressed && countLoaded(location) + spawned < cap) {
            progressed = false;

            for (var type : types) {
                if (countLoaded(location) + spawned >= cap) {
                    break;
                }

                if (spawnFromReserves(level, location, type, throne)) {
                    spawned++;
                    progressed = true;
                }
            }
        }

        return spawned;
    }

    // throneFloorY, not hiveFloorY: in build-free the latter is the bottom of the band, inside rock under the queen.
    private static BlockPos throneOf(ServerLevel level, HiveLocation location) {
        return new BlockPos(location.centerPos().getX(), location.throneFloorY(level) + 1, location.centerPos().getZ());
    }

    private static int countLoaded(HiveLocation location) {
        return location.loadedMembersByType().values().stream().mapToInt(java.util.Set::size).sum();
    }

    /** Mirrors CarveWorkers.materializeFromReserves: debit the bank, create, place, mark as reserve-born. */
    private static boolean spawnFromReserves(
        ServerLevel level,
        HiveLocation location,
        EntityType<?> type,
        BlockPos around
    ) {
        if (!location.localReserves().trySpawn(type)) {
            return false;
        }

        var entity = type.create(level);
        if (entity == null) {
            location.localReserves().addBrood(type, 1); // refund the unit taken above
            return false;
        }

        var x = around.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 6.0;
        var z = around.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 6.0;
        entity.moveTo(x, around.getY(), z, level.random.nextFloat() * 360.0F, 0.0F);

        if (entity instanceof Mob mob) {
            // Already paid for above: the throne is inside this hive's own claim, so a plain finalizeSpawn would debit
            // the bank a second time. This refunds any second debit and marks the spawn exactly once.
            ReserveSpawnUtil.finalizePrepaidSpawn(level, mob, mob.blockPosition());
            mob.setPersistenceRequired();
        }

        level.addFreshEntityWithPassengers(entity);

        // Another mod can cancel the join: refund the unit instead of counting a body that never arrived.
        if (level.getEntity(entity.getUUID()) != entity) {
            location.localReserves().addBrood(type, 1);
            return false;
        }

        if (!(entity instanceof Mob)) {
            ReserveSpawnUtil.markSpawnedFromReserves(entity);
        }
        return true;
    }
}
