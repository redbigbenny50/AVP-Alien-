package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps a finished hive piece matching the shape it was built as, so flooding, fallen gravel or player walls don't
 * leave passages the router still thinks are open. Re-stamps one piece at a time
 * ({@link HiveStructurePlacer#placeWorld} is idempotent, writes air back into air cells and drains liquids). Jelly
 * vats, resin veins and webs, resin containers and capture anchors are snapshotted and restored; anything else in an
 * air cell is cleared, player blocks included, so passages can't be sealed permanently.
 */
public final class HiveStructureUpkeep {

    /**
     * Update flags for bulk hive placement: clients only, no neighbour updates, as vanilla structure generation does.
     * Neighbour updates made every disturbed block schedule a tick and once left a server with ~500k pending block
     * ticks. Trade-off: fluids no longer flow and sand no longer falls into freshly carved space.
     */
    private static final int BULK_HIVE_BLOCK_FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS;

    private HiveStructureUpkeep() {}

    /** A hive-owned block held across the re-stamp. */
    private record Preserved(
        BlockPos pos,
        BlockState state,
        CompoundTag blockEntity
    ) {}

    /** Widest piece footprint looked back over, in chunks. The largest templates are 3 chunks (48 blocks) wide. */
    private static final int MAX_PIECE_SPAN_CHUNKS = 4;

    /** Hive doors are a fixed 8x8 opening centred on the chunk wall (HiveRouter.DOOR_SIZE). */
    private static final int DOOR_SIZE = 8;

    /**
     * The origin chunk of the built piece covering {@code chunk}, or null if none does. Pieces are keyed by their
     * min-corner chunk, so a break in any other chunk of a multi-chunk piece (the queen chamber is 3x3) looks back
     * along -X and -Z for the origin whose footprint reaches it. At most 16 map lookups.
     */
    public static @org.jetbrains.annotations.Nullable ChunkPos originCovering(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        var placements = location.builtPlacements();
        if (placements.containsKey(chunk)) {
            return chunk;
        }
        var registry = HivePieceRegistry.get(level.getServer());
        if (registry == null) {
            return null;
        }
        for (var dx = 0; dx < MAX_PIECE_SPAN_CHUNKS; dx++) {
            for (var dz = 0; dz < MAX_PIECE_SPAN_CHUNKS; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                var origin = new ChunkPos(chunk.x - dx, chunk.z - dz);
                var placement = placements.get(origin);
                if (placement == null) {
                    continue;
                }
                var pieceId = ResourceLocation.tryParse(placement.pieceId());
                var piece = pieceId == null ? null : registry.get(pieceId);
                if (
                    piece != null && dx < piece.rotatedFootprintX(placement.rotation()) && dz < piece.rotatedFootprintZ(
                        placement.rotation()
                    )
                ) {
                    return origin;
                }
            }
        }
        return null;
    }

    /**
     * Checks one finished piece for damage and files a repair job. No-op when the piece is unknown, its chunks aren't
     * loaded, or the placement can't be resolved; upkeep must never be the reason a tick throws.
     */
    public static void tickPiece(ServerLevel level, HiveLocation location, ChunkPos originChunk, HiveLocation.BuiltPlacement placement) {
        // hiveRepair off (HiveRepairRules.repairsOff): checked at the top of both entry points, so nothing is scanned
        // and no crew is drafted. This also stops clearing authored air cells, so a player can wall a corridor off for
        // good.
        if (HiveRepairRules.repairsOff(level)) {
            return;
        }

        var registry = HivePieceRegistry.get(level.getServer());
        if (registry == null) {
            return;
        }
        var pieceId = ResourceLocation.tryParse(placement.pieceId());
        if (pieceId == null) {
            return;
        }
        var piece = registry.get(pieceId);
        if (piece == null) {
            return;
        }

        var match = new PieceMatch(piece, placement.rotation(), originChunk);
        var chunks = match.occupiedChunks();
        for (ChunkPos chunk : chunks) {
            if (!level.isLoaded(chunk.getWorldPosition())) {
                return; // never edit a piece we can only half see
            }
        }

        // Check before repairing: the steady-state cost is a read-only scan of the authored air cells, with no writes.
        // Resolving the placement is pure.
        var resolved = HiveStructurePlacer.resolvePlacement(level, location, match);
        if (resolved == null) {
            return;
        }
        // Clear floating growth on the same beat (see sweepFloatingDecor).
        sweepFloatingDecor(level, resolved);
        if (HiveBreachRepair.hasJob(location, originChunk)) {
            return; // crew already dispatched - the detector's work is done until they finish
        }
        if (HiveBreachRepair.isCoolingDown(level, location, originChunk)) {
            return; // just repaired - see HiveBreachRepair.REPAIR_COOLDOWN_TICKS
        }
        // Damage is not healed on the spot: wounded cells become a repair job, and drones go and work the site before
        // the re-stamp runs. See HiveBreachRepair.
        var breachCells = collectBreachCells(level, location, originChunk, resolved);
        if (breachCells.isEmpty()) {
            return;
        }
        HiveBreachRepair.noteBreach(location, originChunk, breachCells);
    }

    /**
     * Puts back hive blocks broken outside any structure piece (corridors, shafts, patched walls). Every cell came from
     * a recorded break, so cost scales with damage, not hive size. Breaks are handed to HiveBreachRepair as jobs, and
     * restored only into air or fluid, so a player's later block is never overwritten.
     */
    public static void repairLooseCells(ServerLevel level, HiveLocation location, int budget) {
        var cells = location.flaggedBreachCells();

        // hiveRepair off: nothing is put back, and breaks made meanwhile are forgotten so they aren't all refilled
        // later.
        if (HiveRepairRules.repairsOff(level)) {
            cells.clear();
            HiveBreachRepair.standDown(level, location);
            return;
        }

        if (cells.isEmpty()) {
            return;
        }

        // No instant replacing: broken cells become loose jobs in HiveBreachRepair (grouped by chunk / 8 blocks, one
        // 5-minute timer per group). A nearby drone or runner puts them back, or a returning unloaded hive does at
        // once; budget caps how many a finished crew restores per beat.
        HiveBreachRepair.noteLooseCells(location, cells.keySet());
        HiveBreachRepair.tickLoose(level, location, budget);
    }

    /**
     * Puts these broken cells back (a crew finished, or the hive came back from unloading): only into air or fluid,
     * veins and webs dropped, suppressed so the hive doesn't flag its own repair. Returns the cells done; unloaded
     * cells stay flagged.
     */
    public static java.util.List<BlockPos> restoreCells(
        ServerLevel level,
        HiveLocation location,
        java.util.Collection<BlockPos> wanted,
        int budget
    ) {
        var flagged = location.flaggedBreachCells();
        var done = new java.util.ArrayList<BlockPos>();
        for (var pos : wanted) {
            if (done.size() >= budget) {
                break;
            }
            var state = flagged.get(pos);
            if (state == null) {
                done.add(pos); // already gone from the record
                continue;
            }
            if (!level.isLoaded(pos)) {
                continue;
            }
            flagged.remove(pos);
            done.add(pos);
            if (state.is(AlienBlockTags.RESIN_VEINS) || state.is(AlienBlockTags.RESIN_WEBS)) {
                continue;
            }
            var current = level.getBlockState(pos);
            if (!current.isAir() && current.getFluidState().isEmpty()) {
                continue; // Someone filled it; leave their block.
            }
            HiveBuildSuppression.without(() -> {
                level.setBlock(pos, state, net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
                return null;
            });
        }
        return done;
    }

    /**
     * The actual masonry, run by {@link HiveBreachRepair} once a crew has finished: snapshot, stamp, restore.
     */
    public static boolean restamp(ServerLevel level, HiveLocation location, ChunkPos originChunk, HiveLocation.BuiltPlacement placement) {
        // The hive must not flag itself: resin going to air during the stamp would fire the breach hook and loop the
        // crew. See HiveBuildSuppression.
        return HiveBuildSuppression.without(() -> restampUnsuppressed(level, location, originChunk, placement));
    }

    private static boolean restampUnsuppressed(
        ServerLevel level,
        HiveLocation location,
        ChunkPos originChunk,
        HiveLocation.BuiltPlacement placement
    ) {
        // hiveRepair off (HiveRepairRules.repairsOff): checked at the top of both entry points, so nothing is scanned
        // and no crew is drafted. This also stops clearing authored air cells, so a player can wall a corridor off for
        // good.
        if (HiveRepairRules.repairsOff(level)) {
            return false;
        }

        var registry = HivePieceRegistry.get(level.getServer());
        if (registry == null) {
            return false;
        }
        var pieceId = ResourceLocation.tryParse(placement.pieceId());
        if (pieceId == null) {
            return false;
        }

        // A converted hive repairs itself in its own strain: BuiltPlacement.pieceId is frozen at build time, so look up
        // the current strain's mirror of the piece. Fall back to the stored id if there is none.
        var variant = location.lineageVariantOrNull();
        if (!HivePieceCatalog.belongsToStrain(pieceId, variant)) {
            var restrained = HivePieceCatalog.forStrain(pieceId, variant);
            if (registry.get(restrained) != null) {
                pieceId = restrained;
            }
        }

        var piece = registry.get(pieceId);
        if (piece == null) {
            return false;
        }
        var match = new PieceMatch(piece, placement.rotation(), originChunk);
        var chunks = match.occupiedChunks();
        for (ChunkPos chunk : chunks) {
            if (!level.isLoaded(chunk.getWorldPosition())) {
                return false;
            }
        }
        // Salvage first, then snapshot: ore or a chest in the footprint is deposited into the hive's containers, and
        // the snapshot then holds it. Swept after the snapshot (inside the stamp), the deposit went into containers the
        // stamp cleared and the restore filled back from the older snapshot, so that ore was lost.
        var resolvedForSalvage = HiveStructurePlacer.resolvePlacement(level, location, match);
        if (resolvedForSalvage == null) {
            return false;
        }
        com.alien.common.gameplay.hive.structure.carve.HiveSalvage.sweepBeforeStamp(
            level,
            location,
            resolvedForSalvage.template().getBoundingBox(resolvedForSalvage.settings(), resolvedForSalvage.placeAt()),
            com.alien.common.gameplay.hive.structure.carve.HiveSalvage.writtenCells(
                resolvedForSalvage.template(),
                resolvedForSalvage.settings(),
                resolvedForSalvage.placeAt()
            )
        );
        var preserved = snapshotHiveBlocks(level, location, chunks);
        if (!HiveStructurePlacer.placeWorld(level, location, match, false)) {
            return false;
        }
        restore(level, preserved);
        resealDoorways(level, location, chunks);
        reopenDoorways(level, location, chunks);
        // A re-stamp can remove what restored growth hung from; clear whatever was left floating before judging cells.
        var restamped = HiveStructurePlacer.resolvePlacement(level, location, match);
        if (restamped != null) {
            sweepFloatingDecor(level, restamped);
        }
        markUnfixableCells(level, location, originChunk, match);
        return true;
    }

    /**
     * Retires cells the stamp can't fix, so they are never reported again. Templates omit structure_void (and jigsaw
     * cells end as air), so the carve leaves unauthored air the detector reads as missing wall. Re-running the detector
     * right after the stamp, in the same tick, catches exactly those; a real leak's fluid hasn't flowed back yet, so it
     * isn't retired.
     */
    private static void markUnfixableCells(ServerLevel level, HiveLocation location, ChunkPos originChunk, PieceMatch match) {
        var resolved = HiveStructurePlacer.resolvePlacement(level, location, match);
        if (resolved == null) {
            return;
        }
        var residual = collectBreachCells(level, location, originChunk, resolved);
        if (!residual.isEmpty()) {
            HiveBreachRepair.retireUnfixableCells(location, originChunk, residual);
        }
    }

    /** Enough cells to aim a crew and prove the wound; collection stops here. */
    private static final int MAX_BREACH_CELLS = 8;

    /**
     * Every damaged cell: intrusions (solid or liquid in an authored air cell) and holes (a boundary solid next to an
     * air cell that is gone). The boundary is derived from the air cells and over-reports, which
     * {@link #markUnfixableCells} covers; the outermost shell is skipped. A hole means a xenomorph could pass through,
     * so a waterlogged wall still counts as present.
     */
    private static List<BlockPos> collectBreachCells(
        ServerLevel level,
        HiveLocation location,
        ChunkPos originChunk,
        HiveStructurePlacer.ResolvedPlacement resolved
    ) {
        var breached = new ArrayList<BlockPos>();
        var airCells = resolved.template().filterBlocks(resolved.placeAt(), resolved.settings(), Blocks.AIR);
        var airSet = new java.util.HashSet<BlockPos>(Math.max(16, airCells.size() * 2));
        for (var cell : airCells) {
            airSet.add(cell.pos());
        }
        var retired = HiveBreachRepair.retiredCells(location, originChunk);
        var opened = location.openedDoorCells();
        var bounds = resolved.template().getBoundingBox(resolved.settings(), resolved.placeAt());
        for (var cell : airCells) {
            var state = level.getBlockState(cell.pos());
            if (isSealedDoorCell(location, cell.pos(), state)) {
                // A walled-off dead end is wall, not an intrusion; once it is gone it is a hole to repair.
                if (state.isAir() || state.canBeReplaced()) {
                    breached.add(cell.pos());
                    if (breached.size() >= MAX_BREACH_CELLS) {
                        return breached;
                    }
                }
            } else if (!state.isAir() && !isPreserved(state)) {
                breached.add(cell.pos()); // intrusion
                if (breached.size() >= MAX_BREACH_CELLS) {
                    return breached;
                }
            }
            for (var direction : net.minecraft.core.Direction.values()) {
                var neighbor = cell.pos().relative(direction);
                if (airSet.contains(neighbor)) {
                    continue; // interior air, not boundary
                }
                if (
                    neighbor.getX() <= bounds.minX() || neighbor.getX() >= bounds.maxX()
                        || neighbor.getY() <= bounds.minY() || neighbor.getY() >= bounds.maxY()
                        || neighbor.getZ() <= bounds.minZ() || neighbor.getZ() >= bounds.maxZ()
                ) {
                    continue; // outermost shell - structure_void territory
                }
                if (retired.contains(neighbor)) {
                    continue; // a re-stamp already proved masonry cannot fill this one
                }
                if (opened.contains(neighbor.asLong())) {
                    continue; // wall the router cut away for a side doorway: meant to be open
                }
                var neighborState = level.getBlockState(neighbor);
                if (neighborState.isAir() || neighborState.canBeReplaced()) {
                    breached.add(neighbor); // hole: the authored solid is gone, not merely wet
                    if (breached.size() >= MAX_BREACH_CELLS) {
                        return breached;
                    }
                }
            }
        }
        return breached;
    }

    /**
     * Whether this authored air cell is part of a doorway the builder walled off (HiveLocation.sealedDoorCells). Hives
     * sealed before the cells were recorded are picked up here: ribbed resin in a doorway opening is adopted as a seal.
     */
    private static boolean isSealedDoorCell(HiveLocation location, BlockPos pos, BlockState state) {
        var sealed = location.sealedDoorCells();
        if (sealed.contains(pos.asLong())) {
            return true;
        }
        if (!isRibbedResin(state) || !inDoorOpening(location, pos)) {
            return false;
        }
        sealed.add(pos.asLong());
        return true;
    }

    /** The fixed 8x8 doorway opening, centred on a chunk wall from the hive floor up (as the builder caps it). */
    private static boolean inDoorOpening(HiveLocation location, BlockPos pos) {
        int y = pos.getY() - location.hiveFloorY();
        if (y < 0 || y >= DOOR_SIZE) {
            return false;
        }
        int x = pos.getX() & 15;
        int z = pos.getZ() & 15;
        int start = (16 - DOOR_SIZE) / 2;
        boolean xEdge = x == 0 || x == 15;
        boolean zEdge = z == 0 || z == 15;
        return (xEdge && z >= start && z < start + DOOR_SIZE) || (zEdge && x >= start && x < start + DOOR_SIZE);
    }

    private static boolean isRibbedResin(BlockState state) {
        return state.is(com.alien.common.registry.init.block.AlienResinBlocks.RIBBED_RESIN.get())
            || state.is(com.alien.common.registry.init.block.NetherAlienResinBlocks.RIBBED_NETHER_RESIN.get())
            || state.is(com.alien.common.registry.init.block.AberrantAlienResinBlocks.RIBBED_ABERRANT_RESIN.get())
            || state.is(com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.RIBBED_IRRADIATED_RESIN.get());
    }

    /**
     * Puts back the walls of sealed dead-end doorways inside these chunks: the template has air there, so the stamp
     * just cleared them. Only empty cells are filled, in the hive's current strain.
     */
    private static void resealDoorways(ServerLevel level, HiveLocation location, List<ChunkPos> chunks) {
        var sealed = location.sealedDoorCells();
        if (sealed.isEmpty()) {
            return;
        }
        var chunkKeys = new java.util.HashSet<Long>();
        for (var chunk : chunks) {
            chunkKeys.add(chunk.toLong());
        }
        BlockState resin = null;
        var pos = new BlockPos.MutableBlockPos();
        for (long packed : sealed) {
            pos.set(packed);
            if (!chunkKeys.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                continue;
            }
            var state = level.getBlockState(pos);
            if (!state.isAir() && !state.canBeReplaced()) {
                continue;
            }
            if (resin == null) {
                resin = HiveStructurePlanner.strainRibbedResin(location).defaultBlockState();
            }
            level.setBlock(pos, resin, BULK_HIVE_BLOCK_FLAGS);
        }
    }

    /**
     * Cuts side doorways back open inside these chunks (HiveLocation.openedDoorCells): the template still has wall
     * there, so the stamp just rebuilt it. Only plain solid blocks are cleared; hive growth, liquids and protected
     * blocks are left.
     */
    private static void reopenDoorways(ServerLevel level, HiveLocation location, List<ChunkPos> chunks) {
        var opened = location.openedDoorCells();
        if (opened.isEmpty()) {
            return;
        }
        var chunkKeys = new java.util.HashSet<Long>();
        for (var chunk : chunks) {
            chunkKeys.add(chunk.toLong());
        }
        var air = Blocks.AIR.defaultBlockState();
        var pos = new BlockPos.MutableBlockPos();
        for (long packed : opened) {
            pos.set(packed);
            if (!chunkKeys.contains(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4))) {
                continue;
            }
            var state = level.getBlockState(pos);
            if (state.isAir() || state.canBeReplaced() || isPreserved(state) || HiveBlockProtection.isProtected(level, pos, state)) {
                continue;
            }
            level.setBlock(pos, air, BULK_HIVE_BLOCK_FLAGS);
        }
    }

    /** Collects the hive's own blocks inside the piece so the stamp can't eat them. */
    private static List<Preserved> snapshotHiveBlocks(ServerLevel level, HiveLocation location, List<ChunkPos> chunks) {
        var preserved = new ArrayList<Preserved>();
        var pos = new BlockPos.MutableBlockPos();
        int floorY = location.hiveFloorY();
        int maxY = location.hiveCeilingY() - 1;
        for (ChunkPos chunk : chunks) {
            int minX = chunk.getMinBlockX();
            int minZ = chunk.getMinBlockZ();
            for (int x = minX; x < minX + 16; x++) {
                for (int z = minZ; z < minZ + 16; z++) {
                    for (int y = floorY; y <= maxY; y++) {
                        pos.set(x, y, z);
                        var state = level.getBlockState(pos);
                        if (!isPreserved(state)) {
                            continue;
                        }
                        CompoundTag beTag = null;
                        var blockEntity = level.getBlockEntity(pos);
                        if (blockEntity != null) {
                            beTag = blockEntity.saveWithFullMetadata(level.registryAccess());
                        }
                        preserved.add(new Preserved(pos.immutable(), state, beTag));
                    }
                }
            }
        }
        return preserved;
    }

    /** {@return whether both states are resin containers of any strain} They share one block entity type. */
    private static boolean bothResinContainers(BlockState a, BlockState b) {
        return a.getBlock() instanceof com.alien.common.gameplay.block.ResinContainerBlock
            && b.getBlock() instanceof com.alien.common.gameplay.block.ResinContainerBlock;
    }

    /** Puts the hive's own blocks back, contents and all. */
    private static void restore(ServerLevel level, List<Preserved> preserved) {
        for (var entry : preserved) {
            // Only refill cells the stamp actually cleared - never overwrite structure it just (re)built. Except the
            // contents of a block the stamp put back as itself: the queen chamber's template carries its resin
            // containers with empty data, and placing it emptied them, so every salvaged item was lost on a repair. A
            // strain-converted hive restamps with its new strain's container (irradiated instead of normal); that is
            // still a resin container with the same block entity, so its contents come back too.
            var now = level.getBlockState(entry.pos());
            if (!now.isAir()) {
                if (entry.blockEntity() != null && (now.is(entry.state().getBlock()) || bothResinContainers(now, entry.state()))) {
                    var stamped = level.getBlockEntity(entry.pos());
                    if (stamped != null) {
                        stamped.loadWithComponents(entry.blockEntity(), level.registryAccess());
                        stamped.setChanged();
                    }
                }
                continue;
            }
            // A vein comes back only on faces that still have a wall; the stamp may have removed what it grew on.
            var restoredState = entry.state();
            if (restoredState.getBlock() instanceof net.minecraft.world.level.block.MultifaceBlock) {
                restoredState = supportedVeinStateOrNull(level, entry.pos(), restoredState);
                if (restoredState == null) {
                    continue;
                }
            }
            level.setBlock(entry.pos(), restoredState, BULK_HIVE_BLOCK_FLAGS);
            if (entry.blockEntity() == null) {
                continue;
            }
            var blockEntity = level.getBlockEntity(entry.pos());
            if (blockEntity != null) {
                blockEntity.loadWithComponents(entry.blockEntity(), level.registryAccess());
                blockEntity.setChanged();
            }
        }
    }

    /**
     * {@code state} (a vein) with every face that no longer has something to cling to switched off, or null when none
     * is left - the same {@code canAttachTo} test vanilla's multiface blocks use when they are placed.
     */
    private static @org.jetbrains.annotations.Nullable BlockState supportedVeinStateOrNull(
        ServerLevel level,
        BlockPos pos,
        BlockState state
    ) {
        var anyFace = false;
        var result = state;

        for (var direction : net.minecraft.core.Direction.values()) {
            var property = net.minecraft.world.level.block.MultifaceBlock.getFaceProperty(direction);

            if (!result.hasProperty(property) || !result.getValue(property)) {
                continue;
            }

            var supportPos = pos.relative(direction);

            // Never read a block in an unloaded chunk (that would load it); a wall we can't see is assumed present.
            if (!level.isLoaded(supportPos)) {
                anyFace = true;
                continue;
            }

            if (net.minecraft.world.level.block.MultifaceBlock.canAttachTo(level, direction, supportPos, level.getBlockState(supportPos))) {
                anyFace = true;
            } else {
                result = result.setValue(property, Boolean.FALSE);
            }
        }

        return anyFace ? result : null;
    }

    /** Most web cells a floating cluster may hold before the sweep stops following it (and leaves it alone). */
    private static final int MAX_WEB_CLUSTER = 256;

    /**
     * Clears floating hive growth inside a built piece, looking only at its authored air cells. A vein keeps only faces
     * that still have support (hive edits send no neighbour updates, so it was never told). A web cluster stays only if
     * it touches a vent, an authored web, or holds a captive; otherwise it is a cleared vent's leftover ring. Removals
     * are suppressed and send no updates.
     */
    static void sweepFloatingDecor(ServerLevel level, HiveStructurePlacer.ResolvedPlacement resolved) {
        var airCells = resolved.template().filterBlocks(resolved.placeAt(), resolved.settings(), Blocks.AIR);

        if (airCells.isEmpty()) {
            return;
        }

        var airSet = new java.util.HashSet<BlockPos>(Math.max(16, airCells.size() * 2));
        for (var cell : airCells) {
            airSet.add(cell.pos());
        }

        var webs = new java.util.HashSet<BlockPos>();

        for (var cell : airCells) {
            var pos = cell.pos();

            if (!level.isLoaded(pos)) {
                continue;
            }

            var state = level.getBlockState(pos);

            if (state.is(AlienBlockTags.RESIN_WEBS)) {
                webs.add(pos);
                continue;
            }

            if (state.is(AlienBlockTags.RESIN_VEINS) && state.getBlock() instanceof net.minecraft.world.level.block.MultifaceBlock) {
                var supported = supportedVeinStateOrNull(level, pos, state);

                if (supported != state) {
                    // A waterlogged vein leaves its water behind, not a dry hole in a flooded room.
                    var waterlogged = state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)
                        && state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED);
                    var replacement = supported != null
                        ? supported
                        : waterlogged ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    HiveBuildSuppression.without(() -> {
                        level.setBlock(pos, replacement, BULK_HIVE_BLOCK_FLAGS);
                        return null;
                    });
                }
            }
        }

        if (webs.isEmpty()) {
            return;
        }

        var visited = new java.util.HashSet<BlockPos>();

        for (var start : webs) {
            if (visited.contains(start)) {
                continue;
            }

            var cluster = new ArrayList<BlockPos>();
            var queue = new java.util.ArrayDeque<BlockPos>();
            queue.add(start);
            visited.add(start);
            var anchored = false;

            while (!queue.isEmpty()) {
                var pos = queue.poll();
                cluster.add(pos);

                if (cluster.size() > MAX_WEB_CLUSTER) {
                    anchored = true; // too big to judge cheaply - leave it be
                    break;
                }

                for (var direction : net.minecraft.core.Direction.values()) {
                    var neighbour = pos.relative(direction);

                    // A neighbour in an unloaded chunk is never read; treat the cluster as anchored.
                    if (!level.isLoaded(neighbour)) {
                        anchored = true;
                        continue;
                    }

                    var neighbourState = level.getBlockState(neighbour);

                    if (neighbourState.is(AlienBlockTags.RESIN_VENTS)) {
                        anchored = true; // a live vent's webbing
                    } else if (neighbourState.is(AlienBlockTags.RESIN_WEBS)) {
                        if (!airSet.contains(neighbour)) {
                            anchored = true; // joined to webbing the room was built with
                        } else if (webs.contains(neighbour) && visited.add(neighbour)) {
                            queue.add(neighbour);
                        }
                    }
                }
            }

            if (anchored) {
                continue;
            }

            var holdsCaptive = false;
            for (var pos : cluster) {
                if (HostParking.holdsCaptive(level, pos)) {
                    holdsCaptive = true;
                    break;
                }
            }

            if (holdsCaptive) {
                continue;
            }

            HiveBuildSuppression.without(() -> {
                for (var pos : cluster) {
                    level.setBlock(pos, Blocks.AIR.defaultBlockState(), BULK_HIVE_BLOCK_FLAGS);
                }
                return null;
            });
        }
    }

    /**
     * The allowlist the upkeep pass must not clear: the hive's own blocks (resin by tag), resin containers and the
     * capture anchor. Also exempts them from the breach detector's intrusion test.
     */
    private static boolean isPreserved(BlockState state) {
        if (state.isAir()) {
            return false;
        }
        return state.is(AlienBlocks.JELLY_VAT.get())
            || state.is(AlienBlocks.ANCHOR.get())
            // Resin containers survive a re-stamp with their contents (snapshotHiveBlocks saves full metadata). All
            // four strains are listed since no tag covers them.
            || state.is(AlienBlocks.RESIN_CONTAINER.get())
            || state.is(AlienBlocks.NETHER_RESIN_CONTAINER.get())
            || state.is(AlienBlocks.ABERRANT_RESIN_CONTAINER.get())
            || state.is(AlienBlocks.IRRADIATED_RESIN_CONTAINER.get())
            || state.is(AlienBlockTags.RESIN_VEINS)
            || state.is(AlienBlockTags.RESIN_WEBS);
    }
}
