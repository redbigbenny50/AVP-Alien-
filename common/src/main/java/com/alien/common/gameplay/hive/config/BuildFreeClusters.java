package com.alien.common.gameplay.hive.config;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cluster chunks replace rooms in build-free mode. {@code HiveChamberSlots.slots()} only looks for
 * RESIN_TENDRILS-tagged floor with air above, so stamping a tendril disc in a chunk gives egg hauling and vat spawning
 * their spots with no other changes. The disc is clamped to its chunk so one cluster stays one chunk and the
 * per-cluster counts hold.
 */
public final class BuildFreeClusters {

    /** Requested disc radius. Clamped by the chunk edge and the wall margin, so it is a ceiling not a promise. */
    private static final int DISC_RADIUS = 6;

    /** Open blocks required above a cluster cell, counting the standing cell (tall hosts). Build-free only. */
    public static final int CLUSTER_HEADROOM = 4;

    /** How long a cluster's measured floor is trusted before it is looked up again (terrain can be dug). One minute. */
    private static final long FLOOR_TTL_TICKS = 1200L;

    /** Minimum gap between re-stamps of the same cluster. Stamping is idempotent; this only bounds the scan cost. */
    private static final long RESTAMP_INTERVAL_TICKS = 600L;

    /**
     * Per hive, per cluster chunk: {floorY, measuredAtTick, lastStampTick}. Weakly keyed on the location, so a removed
     * hive takes its entries with it; nothing here is persisted (it is all re-derivable from the blocks).
     */
    private static final java.util.Map<HiveLocation, java.util.Map<Long, long[]>> FLOORS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Kept clear of the chunk edge so a disc never bleeds into the neighbour it does not own. */
    private static final int WALL_MARGIN = 2;

    private BuildFreeClusters() {}

    /**
     * The chunks this hive uses as egg clusters, nearest first from {@code from}. Deterministic from the location id
     * and centre, so every caller (haulers, diagnostics, vat passes) agrees on the same chunks without storing
     * anything.
     */
    public static List<ChunkPos> eggClusterChunks(HiveLocation location, ChunkPos from) {
        var config = HiveLocationRegistry.INSTANCE.config();
        if (!config.buildFreeAdditionalEggClusters()) {
            return List.of();
        }
        return clusterChunks(location, from, Kind.EGG, Math.min(config.buildFreeEggClusterAmount(), MAX_EGG_CLUSTERS));
    }

    /** As {@link #eggClusterChunks}, for jelly vats. Its own run of the order, so vats and eggs never share a chunk. */
    public static List<ChunkPos> jellyClusterChunks(HiveLocation location, ChunkPos from) {
        var config = HiveLocationRegistry.INSTANCE.config();
        return clusterChunks(location, from, Kind.JELLY, Math.min(config.buildFreeJellyClusterAmount(), MAX_JELLY_CLUSTERS));
    }

    /** As {@link #eggClusterChunks}, for the scourge vats. */
    public static List<ChunkPos> scourgeClusterChunks(HiveLocation location, ChunkPos from) {
        var config = HiveLocationRegistry.INSTANCE.config();
        return clusterChunks(location, from, Kind.SCOURGE, Math.min(config.buildFreeScourgeClusterAmount(), MAX_SCOURGE_CLUSTERS));
    }

    private static final int MAX_EGG_CLUSTERS = 8;

    private static final int MAX_JELLY_CLUSTERS = 9;

    private static final int MAX_SCOURGE_CLUSTERS = 1;

    private enum Kind {
        EGG,
        JELLY,
        SCOURGE
    }

    /**
     * Which kind each place in the hive's chunk order is kept for, nearest ring first (see chunkOrder). The kinds take
     * turns, the scourge early, so the 8 chunks a new hive claims around its centre already hold jelly, eggs and the
     * scourge, and the rest follow as the claim spreads outward. Places are fixed: a kind never overlaps another, and
     * changing one kind's amount never moves another kind's clusters. Past the end of this list, no clusters.
     */
    private static final Kind[] PLACES = {
        Kind.JELLY,
        Kind.EGG,
        Kind.SCOURGE,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY,
        Kind.EGG,
        Kind.JELLY
    };

