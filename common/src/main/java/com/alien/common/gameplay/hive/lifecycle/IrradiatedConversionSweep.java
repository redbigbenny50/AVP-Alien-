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

    /** Where each hive's last pass stopped, so the next one resumes rather than restarting. */
    private static final Map<net.minecraft.resources.ResourceLocation, Integer> CURSORS = new HashMap<>();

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
        var built = new java.util.ArrayList<>(location.structureRoleByChunk().keySet());
        built.addAll(location.structurePieceByChunk().keySet());
        // A build-free hive has no built pieces: its vats sit in clusters and its resin across the claim, so the whole
        // claim is walked instead (vats from older cluster spots included).
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            for (var chunk : location.claimedChunks()) {
                if (!built.contains(chunk)) {
                    built.add(chunk);
                }
            }
        }

        if (built.isEmpty()) {
            return;
        }

        // Sorted so the cursor means the same thing between passes.
        built.sort(java.util.Comparator.comparingLong(net.minecraft.world.level.ChunkPos::toLong));

        var start = CURSORS.getOrDefault(location.id().value(), 0) % built.size();
        var budget = BUDGET_PER_PASS;
        var cursor = new BlockPos.MutableBlockPos();
        var index = start;

        do {
            var chunkPos = built.get(index);

            if (level.isLoaded(chunkPos.getWorldPosition())) {
                budget = sweepChunk(level, location, level.getChunk(chunkPos.x, chunkPos.z), chunkPos, cursor, budget);
            }

            index = (index + 1) % built.size();
        } while (budget > 0 && index != start);

        // Drop cursors for hives that no longer exist, only once the map has grown so the registry walk stays rare.
        if (CURSORS.size() > CURSOR_PRUNE_THRESHOLD) {
            var live = new java.util.HashSet<net.minecraft.resources.ResourceLocation>();
            for (var known : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
                live.add(known.id().value());
            }
            CURSORS.keySet().retainAll(live);
        }

        CURSORS.put(location.id().value(), index);
    }

    private static int sweepChunk(
        ServerLevel level,
        HiveLocation location,
        LevelChunk chunk,
        net.minecraft.world.level.ChunkPos chunkPos,
        BlockPos.MutableBlockPos cursor,
        int budget
    ) {
        var minX = chunkPos.getMinBlockX();
        var minZ = chunkPos.getMinBlockZ();

        for (var y = location.hiveFloorY(); y <= location.hiveCeilingY() && budget > 0; y++) {
            for (var dx = 0; dx < 16 && budget > 0; dx++) {
                for (var dz = 0; dz < 16 && budget > 0; dz++) {
                    cursor.set(minX + dx, y, minZ + dz);
                    budget--;

                    var state = chunk.getBlockState(cursor);
                    if (state.isAir()) {
                        repairIfCrater(level, location, cursor, y);
                    } else {
                        convertIfStale(level, state, cursor);
                    }
                }
            }
        }

        return budget;
    }

    /**
     * Restores the floor plane where a blast took it, so rooms have ground again; the pit below stays. Not a re-stamp,
     * so anything players built in the ruin survives.
     */
    private static void repairIfCrater(ServerLevel level, HiveLocation location, BlockPos pos, int y) {
        if (y != location.hiveFloorY()) {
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

        // Carry the state across so slabs keep their half, stairs their facing, etc.
        level.setBlockAndUpdate(pos, copyState(state, target.defaultBlockState()));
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
