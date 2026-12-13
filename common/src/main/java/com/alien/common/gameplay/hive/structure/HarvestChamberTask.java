package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.init.block.AberrantAlienResinBlocks;
import com.alien.common.registry.init.block.AlienResinBlocks;
import com.alien.common.registry.init.block.IrradiatedAlienResinBlocks;
import com.alien.common.registry.init.block.NetherAlienResinBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Runtime half of the harvest chamber: fills its four spawner slots from the location's pending captured spawners. The
 * slots are the fixed four blocks around the point where the 2x2's chunks meet, at floor level, marked with smooth
 * resin by the piece; a filled slot becomes a spawner of the captured type. While spawners are pending and every slot
 * is full, {@link #isCapacityFull} tells the router to build another chamber.
 */
public final class HarvestChamberTask {

    /** Hives whose harvest slots are all full while spawners are still pending; the router builds another chamber. */
    private static final Set<HiveLocation> CAPACITY_FULL =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    private HarvestChamberTask() {}

    public static boolean isCapacityFull(HiveLocation location) {
        return CAPACITY_FULL.contains(location);
    }

    /** Called on the growth cadence: fills free slots from pending and maintains the capacity flag. */
    public static void run(ServerLevel level, HiveLocation location) {
        var pending = location.pendingHarvestSpawners();
        var groups = chamberGroups(location);
        if (groups.isEmpty()) {
            CAPACITY_FULL.remove(location);
            return;
        }

        int freeSlots = 0;
        var seenSlots = new HashSet<net.minecraft.core.BlockPos>();
        for (var origin : groups) {
            // The chamber spans the 2x2 chunks from its origin; reading one that isn't loaded would load it.
            if (
                !level.hasChunk(origin.x, origin.z) || !level.hasChunk(origin.x + 1, origin.z)
                    || !level.hasChunk(origin.x, origin.z + 1) || !level.hasChunk(origin.x + 1, origin.z + 1)
            ) {
                continue;
            }
            for (var slot : spawnerSlots(location, origin)) {
                if (!seenSlots.add(slot.immutable())) {
                    continue; // Overlapping squares share cells.
                }
                var state = level.getBlockState(slot);
                if (!isSlotMarker(state)) {
                    continue; // Not a marked (or already filled) slot.
                }
                if (pending.isEmpty()) {
                    freeSlots++;
                    continue;
                }
                var type = pending.remove(0);
                level.setBlock(slot, Blocks.SPAWNER.defaultBlockState(), 3);
                if (level.getBlockEntity(slot) instanceof SpawnerBlockEntity spawnerBe) {
                    spawnerBe.setEntityId(type, level.random);
                }
                Alien.LOGGER.info(
                    "Hive at {}: harvest chamber slot at {} filled with a {} spawner ({} still pending).",
                    location.centerPos(),
                    slot,
                    BuiltInRegistries.ENTITY_TYPE.getKey(type),
                    pending.size()
                );
            }
        }

        if (!pending.isEmpty() && freeSlots == 0) {
            CAPACITY_FULL.add(location);
        } else {
            CAPACITY_FULL.remove(location);
        }
    }

    /**
     * True for the smooth-resin slot marker of any strain (each strain's piece marks slots in its own resin). A filled
     * slot holds a spawner, so this doubles as the already-filled test.
     */
    private static boolean isSlotMarker(BlockState state) {
        return state.is(AlienResinBlocks.SMOOTH_RESIN.get())
            || state.is(AberrantAlienResinBlocks.SMOOTH_ABERRANT_RESIN.get())
            || state.is(NetherAlienResinBlocks.SMOOTH_NETHER_RESIN.get())
            || state.is(IrradiatedAlienResinBlocks.SMOOTH_IRRADIATED_RESIN.get());
    }

    /**
     * The four spawner-slot blocks around the meeting point of the 2x2 whose min-corner chunk is {@code origin}, at
     * floor level.
     */
    public static List<BlockPos> spawnerSlots(HiveLocation location, ChunkPos origin) {
        int meetX = (origin.x + 1) << 4; // Min block X of the +x chunks: the meeting line.
        int meetZ = (origin.z + 1) << 4;
        int y = location.hiveFloorY();
        return List.of(
            new BlockPos(meetX - 1, y, meetZ - 1),
            new BlockPos(meetX, y, meetZ - 1),
            new BlockPos(meetX - 1, y, meetZ),
            new BlockPos(meetX, y, meetZ)
        );
    }

    /** Min-corner chunks of each distinct 2x2 harvest chamber (the four chunks sharing a harvest piece id). */
    private static List<ChunkPos> chamberGroups(HiveLocation location) {
        Map<ChunkPos, String> byChunk = location.structurePieceByChunk();
        var harvestChunks = new HashSet<ChunkPos>();
        for (var entry : byChunk.entrySet()) {
            if (entry.getValue().contains("chamber_harvest")) {
                harvestChunks.add(entry.getKey());
            }
        }
        var origins = new ArrayList<ChunkPos>();
        for (var chunk : harvestChunks) {
            if (
                harvestChunks.contains(new ChunkPos(chunk.x + 1, chunk.z))
                    && harvestChunks.contains(new ChunkPos(chunk.x, chunk.z + 1))
                    && harvestChunks.contains(new ChunkPos(chunk.x + 1, chunk.z + 1))
            ) {
                // Every full 2x2 square, overlaps included (as HostChamberSlots does): a min-corner test dropped the
                // second of two chambers built side by side. A square that is not a real chamber has no slot markers,
                // and the caller counts each slot once.
                origins.add(chunk);
            }
        }
        return origins;
    }
}