    /**
     * Stamps the tendril disc for a cluster chunk if it isn't already there. Idempotent: it only writes cells that
     * aren't already this strain's tendril, so no "built" flag can drift. Uses the strain's own tendril, since slots
     * match the tag.
     */
    public static void stampCluster(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        var entry = floorEntry(level, location, chunk);
        if (entry[0] == HiveLocation.NO_GROUND) {
            return;
        }
        var now = level.getGameTime();
        if (entry[2] != Long.MIN_VALUE && now - entry[2] < RESTAMP_INTERVAL_TICKS) {
            return; // stamped a moment ago
        }
        entry[2] = now;

        var tendril = strainTendril(location);
        // The measured standing floor, not location.hiveFloorY(): in build-free that is the bottom of the band, and
        // writing tendrils there replaced stone with resin that had no open space above.
        var floorY = (int) entry[0];
        var centerX = chunk.getMiddleBlockX();
        var centerZ = chunk.getMiddleBlockZ();
        var radiusSq = DISC_RADIUS * DISC_RADIUS;
        var pos = new BlockPos.MutableBlockPos();

        for (var dx = -DISC_RADIUS; dx <= DISC_RADIUS; dx++) {
            for (var dz = -DISC_RADIUS; dz <= DISC_RADIUS; dz++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                var x = centerX + dx;
                var z = centerZ + dz;
                if (
                    x < chunk.getMinBlockX() + WALL_MARGIN
                        || x > chunk.getMaxBlockX() - WALL_MARGIN
                        || z < chunk.getMinBlockZ() + WALL_MARGIN
                        || z > chunk.getMaxBlockZ() - WALL_MARGIN
                ) {
                    continue; // clamped to its own chunk - see the class doc
                }
                pos.set(x, floorY, z);
                var state = level.getBlockState(pos);
                if (state.is(AlienBlockTags.RESIN_TENDRILS)) {
                    continue;
                }
                // Only re-skin exposed ground: a solid, breakable, plain block with CLUSTER_HEADROOM open cells above.
                if (
                    state.getCollisionShape(level, pos).isEmpty()
                        || !state.getFluidState().isEmpty()
                        || com.alien.common.gameplay.hive.structure.HiveBlockProtection.skipForStamp(level, pos, state)
                        || !hasHeadroom(level, pos.getX(), floorY + 1, pos.getZ())
                ) {
                    continue;
                }
                level.setBlockAndUpdate(pos, tendril.defaultBlockState());
            }
        }
    }

    /**
     * The floor-block Y a cluster in {@code chunk} sits on, or {@link HiveLocation#NO_GROUND}. Measured at the chunk's
     * middle column (falling back to four nearby columns) with {@link HiveLocation#standingFloorY}, and cached for
     * {@link #FLOOR_TTL_TICKS} so slot reads and haulers do not re-scan the column every call.
     */
    public static int clusterFloorY(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        return (int) floorEntry(level, location, chunk)[0];
    }

