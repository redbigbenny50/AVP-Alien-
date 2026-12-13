package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.carve.HiveSalvage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.JigsawReplacementProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.jetbrains.annotations.Nullable;

/**
 * Stamps a matched hive piece into the world: places its structure template with the match's rotation (writing air
 * cells, resin and doorways as authored), then records the piece's roles and registers its open doorways as new
 * frontier sockets. Pieces are chunk-aligned, so the offset is the origin chunk's min corner at the hive floor.
 */
public final class HiveStructurePlacer {

    /**
     * Special doorways whose twin jigsaw socket is consumed along with a placement. Every doorway has two jigsaws, and
     * each of these types invites exactly one room, so the twin must not invite a second (royal halls doubling, two
     * scourge chambers). Plain hive_door twins are left alone: merging them could eat a real second doorway on a long
     * wall.
     */
    private static boolean isTwinnedSpecialDoor(String doorType) {
        return doorType.contains("royal") || doorType.contains("scourge") || doorType.contains("jelly");
    }

    private HiveStructurePlacer() {}

    /**
     * Stamps {@code match} for {@code location} in one tick. Returns true on success. Placement is split into
     * {@link #placeWorld} (stamp and drain) and {@link #finalizePlacement} (roles and sockets, once at completion), so
     * a half-built piece exposes no doorways. The routed build path uses carve sites instead; this instant stamp is for
     * fallbacks and the carve-completion stamp. The mate of {@code connectedTo} is excluded from the new sockets.
     */
    public static boolean place(ServerLevel level, HiveLocation location, PieceMatch match, FrontierSocket connectedTo) {
        // Resin going to air during the stamp must not read as a breach; see HiveBuildSuppression.
        return HiveBuildSuppression.without(() -> placeUnsuppressed(level, location, match, connectedTo));
    }

    private static boolean placeUnsuppressed(ServerLevel level, HiveLocation location, PieceMatch match, FrontierSocket connectedTo) {
        if (!placeWorld(level, location, match)) {
            return false;
        }
        finalizePlacement(level, location, match, connectedTo);
        return true;
    }

    /**
     * A resolved placement: template, offset and settings. Shared by {@code CarveSiteWork}'s air-cell enumeration and
     * {@link #placeWorldPatch}, so they can never disagree with {@link #placeWorld} about where a block goes.
     * {@code settings} carries no bounding box; patch stamps bound a copy.
     */
    public record ResolvedPlacement(
        StructureTemplate template,
        BlockPos placeAt,
        StructurePlaceSettings settings
    ) {}

