package com.alien.common.gameplay.hive.lifecycle;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * Where a build-free queen settles when she picks her own spot: an open cavern or other open space with room for her
 * eggsack, since she never carves. Before, she was sent to a rolled depth inside solid rock, nothing was cleared, and
 * her sack could never form, so the hive never started.
 * <p>
 * Prefers a covered space (a cave, a room inside a building) over open sky, and the roomiest floor among those. Reads
 * only loaded chunks, never loads one.
 */
public final class BuildFreeSiteFinder {

    private BuildFreeSiteFinder() {}

    /** Columns are read every this many blocks across a chunk, to keep one search cheap. */
    private static final int COLUMN_STEP = 2;

    /** Radius of floor checked around a candidate: the pad the eggsack stands on reaches about this far. */
    private static final int ROOM_RADIUS = 6;

    /** Floor samples (of the 7x7 grid at 2-block spacing) that must be open for a spot to count as a room. */
    private static final int MIN_OPEN_SAMPLES = 20;

    /** Most open-room checks one search makes (see find). */
    private static final int MAX_ROOM_CHECKS = 384;

    /** Most column cells one search looks at, on top of the room checks (see find). */
    private static final int MAX_CELL_CHECKS = 40_000;

    /**
     * Open cells needed above the floor for the queen (or an empress) to stand: her height rounded up, so 5.5 needs 6.
     * The same count DaughterHiveSiting asks for, so a spot found here is never too low for her.
     */
    private static final int QUEEN_HEADROOM = (int) Math.ceil(
        Math.max(
            com.alien.common.registry.init.AlienEntityTypes.QUEEN_HEIGHT,
            com.alien.common.registry.init.AlienEntityTypes.EMPRESS_HEIGHT
        )
    );

    /** Open cells needed above a sampled floor cell around her (the sack's support points need air above). */
    private static final int SAMPLE_HEADROOM = 3;

    /**
     * The standing position (feet) of the best open space in {@code chunk} or the chunks around it, or null when none
     * is loaded or none has room. {@code preferredY} breaks ties between equally good spaces, nearest first.
     */
    public static @Nullable BlockPos find(ServerLevel level, ChunkPos chunk, int preferredY) {
        BlockPos bestCovered = null;
        BlockPos bestOpen = null;
        long bestCoveredScore = Long.MIN_VALUE;
        long bestOpenScore = Long.MIN_VALUE;

        var bottom = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 2;
        var pos = new BlockPos.MutableBlockPos();
        // A cap on room checks (each reads up to ~600 blocks): this can run on a player's click (a royal jelly
        // block), and a cave-riddled chunk, or a tall world, made it hundreds of thousands of reads in one tick.
        // Column cells are capped too, and solid sections are skipped whole, or solid ground with no room at all
        // still read every cell of nine chunks.
        var roomChecksLeft = MAX_ROOM_CHECKS;
        var cellChecksLeft = MAX_CELL_CHECKS;

        // The picked chunk first; its neighbours only matter when it has no room at all.
        for (var ring = 0; ring <= 1; ring++) {
            for (var cx = chunk.x - ring; cx <= chunk.x + ring; cx++) {
                for (var cz = chunk.z - ring; cz <= chunk.z + ring; cz++) {
                    if (Math.max(Math.abs(cx - chunk.x), Math.abs(cz - chunk.z)) != ring || !level.hasChunk(cx, cz)) {
                        continue;
                    }
                    var top = level.getMaxBuildHeight() - QUEEN_HEADROOM - 1;
                    var sections = level.getChunk(cx, cz).getSections();
                    // Sections whose palette holds nothing a queen could stand in (only full, opaque blocks): no
                    // feet cell there can be open. Read from the palette, not block by block.
                    var mayBeOpen = new boolean[sections.length];
                    for (var i = 0; i < sections.length; i++) {
                        mayBeOpen[i] = sections[i].hasOnlyAir()
                            || sections[i].getStates().maybeHas(state -> !state.canOcclude());
                    }
                    for (var x = (cx << 4) + 1; x < (cx << 4) + 16; x += COLUMN_STEP) {
                        for (var z = (cz << 4) + 1; z < (cz << 4) + 16; z += COLUMN_STEP) {
                            // Nothing stands above the highest motion-blocking block but sky.
                            var surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                            var columnTop = Math.min(top, surface);
                            for (var feetY = bottom; feetY <= columnTop; feetY++) {
                                var section = level.getSectionIndex(feetY);
                                if (section >= 0 && section < sections.length && !mayBeOpen[section]) {
                                    // Jump to the top of this section; the loop steps into the next one.
                                    feetY = (net.minecraft.core.SectionPos.blockToSectionCoord(feetY) << 4) + 15;
                                    continue;
                                }
                                if (cellChecksLeft-- <= 0) {
                                    return bestCovered != null ? bestCovered : bestOpen;
                                }
                                if (!isStandingCell(level, pos, x, feetY, z, QUEEN_HEADROOM)) {
                                    continue;
                                }
                                if (roomChecksLeft-- <= 0) {
                                    return bestCovered != null ? bestCovered : bestOpen;
                                }
                                var samples = openSamples(level, pos, x, feetY, z);
                                if (samples < MIN_OPEN_SAMPLES) {
                                    continue;
                                }
                                // Roomier first, then nearer the preferred height.
                                var score = samples * 1000L - Math.abs(feetY - preferredY);
                                var covered = feetY < surface - 1 && !level.canSeeSky(pos.set(x, feetY, z));
                                if (covered && score > bestCoveredScore) {
                                    bestCoveredScore = score;
                                    bestCovered = new BlockPos(x, feetY, z);
                                } else if (!covered && score > bestOpenScore) {
                                    bestOpenScore = score;
                                    bestOpen = new BlockPos(x, feetY, z);
                                }
                            }
                        }
                    }
                }
            }
            if (bestCovered != null || bestOpen != null) {
                break;
            }
        }
        return bestCovered != null ? bestCovered : bestOpen;
    }

    /** Open floor samples around a spot, on a 7x7 grid at 2-block spacing, each within a block of the spot's height. */
    private static int openSamples(ServerLevel level, BlockPos.MutableBlockPos pos, int x, int feetY, int z) {
        var open = 0;
        for (var dx = -ROOM_RADIUS; dx <= ROOM_RADIUS; dx += 2) {
            for (var dz = -ROOM_RADIUS; dz <= ROOM_RADIUS; dz += 2) {
                if (!level.hasChunk((x + dx) >> 4, (z + dz) >> 4)) {
                    continue;
                }
                for (var dy = -1; dy <= 1; dy++) {
                    if (isStandingCell(level, pos, x + dx, feetY + dy, z + dz, SAMPLE_HEADROOM)) {
                        open++;
                        break;
                    }
                }
            }
        }
        return open;
    }

    /** Solid, dry floor below and {@code headroom} open, dry cells from the feet up. */
    private static boolean isStandingCell(
        ServerLevel level,
        BlockPos.MutableBlockPos pos,
        int x,
        int feetY,
        int z,
        int headroom
    ) {
        pos.set(x, feetY - 1, z);
        var below = level.getBlockState(pos);
        if (below.getCollisionShape(level, pos).isEmpty() || !below.getFluidState().isEmpty()) {
            return false;
        }
        for (var dy = 0; dy < headroom; dy++) {
            pos.set(x, feetY + dy, z);
            var state = level.getBlockState(pos);
            if (!state.getFluidState().isEmpty() || !state.getCollisionShape(level, pos).isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