    private static long[] floorEntry(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        var perHive = FLOORS.computeIfAbsent(location, key -> new java.util.concurrent.ConcurrentHashMap<>());
        var now = level.getGameTime();
        var entry = perHive.get(chunk.toLong());
        if (entry != null && now - entry[1] < FLOOR_TTL_TICKS) {
            return entry;
        }
        var floorY = HiveLocation.NO_GROUND;
        int[][] probes = { { 0, 0 }, { -3, -3 }, { 3, 3 }, { -3, 3 }, { 3, -3 } };
        // Keep a known floor while its tendril disc is still there. Re-measuring from scratch read a vat grown on the
        // middle column as the floor (its top is a standing cell), which hid every slot and stranded that cluster's
        // jelly.
        if (entry != null && entry[0] != HiveLocation.NO_GROUND && level.hasChunk(chunk.x, chunk.z)) {
            var check = new BlockPos.MutableBlockPos();
            for (var probe : probes) {
                check.set(chunk.getMiddleBlockX() + probe[0], (int) entry[0], chunk.getMiddleBlockZ() + probe[1]);
                if (level.getBlockState(check).is(AlienBlockTags.RESIN_TENDRILS)) {
                    entry[1] = now;
                    return entry;
                }
            }
        }
        for (var probe : probes) {
            var x = chunk.getMiddleBlockX() + probe[0];
            var z = chunk.getMiddleBlockZ() + probe[1];
            floorY = location.standingFloorY(level, x, z);
            if (floorY != HiveLocation.NO_GROUND) {
                // A vat's top is a standing cell, so a vat on this column reads as the floor. The cache above is lost
                // on
                // a restart, so step down to the block the vat stands on instead.
                floorY = belowVats(level, x, floorY, z);
                break;
            }
        }
        var lastStamp = entry == null ? Long.MIN_VALUE : entry[2];
        entry = new long[] { floorY, now, lastStamp };
        perHive.put(chunk.toLong(), entry);
        return entry;
    }

    /** {@code floorY}, or the block under it while that floor is a jelly vat (vats stand on the cluster floor). */
    private static int belowVats(ServerLevel level, int x, int floorY, int z) {
        var pos = new BlockPos.MutableBlockPos(x, floorY, z);
        for (var step = 0; step < 4 && pos.getY() > level.getMinBuildHeight(); step++) {
            if (!(level.getBlockState(pos).getBlock() instanceof com.alien.common.gameplay.block.jelly.JellyVatBlock)) {
                break;
            }
            pos.move(0, -1, 0);
        }
        return pos.getY();
    }

    /**
     * {@link #CLUSTER_HEADROOM} open, dry cells starting at the standing cell. Hive webbing and veins count as open.
     */
    public static boolean hasHeadroom(net.minecraft.world.level.Level level, int x, int standingY, int z) {
        var pos = new BlockPos.MutableBlockPos();
        for (var dy = 0; dy < CLUSTER_HEADROOM; dy++) {
            pos.set(x, standingY + dy, z);
            var state = level.getBlockState(pos);
            var open = state.isAir()
                || state.is(AlienBlockTags.RESIN_VEINS)
                || state.is(AlienBlockTags.RESIN_WEBS)
                || (state.canBeReplaced() && state.getFluidState().isEmpty());
            if (!open) {
                return false;
            }
        }
        return true;
    }

    /**
     * This kind's first {@code count} places in the hive's fixed chunk order (see {@link #PLACES}), and of those the
     * chunks the hive has claimed (a cluster in a chunk not claimed yet appears when it is). The order covers the whole
     * territory box, claimed or not, so a cluster never moves as the claim grows; a moved cluster used to strand its
     * vats, their jelly and its eggs. Skips the centre: the queen's egg ring.
     */
    private static List<ChunkPos> clusterChunks(HiveLocation location, ChunkPos from, Kind kind, int count) {
        if (count <= 0) {
            return List.of();
        }

        var order = chunkOrder(location);
        var chosen = new ArrayList<ChunkPos>();
        var taken = 0;
        for (var i = 0; i < Math.min(order.size(), PLACES.length) && taken < count; i++) {
            if (PLACES[i] != kind) {
                continue;
            }
            taken++;
            var candidate = order.get(i);
            if (location.claimedChunks().contains(candidate)) {
                chosen.add(candidate);
            }
        }
        chosen.sort(Comparator.comparingInt(c -> Math.max(Math.abs(c.x - from.x), Math.abs(c.z - from.z))));
        return chosen;
    }

