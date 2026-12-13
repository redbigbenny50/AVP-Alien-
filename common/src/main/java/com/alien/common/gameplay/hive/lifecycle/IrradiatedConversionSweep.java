package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.IrradiatedHiveRules;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashMap;
import java.util.Map;

/**
 * A converted hive turning its own walls irradiated, a bit at a time. Irradiated pieces are pure re-skins of the normal
 * ones, so this swaps blocks in place, keeping layout and anything players built. The mapping is derived from names
 * (strip {@code nether_}/{@code aberrant_}, insert {@code irradiated_} before resin/chitin); unmapped blocks are left
 * alone. A fixed block budget per pass means a big hive visibly changes over minutes. No biomass cost.
 */
public final class IrradiatedConversionSweep {

    /** How often a pass runs, in ticks. */
    private static final int INTERVAL_TICKS = 20;

    /** Blocks examined per pass per hive: a hard ceiling on cost whatever state the hive is in. */
    private static final int BUDGET_PER_PASS = 512;

    /** Forgets the sweep cursors when the server stops, so the next world starts its sweeps fresh. */
    public static void clearForServerStop() {
        CURSORS.clear();
    }

    /**
     * Where each hive's last pass stopped (which chunk, and how far into that chunk's band), so the next one resumes
     * rather than restarting. Both parts are needed: the budget runs out partway through a chunk's band.
     */
    private static final Map<net.minecraft.resources.ResourceLocation, Cursor> CURSORS = new HashMap<>();

    /** A sweep position: the chunk's index in the sorted list, and the cell within its band (layer by layer). */
    private record Cursor(
        int chunkIndex,
        int cell
    ) {}

    /** Only prune the cursor map against the registry once it grows past this. */
    private static final int CURSOR_PRUNE_THRESHOLD = 256;

    /** Cached name mapping, built lazily. */
    private static final Map<Block, Block> IRRADIATED_EQUIVALENT = new HashMap<>();

    private static long tickCounter;

    private IrradiatedConversionSweep() {
        throw new UnsupportedOperationException();
    }

    public static void tick(MinecraftServer server) {
        if (++tickCounter % INTERVAL_TICKS != 0) {
            return;
        }

        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);
            if (
                faction == null
                    || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
                    || !lineage.isAlive()
            ) {
                continue;
            }

            var level = server.getLevel(lineage.dimension());
            if (level == null) {
                continue;
            }

