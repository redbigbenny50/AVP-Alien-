package com.alien.common.gameplay.hive.growth;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/**
 * Picks chunks a location should try to claim, from the cardinal frontier of its claimed chunks, skipping chunks other
 * locations own. Loaded growth takes the candidate closest to the centre and needs a member standing in it, so growth
 * is driven by xenos exploring; passive unloaded growth picks a random candidate with no loaded check. Cross-lineage
 * contests aren't implemented, so claims never overlap.
 */
public final class ChunkPicker {

    private static final int[][] CARDINAL_OFFSETS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

    private ChunkPicker() {}

    public static @Nullable ChunkPos pickNextChunk(ServerLevel level, HiveLocation location, HiveConfig config) {
        if (location.claimedChunks().size() >= com.alien.common.gameplay.hive.config.BuildFreeMode.claimChunkCap(location, config)) {
            return null;
        }

        var centerChunk = new ChunkPos(location.centerPos());
        var frontier = collectFrontier(level, location, true, config);

        if (frontier.isEmpty()) {
            return null;
        }

        // Tiebreak (Chebyshev, Manhattan, x, z): within a ring, axial cells come before corners, so partial fills grow
        // symmetrically from a cross toward a square.
        return frontier
            .stream()
            .min(
                Comparator.<ChunkPos>comparingInt(c -> chebyshev(c, centerChunk))
                    .thenComparingInt(c -> manhattan(c, centerChunk))
                    .thenComparingInt(c -> c.x)
                    .thenComparingInt(c -> c.z)
            )
            .orElse(null);
    }

    public static @Nullable ChunkPos pickPassiveChunk(ServerLevel level, HiveLocation location, HiveConfig config) {
        if (location.claimedChunks().size() >= com.alien.common.gameplay.hive.config.BuildFreeMode.claimChunkCap(location, config)) {
            return null;
        }

        var frontier = new ArrayList<>(collectFrontier(level, location, false, config));
        if (frontier.isEmpty()) {
            return null;
        }

        return frontier.get(level.random.nextInt(frontier.size()));
    }

    private static Set<ChunkPos> collectFrontier(
        ServerLevel level,
        HiveLocation location,
        boolean requireLoadedMember,
        HiveConfig config
    ) {
        var dimension = location.dimension();
        var frontier = new HashSet<ChunkPos>();
        var locationFaction = Alien.MOD.factions().get(location.id().value());
        var centerChunk = new ChunkPos(location.centerPos());
        // A build-free hive uses its own radius (wider under an empress).
        var maxRadius = com.alien.common.gameplay.hive.config.BuildFreeMode.claimRadiusChunks(location, config);
        // Where the loaded members stand, worked out once per pick: asking every member for every candidate cost
        // candidates x members entity lookups. Same answer.
        Set<Long> memberChunks = requireLoadedMember ? memberChunks(level, locationFaction) : Set.of();

        for (var owned : location.claimedChunks()) {
            for (var offset : CARDINAL_OFFSETS) {
                var candidate = new ChunkPos(owned.x + offset[0], owned.z + offset[1]);

                if (location.claimedChunks().contains(candidate)) {
                    continue;
                }

                // Stay within maxRadius (Chebyshev) of the centre chunk, e.g. radius 9 => 19x19, so thin "snake"
                // claims can't sprawl; separate from the chunk count cap.
                if (chebyshev(candidate, centerChunk) > maxRadius) {
                    continue;
                }

                // Skip chunks owned by any other location.
                var occupant = HiveLocationRegistry.INSTANCE.getByChunk(dimension, candidate);
                if (occupant != null) {
                    continue;
                }

                if (requireLoadedMember) {
                    // Candidate must be loaded...
                    if (!level.getChunkSource().hasChunk(candidate.x, candidate.z)) {
                        continue;
                    }

                    // ...and have a location member standing in it.
                    if (!memberChunks.contains(candidate.toLong())) {
                        continue;
                    }
                }

                frontier.add(candidate);
            }
        }

        return frontier;
    }

    /** The chunks (as longs) that loaded location members stand in. */
    private static Set<Long> memberChunks(
        ServerLevel level,
        @Nullable com.blib.api.common.faction.v1.Faction<?> locationFaction
    ) {
        if (locationFaction == null) {
            return Set.of();
        }
        var chunks = new HashSet<Long>();
        for (var member : locationFaction.membership().getMembers()) {
            if (!(member instanceof FactionMember.Entity entityMember)) {
                continue;
            }
            var entity = level.getEntity(entityMember.uuid());
            if (entity == null) {
                continue;
            }
            chunks.add(ChunkPos.asLong(entity.blockPosition()));
        }
        return chunks;
    }

    private static int chebyshev(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }

    private static int manhattan(ChunkPos a, ChunkPos b) {
        return Math.abs(a.x - b.x) + Math.abs(a.z - b.z);
    }
}