    /** Each hive's chunk order, cached since it only depends on the hive's id, centre and the base radius. */
    private static final java.util.Map<HiveLocation, CachedOrder> ORDERS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private record CachedOrder(
        long centre,
        int radius,
        List<ChunkPos> order
    ) {}

    /**
     * Every chunk of the territory box but the centre, ring by ring outward (the way a claim grows), shuffled within
     * each ring by a seed from the hive's id. Uses the base radius, not the empress one, so a hive gaining an empress
     * keeps its clusters where they are.
     */
    private static List<ChunkPos> chunkOrder(HiveLocation location) {
        var center = new ChunkPos(location.centerPos());
        var radius = Math.max(1, HiveLocationRegistry.INSTANCE.config().buildFreeTerritoryRadiusChunks());
        var cached = ORDERS.get(location);
        if (cached != null && cached.centre() == center.toLong() && cached.radius() == radius) {
            return cached.order();
        }

        var candidates = new ArrayList<ChunkPos>();
        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                if (dx != 0 || dz != 0) {
                    candidates.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
        }
        var seed = (long) location.id().value().hashCode();
        candidates.sort(
            Comparator.<ChunkPos>comparingInt(c -> Math.max(Math.abs(c.x - center.x), Math.abs(c.z - center.z)))
                .thenComparingLong(c -> mix(seed, c.x, c.z))
        );
        var order = List.copyOf(candidates);
        ORDERS.put(location, new CachedOrder(center.toLong(), radius, order));
        return order;
    }

    /**
     * Stamps a jelly cluster and grows its vats. In this mode no jelly chamber ever finishes, so
     * {@code HiveRouter.growVatsIfJellyChamber} never runs. Calls {@code adoptHiveStrain()} so the vat wears the hive's
     * shell at once (block-entity registration order differs between loaders).
     */
    public static void stampJellyCluster(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        stampCluster(level, location, chunk);

        for (var slot : com.alien.common.gameplay.hive.structure.HiveChamberSlots.vatSlots(level, location, chunk)) {
            if (level.getBlockEntity(slot) instanceof com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity existing) {
                existing.adoptHiveStrain();
                continue;
            }
            level.setBlock(
                slot,
                com.alien.common.registry.init.block.AlienBlocks.JELLY_VAT.get().defaultBlockState(),
                3
            );
            if (level.getBlockEntity(slot) instanceof com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity vat) {
                vat.adoptHiveStrain();
            }
        }
    }

    /**
     * The tendril block for this hive's strain. Must be the strain's own block: {@code HiveChamberSlots} matches the
     * tag, and normal tendrils in a nether hive gave zero slots. Same switch as {@code
     * OvipositorManager.strainResinBone}.
     */
    private static net.minecraft.world.level.block.Block strainTendril(HiveLocation location) {
        var type = AlienVariantTypes.getFor(location.lineageVariantOrNull());

        if (type == AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.ABERRANT_RESIN_TENDRIL.get();
        }
        if (type == AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.NETHER_RESIN_TENDRIL.get();
        }
        if (type == AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.IRRADIATED_RESIN_TENDRIL.get();
        }

        return com.alien.common.registry.init.block.AlienResinBlocks.RESIN_TENDRIL.get();
    }

    /** This hive's own strain of resin web - the block a build-free host is webbed into. Same switch as the tendril. */
    public static net.minecraft.world.level.block.Block strainWeb(HiveLocation location) {
        var type = AlienVariantTypes.getFor(location.lineageVariantOrNull());

        if (type == AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.ABERRANT_RESIN_WEB.get();
        }
        if (type == AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.NETHER_RESIN_WEB.get();
        }
        if (type == AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.IRRADIATED_RESIN_WEB.get();
        }

        return com.alien.common.registry.init.block.AlienResinBlocks.RESIN_WEB.get();
    }

    private static long mix(long seed, int x, int z) {
        var h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (z * 0xC2B2AE3D27D4EB4FL);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        return h;
    }
}
