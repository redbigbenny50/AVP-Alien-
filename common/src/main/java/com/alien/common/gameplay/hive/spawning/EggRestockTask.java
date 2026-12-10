package com.alien.common.gameplay.hive.spawning;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HiveChamberSlots;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * Restocks the physical nurseries from the reserve egg bank. When a free bed exists and no loose egg is pending, one
 * banked egg appears under the laying royal (or at the hive core without one) and haulers carry it to a bed. One egg
 * per growth cycle, and the bank keeps a floor for purchases.
 */
public final class EggRestockTask {

    /** Banked eggs kept back for unit purchases - restocking never drains below this. */
    private static final int RESERVE_EGG_FLOOR = 10;

    /** How far around the anchor a loose (unrooted, unhauled) egg suppresses another materialization. */
    private static final double PENDING_EGG_RADIUS = 48.0;

    private EggRestockTask() {}

    /** Called on the growth cadence. Materializes at most one banked egg per call. */
    public static void run(ServerLevel level, HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }
        var eggType = Ovomorph.getType(variant, false);
        if (eggType == null || location.localReserves().getCount(eggType) <= RESERVE_EGG_FLOOR) {
            return;
        }
        if (!hasFreeChamberBed(level, location)) {
            return;
        }

        var anchor = anchorPos(level, location);
        if (anchor == null) {
            return;
        }

        // One in flight at a time. Counts the hive's loaded egg members wherever they are (at her feet, carried, or on
        // the way to a bed), not a box around the moving anchor. Host-bound eggs from the ferry don't count.
        var loadedEggs = location.loadedMembersByType().get(eggType);
        var pending = false;

        if (loadedEggs != null) {
            for (var uuid : loadedEggs) {
                if (
                    level.getEntity(uuid) instanceof Ovomorph egg
                        && egg.isAlive()
                        && !egg.isRooted.get()
                        && egg.getHostDropTarget() == null
                ) {
                    pending = true;
                    break;
                }
            }
        }
        if (pending) {
            return;
        }

        // Never exceed the hive's physical egg capacity, even when the chambers are missing or unreachable.
        var layer = queenEggLayer(level, location);

        // The cap applies whether or not a royal is seated; without a layer the free-bed test is the limit.
        var hasRoom = layer != null
            ? com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayingSensors
                .hasPhysicalOvomorphCapacity(layer, location)
            : com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayingSensors
                .hasPhysicalOvomorphCapacity(level, location);

        if (!hasRoom) {
            return;
        }

        if (!location.localReserves().trySpawn(eggType)) {
            return;
        }
        var egg = eggType.create(level);
        if (egg == null) {
            return; // reserve count already decremented; vanishingly rare, self-corrects via banking
        }

        // A materialized egg is born rooted unless cleared; rooted eggs are never hauled, so clear it like a laid egg.
        egg.isRooted.set(false);
        egg.setPersistenceRequired();

        // Spawn on the floor beneath her: a seated royal sits on her ovipositor, well above the ground.
        var spawnAt = groundedSpawnPos(level, location, anchor);

        egg.moveTo(
            spawnAt.getX() + 0.5,
            spawnAt.getY(),
            spawnAt.getZ() + 0.5,
            level.random.nextFloat() * 360.0F,
            0.0F
        );
        // A restocked egg inherits the royal's genes like a laid one. layer is null without a live royal; then the egg
        // simply has no inherited genes.
        if (layer != null) {
            switch (layer.getGeneManager()) {
                case com.alien.compatibility.avp_human.GeneManagerProxy.EMPTY ignored -> { /* NO-OP */ }
                case com.alien.compatibility.avp_human.GeneManagerProxy.Wrapper wrapper ->
                    wrapper.transfer(egg.getGeneManager(), false);
            }
        }