    /**
     * Resolves {@code match} into the template + placement offset + settings the stamp uses, or null if the template is
     * missing. Pure resolution: no world reads or writes. The offset is the origin chunk's min corner at the hive floor
     * row (rotation-corrected); the authored piece sits with its own floor on that row.
     */
    public static @Nullable ResolvedPlacement resolvePlacement(ServerLevel level, HiveLocation location, PieceMatch match) {
        var server = level.getServer();
        var templateOpt = server.getStructureManager().get(match.piece().id());
        if (templateOpt.isEmpty()) {
            Alien.LOGGER.warn("Cannot place hive piece {} - template not found.", match.piece().id());
            return null;
        }
        StructureTemplate template = templateOpt.get();

        // placeInWorld rotates around (0,0,0), pushing some rotations into negative coords; shift the offset so the
        // rotated footprint's min corner stays on the origin chunk (see rotationOffset).
        var originChunk = match.originChunk();
        var size = template.getSize();
        var correction = rotationOffset(match.rotation(), size.getX(), size.getZ());
        var placeAt = new BlockPos(
            originChunk.getMinBlockX() + correction.getX(),
            location.hiveFloorY(),
            originChunk.getMinBlockZ() + correction.getZ()
        );
        var settings = new StructurePlaceSettings()
            .setRotation(match.rotation())
            .setIgnoreEntities(true)
            // Vanilla keeps liquids by default; hive interiors must be dry, so air cells displace water and resin never
            // waterlogs.
            .setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING)
            // Replace each jigsaw with its final_state (air here), so no raw jigsaw blocks remain at doorway seams.
            .addProcessor(JigsawReplacementProcessor.INSTANCE)
            .addProcessor(KEEP_PROTECTED);
        return new ResolvedPlacement(template, placeAt, settings);
    }

    /**
     * Leaves unbreakable blocks (bedrock, end portal frames, reinforced deepslate) and BLib's should-not-be-destroyed
     * tag where they are: the stamp wrote over them like anything else. Not the xenomorph-immune tag, which also holds
     * the hive's own vents and webs that a re-stamp must clear. An ordinary spawner is breakable and still goes to the
     * harvest capture; a protected one is skipped by both. Placement only, never saved, so the processor type is never
     * read.
     */
    static final net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor KEEP_PROTECTED =
        new net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessor() {

            @Override
            public net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo processBlock(
                net.minecraft.world.level.LevelReader level,
                BlockPos offset,
                BlockPos pos,
                net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo blockInfo,
                net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo relativeBlockInfo,
                StructurePlaceSettings settings
            ) {
                var existing = level.getBlockState(relativeBlockInfo.pos());

                if (
                    existing.getDestroySpeed(level, relativeBlockInfo.pos()) < 0.0F
                        || existing.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED)
                ) {
                    return null;
                }

                return relativeBlockInfo;
            }

            @Override
            protected net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType<?> getType() {
                return net.minecraft.world.level.levelgen.structure.templatesystem.StructureProcessorType.NOP;
            }
        };

    /** The world half of placement: template stamp + liquid drain. No roles, no sockets. See {@link #place}. */
    public static boolean placeWorld(ServerLevel level, HiveLocation location, PieceMatch match) {
        return placeWorld(level, location, match, true);
    }

    /**
     * As {@link #placeWorld(ServerLevel, HiveLocation, PieceMatch)}; {@code salvage} false skips the salvage sweep, for
     * a caller that has already swept the footprint itself (a repair re-stamp sweeps before it snapshots the hive's
     * containers, so what the sweep deposits is in the snapshot). Sweeping twice would copy ore twice.
     */
    public static boolean placeWorld(ServerLevel level, HiveLocation location, PieceMatch match, boolean salvage) {
        var resolved = resolvePlacement(level, location, match);
        if (resolved == null) {
            return false;
        }
        // placeInWorld writes air into the piece's air cells, places the resin, and skips structure_void cells so they
        // blend with terrain. No separate box-carve: it would clear the void margins.
        var placeAt = resolved.placeAt();

        // Salvage before the stamp overwrites everything: ore or a chest inside the footprint would otherwise just
        // vanish.
        var pieceBox = resolved.template().getBoundingBox(resolved.settings(), placeAt);

        if (salvage) {
            HiveSalvage.sweepBeforeStamp(
                level,
                location,
                pieceBox,
                HiveSalvage.writtenCells(resolved.template(), resolved.settings(), placeAt)
            );
        }

        boolean placed = resolved.template()
            .placeInWorld(level, placeAt, placeAt, resolved.settings(), RandomSource.create(), 2);

        // Make the footprint strain-consistent: a null lineage variant stamps normal resin, and non-normal piece NBTs
        // carry a normal resin_vent, so retint after the stamp. Reuses the salvage box.
        if (placed) {
            HiveStrainNormalisation.normalise(level, location, pieceBox);
        }
        if (!placed) {
            Alien.LOGGER.warn("Structure placement returned false for hive piece {}.", match.piece().id());
            return false;
        }

        // Drain liquid from the piece's authored air cells only. Draining whole chunks used to cut ragged holes into
        // the lava ocean around nether hives on every re-stamp; structure_void margins and everything outside stay
        // untouched.
        drainStructureAir(level, resolved);
        // ...then follow the water one pocket further, under a hard cap. See drainConnectedPocket.
        drainConnectedPocket(level, resolved);
        // Ceiled dimensions: 4x4 ribbed-resin piers under every occupied chunk so pieces over open air or lava stand on
        // something. Idempotent (see HiveSupportPillars).
        HiveSupportPillars.build(level, location, match);
        return true;
    }

    /**
     * A bounded stamp: places only the authored blocks inside {@code patch} through the same placeInWorld pipeline. The
     * settings are copied before bounding, so the shared {@link ResolvedPlacement} stays unbounded. Used by the carve
     * tick.
     */
    public static boolean placeWorldPatch(ServerLevel level, ResolvedPlacement resolved, BoundingBox patch) {
        var bounded = resolved.settings().copy().setBoundingBox(patch);
        return resolved.template()
            .placeInWorld(level, resolved.placeAt(), resolved.placeAt(), bounded, RandomSource.create(), 2);
    }

    /**
     * The completion stamp: one full pass over the piece, idempotent over what the carve already built, closing the
     * roof and draining liquids. Identical to {@link #placeWorld}; named separately so carve call sites read clearly.
     */
    public static boolean finishWorld(ServerLevel level, HiveLocation location, PieceMatch match) {
        return placeWorld(level, location, match);
    }

    /**
     * The bookkeeping half of placement: chunk roles, socket math and the frontier swap. Runs once, at completion; see
     * {@link #place} for why sockets register only here.
     */
    public static void finalizePlacement(ServerLevel level, HiveLocation location, PieceMatch match, FrontierSocket connectedTo) {
        var originChunk = match.originChunk();
        // Record roles for the occupied chunks and register the piece's open doorways as new frontier sockets.
        String pieceId = match.piece().id().toString();
        for (ChunkPos chunk : match.occupiedChunks()) {
            location.assignStructure(chunk, roleFor(match.piece()), pieceId);
        }
        // Origin + rotation, so upkeep can re-stamp this piece later.
        location.recordBuiltPlacement(originChunk, pieceId, match.rotation());

        // The socket that connected back to the frontier: its cell is the frontier's target chunk (relative to origin)
        // and its facing is the mate of the frontier's facing. Exclude it from the new open sockets.
        int connectedCellX = connectedTo.chunk().x + connectedTo.facing().getStepX() - originChunk.x;
        int connectedCellZ = connectedTo.chunk().z + connectedTo.facing().getStepZ() - originChunk.z;
        // A corner extends the corridor's corner run; anything else resets it. The piece's new doorways carry that
        // run so the planner can cap how many corners chain in a row.
        int cornerRun = match.piece().id().getPath().contains("corner") ? connectedTo.cornerRun() + 1 : 0;
        int straightRun = match.piece().id().getPath().contains("straight") ? connectedTo.straightRun() + 1 : 0;
        var newSockets =
            match.openFrontierSockets(
                connectedCellX,
                connectedCellZ,
                connectedTo.facing().getOpposite(),
                cornerRun,
                straightRun
            );

        // Royal halls don't chain: a hall's far royal door registers downgraded to an ordinary hive door, so it grows
        // tunnels and rooms. Royal doors therefore only exist on the queen chamber.
        if (match.piece().id().getPath().contains("hallway_royal")) {
            newSockets = newSockets.stream()
                .map(
                    socket -> socket.doorType() != null && socket.doorType().contains("royal")
                        ? new FrontierSocket(
                            socket.chunk(),
                            socket.facing(),
                            socket.doorType().replace("_royal_door", "_door"),
                            socket.cornerRun(),
                            socket.straightRun()
                        )
                        : socket
                )
                .collect(java.util.stream.Collectors.toList());
        }
        // The frontier we just consumed is no longer open; remove it and add the piece's remaining doorways.
        location.frontierSockets().remove(connectedTo);
        // One socket registers per jigsaw, so every doorway has a twin entry. Placing a special room consumes the
        // doorway: the twin on the same facing, in this chunk or the neighbour, goes too.
        if (connectedTo != null && connectedTo.doorType() != null && isTwinnedSpecialDoor(connectedTo.doorType())) {
            var consumedType = connectedTo.doorType();
            location.frontierSockets()
                .removeIf(
                    other -> consumedType.equals(other.doorType())
                        && other.facing() == connectedTo.facing()
                        && other.chunk().getChessboardDistance(connectedTo.chunk()) <= 1
                );
        }
        location.frontierSockets().addAll(newSockets);

        Alien.LOGGER.info(
            "Placed hive piece {} (rot {}) at {}; {} new frontier sockets.",
            match.piece().id(),
            match.rotation(),
            originChunk,
            newSockets.size()
        );
    }

    /**
     * Empties water/lava from exactly the piece's authored air cells (filterBlocks resolves them through the stamp's
     * settings, so rotated, offset and minus structure_void). Fluid elsewhere belongs to the world and stays.
     */
    private static void drainStructureAir(ServerLevel level, ResolvedPlacement resolved) {
        var openCells = new java.util.ArrayList<>(
            resolved.template().filterBlocks(resolved.placeAt(), resolved.settings(), net.minecraft.world.level.block.Blocks.AIR)
        );
        // Doorways count as open: a mouth is authored as a jigsaw with final_state air, not air, so it must be added
        // here or water standing in a mouth seals the door.
        openCells.addAll(
            resolved.template().filterBlocks(resolved.placeAt(), resolved.settings(), net.minecraft.world.level.block.Blocks.JIGSAW)
        );
        for (var cell : openCells) {
            var pos = cell.pos();
            var state = level.getBlockState(pos);
            if (state.getFluidState().isEmpty()) {
                continue;
            }
            if (
                state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)
                    && state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED)
            ) {
                level.setBlock(
                    pos,
                    state.setValue(
                        net.minecraft.world.level.block.state.properties.BlockStateProperties.WATERLOGGED,
                        Boolean.FALSE
                    ),
                    2
                );
            } else {
                level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
            }
        }
    }

    /**
     * Ceiling on the widened drain. A pocket the hive is plumbed into is a handful of cells; anything bigger is a body
     * of fluid the hive is built against and is left alone.
     */
    private static final int MAX_POCKET_DRAIN_CELLS = 192;

    /**
     * Widened drain: structure_void cells inside the piece's box are open but never stamped, and fluid in them refills
     * the room. Flood-fills through liquid only from the authored air cells and drains the pocket only when it is
     * enclosed; if the fill leaves the bounding box or exceeds {@link #MAX_POCKET_DRAIN_CELLS}, nothing is written.
     * Partial drains are what cut holes in lava oceans. Liquid blocks only; waterlogged solids are walls.
     */
    private static void drainConnectedPocket(ServerLevel level, ResolvedPlacement resolved) {
        var airCells = resolved.template()
            .filterBlocks(resolved.placeAt(), resolved.settings(), net.minecraft.world.level.block.Blocks.AIR);
        if (airCells.isEmpty()) {
            return;
        }
        var bounds = resolved.template().getBoundingBox(resolved.settings(), resolved.placeAt());
        var seen = new java.util.HashSet<BlockPos>();
        var queue = new java.util.ArrayDeque<BlockPos>();
        for (var cell : airCells) {
            seen.add(cell.pos());
            queue.add(cell.pos());
        }
        var pocket = new java.util.ArrayList<BlockPos>();
        while (!queue.isEmpty()) {
            var current = queue.poll();
            for (var direction : net.minecraft.core.Direction.values()) {
                var next = current.relative(direction);
                if (!seen.add(next)) {
                    continue;
                }
                // The fill escaped the piece: this is the sea, not a pocket. Abandon and write nothing.
                if (!bounds.isInside(next)) {
                    // An unloaded neighbouring chunk is treated the same: abandon rather than load it.
                    if (!level.hasChunkAt(next)) {
                        return;
                    }
                    var outside = level.getBlockState(next);
                    if (!outside.getFluidState().isEmpty() && outside.canBeReplaced()) {
                        return;
                    }
                    continue;
                }
                var state = level.getBlockState(next);
                // Only pure liquid blocks (replaceable with a fluid) extend the fill; air and waterlogged solids don't.
                if (state.getFluidState().isEmpty() || !state.canBeReplaced()) {
                    continue;
                }
                pocket.add(next);
                if (pocket.size() > MAX_POCKET_DRAIN_CELLS) {
                    return; // too big to be a leak; write nothing at all
                }
                queue.add(next);
            }
        }
        for (var pos : pocket) {
            level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        }
    }

    /**
     * The offset that keeps a piece rotated around pivot (0,0,0) aligned with its origin chunk. Rotating block coords
     * around the corner pushes 90/180/270 rotations into negative space; adding this offset shifts the rotated
     * footprint back so its min corner sits at the origin. Uses (size-1) since block coords run 0..size-1.
     */
    private static BlockPos rotationOffset(Rotation rotation, int sizeX, int sizeZ) {
        return switch (rotation) {
            case CLOCKWISE_90 -> new BlockPos(sizeZ - 1, 0, 0);
            case CLOCKWISE_180 -> new BlockPos(sizeX - 1, 0, sizeZ - 1);
            case COUNTERCLOCKWISE_90 -> new BlockPos(0, 0, sizeX - 1);
            default -> BlockPos.ZERO;
        };
    }

    /** The structure role a placed piece's chunks get, by piece category. */
    private static HiveStructureRole roleFor(HivePiece piece) {
        String path = piece.id().getPath();
        if (path.contains("hallway_royal")) {
            return HiveStructureRole.ROYAL_HALLWAY;
        }
        if (path.contains("hallway")) {
            return HiveStructureRole.HALLWAY;
        }
        if (path.contains("hub")) {
            return HiveStructureRole.JUNCTION;
        }
        if (path.contains("jelly")) {
            return HiveStructureRole.JELLY_CHAMBER;
        }
        return HiveStructureRole.CHAMBER;
    }
}