            for (var location : new java.util.ArrayList<>(lineage.locationsById().values())) {
                if (location.isAlive() && IrradiatedHiveRules.isIrradiated(location)) {
                    sweep(level, location);
                }
            }
        }
    }

    /**
     * One pass, bounded by blocks examined (not changed) so a fully converted hive costs no more than
     * {@link #BUDGET_PER_PASS} reads; the cursor resumes where the last pass stopped, so a full circuit still
     * completes.
     */
    private static void sweep(ServerLevel level, HiveLocation location) {
        // A set: both maps hold the same built chunks, and a list read every chunk twice per circuit.
        var unique = new java.util.HashSet<>(location.structureRoleByChunk().keySet());
        unique.addAll(location.structurePieceByChunk().keySet());
        // A build-free hive has no built pieces: its resin lies across the claim, so the whole claim is walked instead.
        // (Jelly vats are not converted here; each vat switches its own jelly once its hive is irradiated.)
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            unique.addAll(location.claimedChunks());
        }

        if (unique.isEmpty()) {
            return;
        }

        // Sorted so the cursor means the same thing between passes.
        var built = new java.util.ArrayList<>(unique);
        built.sort(java.util.Comparator.comparingLong(net.minecraft.world.level.ChunkPos::toLong));

        var saved = CURSORS.get(location.id().value());
        var start = saved == null ? 0 : saved.chunkIndex() % built.size();
        var cell = saved == null ? 0 : saved.cell();
        var cellsPerChunk = Math.max(0, location.hiveCeilingY() - location.hiveFloorY() + 1) * 256;
        var budget = BUDGET_PER_PASS;
        var cursor = new BlockPos.MutableBlockPos();
        var index = start;

        do {
            var chunkPos = built.get(index);

            if (cell < cellsPerChunk && level.isLoaded(chunkPos.getWorldPosition())) {
                var end = Math.min(cellsPerChunk, cell + budget);
                sweepChunk(level, location, level.getChunk(chunkPos.x, chunkPos.z), chunkPos, cursor, cell, end);
                budget -= end - cell;
                cell = end;
            } else {
                // Unloaded (picked up on a later circuit) or already finished.
                cell = cellsPerChunk;
            }

            if (cell < cellsPerChunk) {
                // Budget spent partway through this chunk: the next pass carries on from this cell.
                break;
            }

            index = (index + 1) % built.size();
            cell = 0;
        } while (budget > 0 && index != start);

        // Drop cursors for hives that no longer exist, only once the map has grown so the registry walk stays rare.
        if (CURSORS.size() > CURSOR_PRUNE_THRESHOLD) {
            var live = new java.util.HashSet<net.minecraft.resources.ResourceLocation>();
            for (var known : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
                live.add(known.id().value());
            }
            CURSORS.keySet().retainAll(live);
        }

        CURSORS.put(location.id().value(), new Cursor(index, cell));
    }

    /**
     * Examines cells {@code fromCell} (inclusive) to {@code toCell} (exclusive) of the chunk's band, counted layer by
     * layer from the hive floor: cell = layer * 256 + dx * 16 + dz.
     */
    private static void sweepChunk(
        ServerLevel level,
        HiveLocation location,
        LevelChunk chunk,
        net.minecraft.world.level.ChunkPos chunkPos,
        BlockPos.MutableBlockPos cursor,
        int fromCell,
        int toCell
    ) {
        var minX = chunkPos.getMinBlockX();
        var minZ = chunkPos.getMinBlockZ();
        var floorY = location.hiveFloorY();

        for (var cell = fromCell; cell < toCell; cell++) {
            var y = floorY + (cell >> 8);
            cursor.set(minX + ((cell >> 4) & 15), y, minZ + (cell & 15));

            var state = chunk.getBlockState(cursor);
            if (state.isAir()) {
                repairIfCrater(level, location, cursor, y);
            } else {
                convertIfStale(level, state, cursor);
            }
        }
    }

    /**
     * Restores the floor plane where a blast took it, so rooms have ground again; the pit below stays. Not a re-stamp,
     * so anything players built in the ruin survives.
     */
    private static void repairIfCrater(ServerLevel level, HiveLocation location, BlockPos pos, int y) {
        if (y != location.hiveFloorY()) {
            return;
        }

        // Only under a stamped piece, whose floor this is. A build-free hive has none: its floor Y is just the bottom
        // of its band, so this laid a resin sheet through every cave and over open air across the whole claim.
        if (
            location.isBuildFree()
                || !location.structurePieceByChunk().containsKey(new net.minecraft.world.level.ChunkPos(pos))
        ) {
            return;
        }

        level.setBlockAndUpdate(
            pos,
            com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.IRRADIATED_RESIN.get().defaultBlockState()
        );
    }

    private static boolean convertIfStale(ServerLevel level, BlockState state, BlockPos pos) {
        if (state.isAir() || isAlreadyIrradiated(state)) {
            return false;
        }

        if (!state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.CHITIN)) {
            return false;
        }

        // A resin facade irradiates in its own shape, keeping its pose and disguise.
        if (state.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock) {
            com.alien.common.gameplay.block.resin.facade.ResinFacades.convertStrain(
                level,
                pos,
                state,
                com.alien.common.model.alien.variant.AlienVariant.IRRADIATED
            );
            return true;
        }

        var target = irradiatedEquivalent(state.getBlock());
        if (target == null) {
            return false;
        }

        // Carry the state across so slabs keep their half, stairs their facing, etc., and keep a node's cursors and a
        // vent's kind and owner.
        com.alien.common.gameplay.entity.living.alien.ResinManager.swapKeepingBlockEntity(
            level,
            pos.immutable(),
            copyState(state, target.defaultBlockState()),
            net.minecraft.world.level.block.Block.UPDATE_ALL
        );
        return true;
    }

    private static boolean isAlreadyIrradiated(BlockState state) {
        return state.is(AlienBlockTags.IRRADIATED_RESIN) || state.is(AlienBlockTags.IRRADIATED_CHITIN);
    }

    /** Best-effort property carry-over: anything the target also has keeps its value. */
    private static BlockState copyState(BlockState from, BlockState to) {
        var result = to;

        for (var property : from.getProperties()) {
            if (result.hasProperty(property)) {
                result = copyProperty(from, result, property);
            }
        }

        return result;
    }

    private static <T extends Comparable<T>> BlockState copyProperty(
        BlockState from,
        BlockState to,
        net.minecraft.world.level.block.state.properties.Property<T> property
    ) {
        return to.setValue(property, from.getValue(property));
    }

    /** Strip the strain token, insert {@code irradiated_} before resin/chitin, and ask the registry. */
    private static Block irradiatedEquivalent(Block block) {
        return IRRADIATED_EQUIVALENT.computeIfAbsent(block, source -> {
            var key = BuiltInRegistries.BLOCK.getKey(source);
            var path = key.getPath().replace("nether_", "").replace("aberrant_", "");

            var anchor = path.indexOf("resin");
            if (anchor < 0) {
                anchor = path.indexOf("chitin");
            }
            if (anchor < 0) {
                return null;
            }

            var target = ResourceLocation.fromNamespaceAndPath(
                key.getNamespace(),
                path.substring(0, anchor) + "irradiated_" + path.substring(anchor)
            );

            return BuiltInRegistries.BLOCK.getOptional(target).orElse(null);
        });
    }
}