        if (!level.addFreshEntity(egg)) {
            location.localReserves().tryAdd(eggType, 1); // put it back
            return;
        }
        LocationMembership.join(location, egg);
        level.playSound(null, egg, AlienSoundEvents.ENTITY_OVOMORPH_LAID.get(), SoundSource.HOSTILE, 1.0F, 1.1F);
        Alien.LOGGER.info(
            "Hive at {}: materialized a banked egg for nursery restock ({} left in reserve).",
            location.centerPos(),
            location.localReserves().getCount(eggType)
        );
    }

    /**
     * Every chunk that can hold egg beds: built egg chambers, or the cluster chunks in build-free mode. Mirrors
     * {@code DropOffEggAction.eggDestinationChunks} so the task that makes eggs and the one that places them agree.
     */
    private static java.util.List<net.minecraft.world.level.ChunkPos> eggBedChunks(HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return com.alien.common.gameplay.hive.config.BuildFreeClusters
                .eggClusterChunks(location, new net.minecraft.world.level.ChunkPos(location.centerPos()));
        }
        var chambers = new java.util.ArrayList<net.minecraft.world.level.ChunkPos>();
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (entry.getValue().contains("chamber_egg")) {
                chambers.add(entry.getKey());
            }
        }
        return chambers;
    }

    /** Whether any loaded egg chamber has a bed without a rooted ovomorph on it. */
    private static boolean hasFreeChamberBed(ServerLevel level, HiveLocation location) {
        // Build-free has egg beds too (the cluster chunks), the same source DropOffEggAction hauls to.
        for (var chamber : eggBedChunks(location)) {
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var bed : HiveChamberSlots.eggBedSlots(level, location, chamber)) {
                var box = new AABB(
                    bed.getCenter().x - 1.0,
                    bed.getY() - 1.0,
                    bed.getCenter().z - 1.0,
                    bed.getCenter().x + 1.0,
                    bed.getY() + 2.0,
                    bed.getCenter().z + 1.0
                );
                boolean occupied = !level.getEntitiesOfClass(
                    Ovomorph.class,
                    box,
                    e -> e.isRooted.get() && e.isAlive()
                ).isEmpty();
                if (!occupied) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The hive's living queen as an EggLayer, or null when none is loaded. */
    @Nullable
    private static com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer queenEggLayer(
        ServerLevel level,
        HiveLocation location
    ) {
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (
                    level.getEntity(uuid) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer carrier
                        && ((net.minecraft.world.entity.Entity) carrier).isAlive()
                ) {
                    return carrier;
                }
            }
        }
        return null;
    }

    @Nullable
    /**
     * Drops an anchor to the first solid floor beneath it, so the egg rests where a drone can reach it. Gives up after
     * GROUND_SEARCH_DEPTH and returns the original position rather than dropping into a shaft.
     */
    private static BlockPos groundedSpawnPos(ServerLevel level, HiveLocation location, BlockPos anchor) {
        // Start from the hive floor under her, not her own height (she may be on a ledge or her ovipositor). Build-free
        // starts from the anchor: its hiveFloorY() is the bottom of the band, deep in rock.
        var startY = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()
            ? anchor.getY()
            : location.hiveFloorY() + 1;
        var cursor = new BlockPos(anchor.getX(), startY, anchor.getZ());

        for (var drop = 0; drop < GROUND_SEARCH_DEPTH; drop++) {
            var below = cursor.below();

            // Collision shape, not entityCanStandOn: there is no entity yet, and passing null throws.
            if (!level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
                return cursor;
            }

            cursor = below;
        }

        return anchor;
    }

    /** How far below a royal to look for the floor her eggs should rest on. */
    private static final int GROUND_SEARCH_DEPTH = 8;

    /**
     * Where a restocked egg appears: a living royal that has an ovipositor (seated, so the anchor stays put), else the
     * hive centre at throne-floor height. Null when the centre isn't loaded.
     */
    private static BlockPos anchorPos(ServerLevel level, HiveLocation location) {
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (
                    level.getEntity(uuid) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer royal
                        && royal.asEntity().isAlive()
                        && royal.hasOvipositor()
                ) {
                    return royal.asEntity().blockPosition();
                }
            }
        }
        var center = location.centerPos();
        return level.isLoaded(center) ? new BlockPos(center.getX(), location.throneFloorY(level) + 1, center.getZ()) : null;
    }
}
