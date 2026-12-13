package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienBlockTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/**
 * Host-chamber spot reader. Host chambers embed captives in the resin webbing on their walls and columns, so a spot is
 * a {@code resin_webs} cell one above the hive floor beside an open interior cell; the host stands in it facing the
 * cell where its egg goes. Chambers are 2x2 groups sharing a {@code chamber_host} piece id; spots are chosen
 * deterministically per group and spaced out.
 */
public final class HostChamberSlots {

    /** Web spots picked per 2x2 host chamber - a budget, not a hard fence. */
    public static final int HOSTS_PER_CHAMBER = 8;

    /** Feet row: one block above the hive floor, where the densest wall/column webbing sits. */
    private static final int FEET_ABOVE_FLOOR = 1;

    private static final int PREFERRED_SPACING = 5;

    private static final int MIN_SPACING = 2;

    /** A host embedded within this radius of a spot marks it taken. */
    private static final double OCCUPIED_RADIUS = 1.25;

    private HostChamberSlots() {}

    /** A chosen web spot: the cell the host stands in, and the direction it faces (toward the open interior / egg). */
    public record Spot(
        BlockPos pos,
        Direction facing
    ) {}

    /** Min-corner chunks of each 2x2 host chamber (four chunks sharing a {@code chamber_host} piece id). */
    public static List<ChunkPos> hostChamberGroups(HiveLocation location) {
        Map<ChunkPos, String> byChunk = location.structurePieceByChunk();
        var hostChunks = new HashSet<ChunkPos>();
        for (var entry : byChunk.entrySet()) {
            if (entry.getValue().contains("chamber_host")) {
                hostChunks.add(entry.getKey());
            }
        }
        var origins = new ArrayList<ChunkPos>();
        for (var chunk : hostChunks) {
            // Every full 2x2 square of host chunks is a group, overlaps included, so two touching host chambers are
            // both
            // enumerated. Consumers check the world per cell, so duplicate cells cost a few reads and change nothing.
            if (
                hostChunks.contains(new ChunkPos(chunk.x + 1, chunk.z))
                    && hostChunks.contains(new ChunkPos(chunk.x, chunk.z + 1))
                    && hostChunks.contains(new ChunkPos(chunk.x + 1, chunk.z + 1))
            ) {
                origins.add(chunk);
            }
        }
        return origins;
    }

    /**
     * Spaced web spots for the 2x2 host chamber whose min-corner chunk is {@code origin}: standing-height
     * {@code resin_webs} cells with an open front, deterministically thinned so captives spread out.
     */
    public static List<Spot> hostSpots(ServerLevel level, HiveLocation location, ChunkPos origin) {
        // Worked out at most once per BUILD_FREE_SPOT_TTL_TICKS per chamber: carriers inside the hive ask every tick,
        // and each answer read 32 x 32 blocks. Occupancy is still checked live by the callers.
        var perLocation = CHAMBER_SPOTS.computeIfAbsent(location, key -> new java.util.HashMap<>());
        var now = level.getGameTime();
        var cached = perLocation.get(origin.toLong());

        if (cached != null && now - cached.tick() < BUILD_FREE_SPOT_TTL_TICKS && now >= cached.tick()) {
            return cached.spots();
        }

        // The chamber spans four chunks; reading one that isn't loaded would load it on the server thread.
        for (var dx = 0; dx <= 1; dx++) {
            for (var dz = 0; dz <= 1; dz++) {
                if (!level.hasChunk(origin.x + dx, origin.z + dz)) {
                    return List.of();
                }
            }
        }

        var spots = List.copyOf(readHostSpots(level, location, origin));
        perLocation.put(origin.toLong(), new CachedSpots(now, spots));
        return spots;
    }

