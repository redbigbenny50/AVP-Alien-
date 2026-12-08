package com.alien.common.gameplay.hive.structure;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.dimension.EndStyleHiveRules;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Fortress-style support pillars under hive pieces, in every dimension that builds (not End-style, per
 * {@link EndStyleHiveRules#forbidsConstruction}). A pier only grows where a piece overhangs open ground; a buried piece
 * finds rock in its first layer and places nothing. Chambers get a pier per chunk; a hallway chunk only when no pier
 * stands within {@value #HALLWAY_CLEARANCE_CHUNKS} chunk. Chunks that actually grew a pier are recorded on the location
 * so spacing survives reloads. Each pier is a stepped capital (10, 8, 6, 5) over a 4x4 shaft in the strain's ribbed
 * resin.
 */
public final class HiveSupportPillars {

    /**
     * Cross-section per layer, top-down from the structure's underside: the stepped capital before the 4x4 shaft.
     * Layers past the array use the shaft size.
     */
    private static final int[] LAYER_SIZES_TOP_DOWN = { 10, 8, 6, 5 };

    /** Shaft cross-section below the capital, in blocks. */
    private static final int PILLAR_SIZE = 4;

    /** A hallway chunk skips its pillar when one already stands within this Chebyshev chunk distance. */
    private static final int HALLWAY_CLEARANCE_CHUNKS = 1;

    /**
     * How far a pier may descend before giving up; only matters over a real void (End islands, sky dimensions), which
     * would otherwise grow a shaft to the world bottom.
     */
    private static final int MAX_PILLAR_DEPTH_BLOCKS = 128;

    private HiveSupportPillars() {}

    /** Pillars for one piece: every chunk for chambers, spaced for hallways. Any dimension that builds at all. */
    public static void build(ServerLevel level, HiveLocation location, PieceMatch match) {
        if (EndStyleHiveRules.forbidsConstruction(level)) {
            return; // End-style hives have nothing to prop
        }
        int topY = location.hiveFloorY() - 1;
        // The terrain floor (HiveWorldHeight), not the build floor, so a pier never grows into a height mod's extra
        // void.
        int bottomY = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 1;
        if (topY <= bottomY) {
            return;
        }
        var hallway = match.piece().id().getPath().contains("hallway");
        BlockState block = null;
        for (ChunkPos chunk : match.occupiedChunks()) {
            if (location.supportPillarChunks().contains(chunk.toLong())) {
                continue; // this chunk already carries its pier
            }
            if (hallway && pillarNearby(location, chunk)) {
                continue; // sparse rule: corridors borrow the neighbour's support
            }
            if (block == null) {
                block = ribbedResinFor(location);
            }
            // Buried chunks place nothing and stay unrecorded; if the ground under them is mined out later, they pier
            // then.
            if (buildPillar(level, chunk, topY, bottomY, block)) {
                location.supportPillarChunks().add(chunk.toLong());
            }
        }
    }

    private static boolean pillarNearby(HiveLocation location, ChunkPos chunk) {
        for (int dx = -HALLWAY_CLEARANCE_CHUNKS; dx <= HALLWAY_CLEARANCE_CHUNKS; dx++) {
            for (int dz = -HALLWAY_CLEARANCE_CHUNKS; dz <= HALLWAY_CLEARANCE_CHUNKS; dz++) {
                if (
                    (dx != 0 || dz != 0)
                        && location.supportPillarChunks().contains(ChunkPos.asLong(chunk.x + dx, chunk.z + dz))
                ) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Descends layer by layer, filling air, fluids and replaceables with ribbed resin; the first layer needing no fill
     * is solid ground and stops it. Returns true if anything was placed (the chunk grew a pier).
     */
    private static boolean buildPillar(ServerLevel level, ChunkPos chunk, int topY, int bottomY, BlockState block) {
        var pos = new BlockPos.MutableBlockPos();
        var placedAny = false;
        int floorY = Math.max(bottomY, topY - MAX_PILLAR_DEPTH_BLOCKS);
        for (int y = topY; y >= floorY; y--) {
            int layerIndex = topY - y;
            int size = layerIndex < LAYER_SIZES_TOP_DOWN.length ? LAYER_SIZES_TOP_DOWN[layerIndex] : PILLAR_SIZE;
            // Every layer centres on the chunk midpoint: start = (16 - size) / 2.
            int x0 = chunk.getMinBlockX() + (16 - size) / 2;
            int z0 = chunk.getMinBlockZ() + (16 - size) / 2;
            var filled = 0;
            for (int dx = 0; dx < size; dx++) {
                for (int dz = 0; dz < size; dz++) {
                    pos.set(x0 + dx, y, z0 + dz);
                    var state = level.getBlockState(pos);
                    if (state.isAir() || !state.getFluidState().isEmpty() || state.canBeReplaced()) {
                        level.setBlock(pos, block, Block.UPDATE_CLIENTS);
                        filled++;
                    }
                }
            }
            if (filled == 0) {
                return placedAny; // seated on ground (or a previous pass's own resin)
            }
            placedAny = true;
        }
        return placedAny;
    }

    /** The strain's ribbed resin; a hive with no lineage yet uses normal. */
    private static BlockState ribbedResinFor(HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        var type = AlienVariantTypes.getFor(variant == null ? AlienVariant.NORMAL : variant);
        if (type == AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.RIBBED_NETHER_RESIN.get()
                .defaultBlockState();
        }
        if (type == AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.RIBBED_ABERRANT_RESIN.get()
                .defaultBlockState();
        }
        if (type == AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.RIBBED_IRRADIATED_RESIN.get()
                .defaultBlockState();
        }
        return com.alien.common.registry.init.block.AlienResinBlocks.RIBBED_RESIN.get().defaultBlockState();
    }
}