    /** Each hive's host chamber spots by chamber origin chunk, with when they were read. Weak keys. */
    private static final java.util.Map<HiveLocation, java.util.Map<Long, CachedSpots>> CHAMBER_SPOTS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static List<Spot> readHostSpots(ServerLevel level, HiveLocation location, ChunkPos origin) {
        int y = location.hiveFloorY() + FEET_ABOVE_FLOOR;
        int minX = origin.x << 4;
        int minZ = origin.z << 4;
        int maxX = minX + 31;
        int maxZ = minZ + 31;

        var candidates = new ArrayList<Spot>();
        var pos = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                pos.set(x, y, z);
                if (!level.getBlockState(pos).is(AlienBlockTags.RESIN_WEBS)) {
                    continue;
                }
                var spotPos = new BlockPos(x, y, z);
                var facing = facing(level, spotPos, minX, minZ);
                if (facing == null) {
                    continue; // buried on all sides - no open front for the host to face / egg to sit
                }
                candidates.add(new Spot(spotPos, facing));
            }
        }

        // Deterministic shuffle (seeded by the group), then relaxing-spacing selection. Mirrors
        // HiveChamberSlots.slots().
        var random = RandomSource.create(origin.toLong() ^ 0x40571L);
        for (int i = candidates.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            var tmp = candidates.get(i);
            candidates.set(i, candidates.get(j));
            candidates.set(j, tmp);
        }
        var chosen = new ArrayList<Spot>(HOSTS_PER_CHAMBER);
        for (int spacing = PREFERRED_SPACING; spacing >= MIN_SPACING && chosen.size() < HOSTS_PER_CHAMBER; spacing--) {
            for (Spot candidate : candidates) {
                if (chosen.size() >= HOSTS_PER_CHAMBER) {
                    break;
                }
                if (chosen.contains(candidate)) {
                    continue;
                }
                boolean spaced = true;
                for (Spot existing : chosen) {
                    if (
                        Math.max(
                            Math.abs(candidate.pos().getX() - existing.pos().getX()),
                            Math.abs(candidate.pos().getZ() - existing.pos().getZ())
                        ) < spacing
                    ) {
                        spaced = false;
                        break;
                    }
                }
                if (spaced) {
                    chosen.add(candidate);
                }
            }
        }
        return chosen;
    }

    /** The cell in front of a spot (toward the open interior) where the host's egg is set. */
    public static BlockPos eggDropFor(Spot spot) {
        return spot.pos().relative(spot.facing());
    }

    /**
     * Whether a non-alien living entity is already embedded at {@code spot} (aliens passing through don't count). A
     * host still in a carrier's arms doesn't count either: it can be within reach of the spot it is being delivered to.
     */
    public static boolean isSpotOccupied(ServerLevel level, BlockPos spot) {
        var box = new AABB(spot).inflate(OCCUPIED_RADIUS);
        for (var entity : level.getEntitiesOfClass(LivingEntity.class, box)) {
            if (entity.getType().is(AlienEntityTypeTags.ALIENS)) {
                continue;
            }
            if (com.alien.common.gameplay.hive.party.HostCaptureTask.isBeingCarriedHome(entity)) {
                continue;
            }
            return true;
        }
        return false;
    }

    /** The first free web spot across all built, loaded host chambers of this hive, or {@code null} if none. */
    public static Spot firstFreeSpot(ServerLevel level, HiveLocation location) {
        // Build-free: hosts are webbed in place anywhere in the slab, preferring spots near eggs. HostParking.embed
        // does the
        // webbing as usual; only the spot source differs.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return firstFreeBuildFreeSpot(level, location);
        }

        for (var origin : hostChamberGroups(location)) {
            if (!level.isLoaded(origin.getWorldPosition())) {
                continue;
            }
            for (var spot : hostSpots(level, location, origin)) {
                if (!isSpotOccupied(level, spot.pos())) {
                    return spot;
                }
            }
        }
        return null;
    }

    /**
     * {@return how many host spots are free right now} Counted the same way {@link #firstFreeSpot} looks for one, so
     * this is zero exactly when that returns null. As costly as {@link #firstFreeSpot}; use
     * {@code HostLarder.freeSpots}, which caches it.
     *
     * @param level    the hive's level
     * @param location the hive
     */
    public static int freeSpotCount(ServerLevel level, HiveLocation location) {
        var free = 0;

        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            for (var spot : buildFreeSpots(level, location)) {
                if (!isSpotOccupied(level, spot.pos())) {
                    free++;
                }
            }

            return free;
        }

        // Touching host chambers produce overlapping groups (see hostChamberGroups), so a spot can come up twice; count
        // once.
        var seen = new HashSet<BlockPos>();

        for (var origin : hostChamberGroups(location)) {
            if (!level.isLoaded(origin.getWorldPosition())) {
                continue;
            }

            for (var spot : hostSpots(level, location, origin)) {
                if (seen.add(spot.pos()) && !isSpotOccupied(level, spot.pos())) {
                    free++;
                }
            }
        }

        return free;
    }

    /**
     * Every host spot this hive has, in priority order - the set {@code HostEggDelivery} walks to find a webbed host
     * still waiting for its egg. Normal hives: the webbing of every built host chamber. Build-free: see
     * {@link #buildFreeSpots}.
     */
    public static List<Spot> allHostSpots(ServerLevel level, HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            return buildFreeSpots(level, location);
        }
        var all = new ArrayList<Spot>();
        for (var origin : hostChamberGroups(location)) {
            if (level.isLoaded(origin.getWorldPosition())) {
                all.addAll(hostSpots(level, location, origin));
            }
        }
        return all;
    }

    /** The first unoccupied build-free spot, nearest the eggs first. */
    private static Spot firstFreeBuildFreeSpot(ServerLevel level, HiveLocation location) {
        for (var spot : buildFreeSpots(level, location)) {
            if (!isSpotOccupied(level, spot.pos())) {
                return spot;
            }
        }
        return null;
    }

    /**
     * Build-free host spots: any ground cell beside an egg cluster (then the queen's chunk) with solid floor at the
     * cluster's height, {@link com.alien.common.gameplay.hive.config.BuildFreeClusters#CLUSTER_HEADROOM} open cells and
     * an open cell in front for the egg; never an egg bed or the cell in front of one. The web is laid by
     * {@code HostCaptureTask}. Reads at most {@link #BUILD_FREE_SPOT_CHUNKS} chunks and caches for
     * {@link #BUILD_FREE_SPOT_TTL_TICKS}; occupancy is checked live by the caller.
     */
    private static List<Spot> buildFreeSpots(ServerLevel level, HiveLocation location) {
        var now = level.getGameTime();
        var cached = BUILD_FREE_SPOTS.get(location);
        if (cached != null && now - cached.tick() < BUILD_FREE_SPOT_TTL_TICKS) {
            return cached.spots();
        }

        var center = new ChunkPos(location.centerPos());
        var chunks = new java.util.LinkedHashSet<ChunkPos>(
            com.alien.common.gameplay.hive.config.BuildFreeClusters.eggClusterChunks(location, center)
        );
        chunks.add(center);

        var spots = new ArrayList<Spot>();
        var read = 0;
        for (var chunk : chunks) {
            if (read++ >= BUILD_FREE_SPOT_CHUNKS) {
                break;
            }
            if (!level.isLoaded(chunk.getWorldPosition())) {
                continue;
            }
            spots.addAll(buildFreeSpotsIn(level, location, chunk));
        }

        var frozen = List.copyOf(spots);
        BUILD_FREE_SPOTS.put(location, new CachedSpots(now, frozen));
        return frozen;
    }

    private static List<Spot> buildFreeSpotsIn(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        var floorY = com.alien.common.gameplay.hive.config.BuildFreeClusters.clusterFloorY(level, location, chunk);
        if (floorY == HiveLocation.NO_GROUND) {
            return List.of();
        }
        var standY = floorY + 1;

        var reserved = new HashSet<BlockPos>();
        for (var bed : HiveChamberSlots.eggBedSlots(level, location, chunk)) {
            reserved.add(bed);
            for (var dir : Direction.Plane.HORIZONTAL) {
                reserved.add(bed.relative(dir));
            }
        }

        var candidates = new ArrayList<Spot>();
        var floor = new BlockPos.MutableBlockPos();
        int minX = chunk.getMinBlockX() + 1;
        int minZ = chunk.getMinBlockZ() + 1;
        int maxX = chunk.getMaxBlockX() - 1;
        int maxZ = chunk.getMaxBlockZ() - 1;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                var spotPos = new BlockPos(x, standY, z);
                if (reserved.contains(spotPos)) {
                    continue;
                }
                floor.set(x, floorY, z);
                if (level.getBlockState(floor).getCollisionShape(level, floor).isEmpty()) {
                    continue; // no ground under the host
                }
                if (!com.alien.common.gameplay.hive.config.BuildFreeClusters.hasHeadroom(level, x, standY, z)) {
                    continue; // room for tall hosts
                }
                var facing = buildFreeFacing(level, spotPos, chunk, reserved);
                if (facing != null) {
                    candidates.add(new Spot(spotPos, facing));
                }
            }
        }

        var random = RandomSource.create(chunk.toLong() ^ 0xB0F7L);
        for (int i = candidates.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            var tmp = candidates.get(i);
            candidates.set(i, candidates.get(j));
            candidates.set(j, tmp);
        }
        var chosen = new ArrayList<Spot>(HOSTS_PER_CHAMBER);
        for (int spacing = PREFERRED_SPACING; spacing >= MIN_SPACING && chosen.size() < HOSTS_PER_CHAMBER; spacing--) {
            for (Spot candidate : candidates) {
                if (chosen.size() >= HOSTS_PER_CHAMBER) {
                    break;
                }
                if (chosen.contains(candidate)) {
                    continue;
                }
                boolean spaced = true;
                for (Spot existing : chosen) {
                    if (
                        Math.max(
                            Math.abs(candidate.pos().getX() - existing.pos().getX()),
                            Math.abs(candidate.pos().getZ() - existing.pos().getZ())
                        ) < spacing
                    ) {
                        spaced = false;
                        break;
                    }
                }
                if (spaced) {
                    chosen.add(candidate);
                }
            }
        }
        return chosen;
    }

    /**
     * The side a build-free host faces: toward the chunk's middle (where the cluster is) first, onto a cell with solid
     * ground and two open cells for the egg, and never onto a reserved bed cell.
     */
    private static Direction buildFreeFacing(ServerLevel level, BlockPos spot, ChunkPos chunk, java.util.Set<BlockPos> reserved) {
        Direction towardX = spot.getX() < chunk.getMiddleBlockX() ? Direction.EAST : Direction.WEST;
        Direction towardZ = spot.getZ() < chunk.getMiddleBlockZ() ? Direction.SOUTH : Direction.NORTH;
        for (Direction dir : new Direction[] { towardX, towardZ, towardX.getOpposite(), towardZ.getOpposite() }) {
            var front = spot.relative(dir);
            if (reserved.contains(front)) {
                continue;
            }
            var below = front.below();
            if (level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
                continue; // the egg would fall
            }
            if (isOpenForHost(level, front) && isOpenForHost(level, front.above())) {
                return dir;
            }
        }
        return null;
    }

    /** Chunks read per rebuild: the egg clusters (max 8) plus the queen's own. */
    private static final int BUILD_FREE_SPOT_CHUNKS = 9;

    /** How long a build-free spot list is reused. Two seconds - occupancy is always checked live. */
    private static final long BUILD_FREE_SPOT_TTL_TICKS = 40L;

    private record CachedSpots(
        long tick,
        List<Spot> spots
    ) {}

    private static final Map<HiveLocation, CachedSpots> BUILD_FREE_SPOTS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Air, or the hive's own resin growth - neither blocks a host from being webbed to a wall. */
    private static boolean isOpenForHost(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.isAir()
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS);
    }

    /**
     * Facing from a webbed wall cell toward the open interior: the horizontal direction (biased toward the 2x2 centre)
     * whose neighbour is a two-tall open column. {@code null} if the cell has no open front. Fronts outside the 2x2
     * group are skipped: the egg belongs inside the chamber, and only the group's own four chunks are known loaded.
     */
    private static Direction facing(ServerLevel level, BlockPos spot, int minX, int minZ) {
        int centreX = minX + 16;
        int centreZ = minZ + 16;
        Direction towardX = spot.getX() < centreX ? Direction.EAST : Direction.WEST;
        Direction towardZ = spot.getZ() < centreZ ? Direction.SOUTH : Direction.NORTH;
        for (Direction dir : new Direction[] { towardX, towardZ, towardX.getOpposite(), towardZ.getOpposite() }) {
            var front = spot.relative(dir);
            if (front.getX() < minX || front.getX() > minX + 31 || front.getZ() < minZ || front.getZ() > minZ + 31) {
                continue;
            }
            // Resin growth spreads constantly; if a vein in front of a spot counted as an obstruction, spots would
            // vanish and
            // the hive would stop dispatching host hunts.
            if (isOpenForHost(level, front) && isOpenForHost(level, front.above())) {
                return dir;
            }
        }
        return null;
    }
}
