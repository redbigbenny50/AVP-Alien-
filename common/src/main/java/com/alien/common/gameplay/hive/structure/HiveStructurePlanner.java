package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.init.block.AlienResinBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/**
 * Drives hive structure growth: on a coarse cadence it takes the open frontier sockets, asks the matcher which pieces
 * fit in free chunks, and grows one piece. Royal halls only attach to the core's royal sockets and expose only general
 * doors, so they can't chain. Growth stops at the build plan's extent square, pieces are weighted by type, corner and
 * straight runs are capped, and chambers follow the plan's caps and floors.
 */
public final class HiveStructurePlanner {

    /**
     * Update flags for bulk hive placement: clients only, no neighbour updates (as vanilla structure generation does).
     * Neighbour updates made every disturbed leaf, sand and water block schedule a tick, which flooded a dedicated
     * server with hundreds of thousands of pending block ticks. Trade-off: fluids and sand don't flow into freshly
     * carved space. Interactive single placements (jelly vats, spawners, harvest capture) still use flag 3.
     */
    private static final int BULK_HIVE_BLOCK_FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS;

    // Corridor weights: corners and straights carry the snaking, tees are the occasional branch, and 4-way pieces
    // (cross, hub) are uncommon so the hive doesn't read as a grid.
    private static final int WEIGHT_CORNER = 6;

    private static final int WEIGHT_STRAIGHT = 6;

    private static final int WEIGHT_TEE = 5;

    private static final int WEIGHT_CROSS = 3;

    private static final int WEIGHT_HUB = 3;

    private static final int WEIGHT_CHAMBER = 6;

    private static final int WEIGHT_ROYAL = 10;

    private static final int WEIGHT_DEFAULT = 4;

    // At most this many corner pieces back-to-back before a non-corner must break the run.
    private static final int MAX_CORNER_RUN = 3;

    // At most this many straights in a row before a corridor must turn, branch or hit a room.
    private static final int MAX_STRAIGHT_RUN = 2;

    // Hive doors are a fixed square opening centred on the chunk's wall, from floor level up (used by the cap).
    private static final int DOOR_SIZE = 8;

    /**
     * A hive's build plan: extent and room targets, kept in one place so a bigger hive could return a different plan
     * from {@link #planFor}. Egg / host / jelly-vault / raid targets are caps; minHost, minRaid and minJunctions are
     * guaranteed floors; roomSpacing keeps rooms apart. Jelly-royal and scourge rooms are limited by their own doors.
     */
    private record BuildPlan(
        int maxExtentChunks,
        int minJunctions,
        int roomSpacing,
        int minHost,
        int minRaid,
        float chamberChance,
        int targetEgg,
        int targetHost,
        int targetJellyVault,
        int targetRaid
    ) {}

    // 3-chunk core plus maxExtentChunks per side gives a (2 * maxExtentChunks + 1) square: 9 -> 19x19.
    private static final BuildPlan BASE_PLAN = new BuildPlan(9, 3, 4, 1, 1, 0.25f, 4, 2, 5, 1);

    /**
     * How many egg chambers this hive is planned to have. {@code HiveRouter} uses it to decide whether a dead end it
     * would seal should become an egg cell instead; it reads the same plan the placer uses.
     */
    public static int targetEggChambers(HiveLocation location) {
        return planFor(location).targetEgg();
    }

    /** The build plan for a hive. Every hive uses the base plan for now; this is the hook for an expanded one. */
    private static BuildPlan planFor(HiveLocation location) {
        return BASE_PLAN;
    }

    private HiveStructurePlanner() {}

    /**
     * Attempts to grow the hive by one piece. Returns true if a piece was placed.
     *
     * @param server   the server
     * @param level    the (loaded) level the hive is in
     * @param location the hive location to grow
     */
    public static boolean tryGrow(MinecraftServer server, ServerLevel level, HiveLocation location) {
        var frontier = location.frontierSockets();
        if (frontier.isEmpty()) {
            return false;
        }

        var registry = HivePieceRegistry.get(server);
        // Occupancy is what is built, not what is claimed (claimed-but-empty ground can still be built on), and only
        // loaded chunks may be touched: hasChunk never loads, so nothing is generated or stamped synchronously.
        var claimed = location.structurePieceByChunk().keySet();
        java.util.function.Predicate<ChunkPos> chunkIsFree = chunk -> !claimed.contains(chunk)
            && level.hasChunk(chunk.x, chunk.z);
        var variant = location.lineageVariantOrNull();

        var centerChunk = new ChunkPos(location.centerPos());
        var random = level.getRandom();
        var plan = planFor(location);

        // Resolve dead-end sockets first, so every doorway ends up connected or sealed, never an open hole.
        resolveDeadEnds(level, location, centerChunk, claimed, plan);
        if (frontier.isEmpty()) {
            return false;
        }

        // Shuffle so growth spreads across arms instead of always extending the oldest one.
        List<FrontierSocket> sockets = new ArrayList<>(frontier);
        shuffle(sockets, random);

        for (FrontierSocket socket : sockets) {
            if (!level.hasChunk(socket.chunk().x, socket.chunk().z)) {
                continue;
            }
            // The hive's own strain set, as the router uses; the strain-less lookup grew normal pieces in strain hives.
            var matches = HivePieceMatcher.matchesFromRegistry(socket, registry, chunkIsFree, variant);
            if (matches.isEmpty()) {
                continue;
            }

            boolean royalSocket = isRoyalDoor(socket.doorType());
            boolean cornerCapped = socket.cornerRun() >= MAX_CORNER_RUN;
            boolean straightCapped = socket.straightRun() >= MAX_STRAIGHT_RUN;

            var eligible = new ArrayList<PieceMatch>(matches.size());
            var viable = new ArrayList<PieceMatch>(matches.size());
            for (PieceMatch match : matches) {
                // Royal hallways only attach to a royal socket (only the core has them), which caps them at the four
                // core exits.
                if (!royalSocket && isRoyalHallway(match)) {
                    continue;
                }
                // Corner-run cap: never a corner once this run has already hit the max.
                if (cornerCapped && isCorner(match)) {
                    continue;
                }
                // Straight-run cap: never a straight once this run has hit the max (breaks up long straight arms).
                if (straightCapped && isStraight(match)) {
                    continue;
                }
                // Extent cap: drop any candidate that would place a chunk outside the allowed square.
                if (!withinExtent(match, centerChunk, plan.maxExtentChunks())) {
                    continue;
                }
                eligible.add(match);
                // Look-ahead: prefer pieces whose new doorways don't open straight into a claimed chunk, so hubs don't
                // strand
                // doors and arms don't grow into each other.
                if (!createsDeadEnd(match, socket, claimed, centerChunk, plan.maxExtentChunks())) {
                    viable.add(match);
                }
            }
            if (eligible.isEmpty()) {
                continue;
            }

            // Prefer viable candidates; fall back to all eligible only if every option would strand a door.
            var chosen = selectPiece(viable.isEmpty() ? eligible : viable, location, plan, random);
            boolean placed = HiveStructurePlacer.place(level, location, chosen, socket);
            if (placed) {
                // Claim through HiveLocationClaims so the location set, registry chunk index and BLib territory map
                // stay in sync.
                long currentTick = level.getGameTime();
                for (ChunkPos chunk : chosen.occupiedChunks()) {
                    HiveLocationClaims.claim(level, location, chunk, currentTick);
                }
                return true;
            }
        }
        return false;
    }

    /** A royal-door socket is the only place a royal hallway may attach (and only the core has royal sockets). */
    private static boolean isRoyalDoor(String doorType) {
        return doorType != null && doorType.contains("royal");
    }

    /** True if the candidate's piece is a royal hallway (lives under the hallway_royal directory). */
    private static boolean isRoyalHallway(PieceMatch match) {
        return match.piece().id().getPath().contains("hallway_royal");
    }

    /** True if every chunk the match occupies is within maxExtent (Chebyshev) of the core centre chunk. */
    private static boolean withinExtent(PieceMatch match, ChunkPos centerChunk, int maxExtent) {
        for (ChunkPos chunk : match.occupiedChunks()) {
            if (!withinExtentChunk(chunk, centerChunk, maxExtent)) {
                return false;
            }
        }
        return true;
    }

    /** Single-chunk extent test, shared by the footprint check and dead-end detection. */
    private static boolean withinExtentChunk(ChunkPos chunk, ChunkPos centerChunk, int maxExtent) {
        int dx = Math.abs(chunk.x - centerChunk.x);
        int dz = Math.abs(chunk.z - centerChunk.z);
        return Math.max(dx, dz) <= maxExtent;
    }

    /**
     * Resolves dead-end sockets before growth. A socket facing a free, in-bounds chunk can still grow and is left
     * alone. Otherwise it connects to a matching opening facing straight back (both are consumed), or is walled off
     * with resin.
     */
    private static void resolveDeadEnds(
        ServerLevel level,
        HiveLocation location,
        ChunkPos centerChunk,
        Set<ChunkPos> claimed,
        BuildPlan plan
    ) {
        Set<FrontierSocket> frontier = location.frontierSockets();
        var handled = new HashSet<FrontierSocket>();
        var toRemove = new ArrayList<FrontierSocket>();
        var toCap = new ArrayList<FrontierSocket>();

        for (FrontierSocket socket : new ArrayList<>(frontier)) {
            if (handled.contains(socket)) {
                continue;
            }
            var faced = new ChunkPos(
                socket.chunk().x + socket.facing().getStepX(),
                socket.chunk().z + socket.facing().getStepZ()
            );
            if (!withinExtentChunk(faced, centerChunk, plan.maxExtentChunks())) {
                continue; // faces beyond the hive bound: an outer entrance, leave it open
            }
            if (!claimed.contains(faced)) {
                continue; // faced chunk is free and in-bounds: a live growth point
            }
            if (!level.hasChunk(socket.chunk().x, socket.chunk().z)) {
                continue; // capping writes into the socket's chunk; wait until it is loaded
            }
            // Faced chunk is claimed and in-bounds: a real interior dead end, connect or cap below.

            var aligned = findAlignedSocket(socket, faced, frontier, handled);
            if (aligned != null) {
                // Two openings meet at the same boundary: leave the passage open, consume both sockets.
                handled.add(socket);
                handled.add(aligned);
                toRemove.add(socket);
                toRemove.add(aligned);
            } else {
                handled.add(socket);
                toCap.add(socket);
            }
        }

        for (FrontierSocket socket : toRemove) {
            frontier.remove(socket);
        }
        for (FrontierSocket socket : toCap) {
            capDoorway(level, location, socket);
            frontier.remove(socket);
        }
    }

    /** An open socket in {@code faced} that opens straight back at {@code socket} with the same door type, or null. */
    private static FrontierSocket findAlignedSocket(
        FrontierSocket socket,
        ChunkPos faced,
        Set<FrontierSocket> frontier,
        Set<FrontierSocket> handled
    ) {
        Direction back = socket.facing().getOpposite();
        for (FrontierSocket other : frontier) {
            if (other.equals(socket) || handled.contains(other)) {
                continue;
            }
            if (other.chunk().equals(faced) && other.facing() == back && other.doorType().equals(socket.doorType())) {
                return other;
            }
        }
        return null;
    }

    /**
     * The ribbed resin of the hive's own strain, so capped dead ends match the hive. Note the word order: the strain
     * blocks are {@code RIBBED_NETHER_RESIN}, not {@code NETHER_RIBBED_RESIN}.
     */
    static net.minecraft.world.level.block.Block strainRibbedResin(HiveLocation location) {
        var variant = location.lineageVariantOrNull();

        if (variant == null) {
            return AlienResinBlocks.RIBBED_RESIN.get();
        }

        var type = com.alien.common.data.AlienVariantTypes.getFor(variant);

        if (type == com.alien.common.data.AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.RIBBED_ABERRANT_RESIN.get();
        }
        if (type == com.alien.common.data.AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.RIBBED_NETHER_RESIN.get();
        }
        if (type == com.alien.common.data.AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.RIBBED_IRRADIATED_RESIN.get();
        }

        return AlienResinBlocks.RIBBED_RESIN.get();
    }

    /**
     * Walls off a doorway that can't connect by filling the air in its DOOR_SIZE opening with the hive's ribbed resin.
     * The surrounding wall is already solid, so this only patches the opening.
     */
    private static void capDoorway(ServerLevel level, HiveLocation location, FrontierSocket socket) {
        // Fill only the door opening's air; the wall around it and open terrain-blend cells are left alone.
        var resin = strainRibbedResin(location).defaultBlockState();
        var chunk = socket.chunk();
        var facing = socket.facing();
        int floorY = location.hiveFloorY();
        int start = (16 - DOOR_SIZE) / 2; // centre the DOOR_SIZE-wide opening on the 16-wide edge
        var pos = new BlockPos.MutableBlockPos();

        if (facing == Direction.NORTH || facing == Direction.SOUTH) {
            int z = (facing == Direction.NORTH) ? chunk.getMinBlockZ() : chunk.getMaxBlockZ();
            int x0 = chunk.getMinBlockX() + start;
            for (int x = x0; x < x0 + DOOR_SIZE; x++) {
                for (int y = floorY; y < floorY + DOOR_SIZE; y++) {
                    pos.set(x, y, z);
                    if (level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, resin, BULK_HIVE_BLOCK_FLAGS);
                        location.sealedDoorCells().add(pos.asLong()); // upkeep keeps it as wall
                    }
                }
            }
        } else {
            int x = (facing == Direction.WEST) ? chunk.getMinBlockX() : chunk.getMaxBlockX();
            int z0 = chunk.getMinBlockZ() + start;
            for (int z = z0; z < z0 + DOOR_SIZE; z++) {
                for (int y = floorY; y < floorY + DOOR_SIZE; y++) {
                    pos.set(x, y, z);
                    if (level.getBlockState(pos).isAir()) {
                        level.setBlock(pos, resin, BULK_HIVE_BLOCK_FLAGS);
                        location.sealedDoorCells().add(pos.asLong()); // upkeep keeps it as wall
                    }
                }
            }
        }
    }

    /**
     * Weighted-random choice among candidates. Placements are grouped by piece first, so a piece's odds depend only on
     * its type weight, not on how many rotations fit (a symmetric hub would otherwise dominate).
     */
    private static PieceMatch weightedPick(List<PieceMatch> matches, RandomSource random) {
        // Group placements by piece id.
        var byPiece = new LinkedHashMap<String, List<PieceMatch>>();
        for (PieceMatch match : matches) {
            byPiece.computeIfAbsent(match.piece().id().toString(), k -> new ArrayList<>()).add(match);
        }
        var groups = new ArrayList<>(byPiece.values());

        // Pick a piece weighted by its type weight (one weight per distinct piece).
        int total = 0;
        for (var group : groups) {
            total += weightFor(group.get(0));
        }
        List<PieceMatch> chosenGroup;
        if (total <= 0) {
            chosenGroup = groups.get(random.nextInt(groups.size()));
        } else {
            int roll = random.nextInt(total);
            chosenGroup = groups.get(groups.size() - 1); // fallback (unreachable in practice)
            for (var group : groups) {
                roll -= weightFor(group.get(0));
                if (roll < 0) {
                    chosenGroup = group;
                    break;
                }
            }
        }

        // Pick a random placement (rotation/origin) within the chosen piece.
        return chosenGroup.get(random.nextInt(chosenGroup.size()));
    }

    /**
     * Chooses what to build at a socket. Room floors (junctions, a host and a raid chamber) come first; otherwise a
     * general socket places a still-needed chamber with probability chamberChance and a corridor otherwise, and a
     * special socket (jelly / scourge) only fits its chamber.
     */
    private static PieceMatch selectPiece(List<PieceMatch> eligible, HiveLocation location, BuildPlan plan, RandomSource random) {
        // Spacing: rooms keep roomSpacing chunks from every other room so they spread across the footprint.
        var pool = new ArrayList<PieceMatch>(eligible.size());
        for (PieceMatch match : eligible) {
            // Hubs also space off royal hallways (a hub against a royal entrance tangles the doorways).
            if (
                isRoom(match) && !spacedFromPieces(
                    location,
                    match,
                    plan.roomSpacing(),
                    id -> id.contains("hub") || (id.contains("chamber") && !id.contains("queen_chamber"))
                )
            ) {
                continue;
            }
            if (isHub(match) && !spacedFromPieces(location, match, plan.roomSpacing(), id -> id.contains("hallway_royal"))) {
                continue;
            }
            pool.add(match);
        }

        // Floor 1: a spread-out minimum of hub junctions.
        if (countHubPlacements(location) < plan.minJunctions()) {
            var hubs = pool.stream().filter(m -> isHub(m)).toList();
            if (!hubs.isEmpty()) {
                return weightedPick(hubs, random);
            }
        }
        // Floor 2: at least one host chamber.
        if (countChamberPlacements(location, "chamber_host", 4) < plan.minHost()) {
            var hosts = pool.stream().filter(m -> m.piece().id().getPath().contains("chamber_host")).toList();
            if (!hosts.isEmpty()) {
                return weightedPick(hosts, random);
            }
        }
        // Floor 3: at least one raid chamber (a hive needs one to unlock raids).
        if (countChamberPlacements(location, "chamber_raid", 4) < plan.minRaid()) {
            var raids = pool.stream().filter(m -> m.piece().id().getPath().contains("chamber_raid")).toList();
            if (!raids.isEmpty()) {
                return weightedPick(raids, random);
            }
        }

        // Otherwise: corridor / chamber split, chambers gated by their caps.
        var corridors = new ArrayList<PieceMatch>();
        var chambers = new ArrayList<PieceMatch>();
        for (PieceMatch match : pool) {
            if (isChamber(match)) {
                if (chamberNeeded(location, match, plan)) {
                    chambers.add(match);
                }
            } else {
                corridors.add(match);
            }
        }

        boolean haveChamber = !chambers.isEmpty();
        boolean haveCorridor = !corridors.isEmpty();
        if (haveChamber && haveCorridor) {
            return random.nextFloat() < plan.chamberChance()
                ? weightedPick(chambers, random)
                : weightedPick(corridors, random);
        }
        if (haveChamber) {
            return weightedPick(chambers, random);
        }
        if (haveCorridor) {
            return weightedPick(corridors, random);
        }
        return weightedPick(pool.isEmpty() ? eligible : pool, random); // safety net, shouldn't happen
    }

    /** True if the candidate is a chamber (room) rather than a corridor piece. */
    private static boolean isChamber(PieceMatch match) {
        return match.piece().id().getPath().contains("chamber");
    }

    /** True if the candidate is a corner corridor piece (for the corner-run cap). */
    private static boolean isCorner(PieceMatch match) {
        return match.piece().id().getPath().contains("corner");
    }

    /** True if the candidate is a straight corridor piece (for the straight-run cap). */
    private static boolean isStraight(PieceMatch match) {
        return match.piece().id().getPath().contains("straight");
    }

    /** True if the candidate is a hub: a 2x2 junction room. */
    private static boolean isHub(PieceMatch match) {
        return match.piece().id().getPath().contains("hub");
    }

    /** Number of hub placements in the hive (hub chunks / 4, since hubs are 2x2). */
    private static int countHubPlacements(HiveLocation location) {
        return countChamberPlacements(location, "hub", 4);
    }

    /** True if the candidate is a room (a hub or any chamber) - the pieces that space off one another. */
    private static boolean isRoom(PieceMatch match) {
        return isHub(match) || isChamber(match);
    }

    /**
     * True if every chunk of the match is at least {@code spacing} chunks (Chebyshev) from every existing chunk whose
     * piece id passes {@code isBlocker}. Spaces rooms off other rooms, and hubs off royal hallways.
     */
    private static boolean spacedFromPieces(
        HiveLocation location,
        PieceMatch match,
        int spacing,
        java.util.function.Predicate<String> isBlocker
    ) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (!isBlocker.test(entry.getValue())) {
                continue;
            }
            ChunkPos other = entry.getKey();
            for (ChunkPos c : match.occupiedChunks()) {
                if (Math.max(Math.abs(c.x - other.x), Math.abs(c.z - other.z)) < spacing) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Look-ahead: true if placing {@code match} off {@code socket} would open a doorway straight into a claimed
     * in-bounds chunk. Out-of-bounds doorways are entrances and free ones are live, so neither counts.
     */
    private static boolean createsDeadEnd(
        PieceMatch match,
        FrontierSocket socket,
        java.util.Set<ChunkPos> claimed,
        ChunkPos centerChunk,
        int maxExtent
    ) {
        int connectedCellX = socket.chunk().x + socket.facing().getStepX() - match.originChunk().x;
        int connectedCellZ = socket.chunk().z + socket.facing().getStepZ() - match.originChunk().z;
        for (FrontierSocket ns : match.openFrontierSockets(connectedCellX, connectedCellZ, socket.facing().getOpposite(), 0, 0)) {
            var faced = new ChunkPos(ns.chunk().x + ns.facing().getStepX(), ns.chunk().z + ns.facing().getStepZ());
            if (withinExtentChunk(faced, centerChunk, maxExtent) && claimed.contains(faced)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True if this chamber may still be placed under the build plan. Egg / host / jelly-vault / raid are capped; other
     * chambers (jelly-royal, scourge) are limited only by their special doors.
     */
    private static boolean chamberNeeded(HiveLocation location, PieceMatch match, BuildPlan plan) {
        String path = match.piece().id().getPath();
        int footprint = Math.max(1, match.piece().footprintChunksX() * match.piece().footprintChunksZ());
        if (path.contains("chamber_egg")) {
            return countChamberPlacements(location, "chamber_egg", footprint) < plan.targetEgg();
        }
        if (path.contains("chamber_host")) {
            return countChamberPlacements(location, "chamber_host", footprint) < plan.targetHost();
        }
        if (path.contains("chamber_jelly_vault")) {
            return countChamberPlacements(location, "chamber_jelly_vault", footprint) < plan.targetJellyVault();
        }
        if (path.contains("chamber_raid")) {
            return countChamberPlacements(location, "chamber_raid", footprint) < plan.targetRaid();
        }
        return true;
    }

    /** Counts placed chambers of a type from the recorded piece ids (matching chunks / footprint = placements). */
    private static int countChamberPlacements(HiveLocation location, String idSubstring, int footprintChunks) {
        int chunks = 0;
        for (String pieceId : location.structurePieceByChunk().values()) {
            if (pieceId.contains(idSubstring)) {
                chunks++;
            }
        }
        return chunks / footprintChunks;
    }

    /** Selection weight for a candidate, by piece type parsed from its id path. */
    private static int weightFor(PieceMatch match) {
        String path = match.piece().id().getPath();
        if (path.contains("chamber")) {
            return WEIGHT_CHAMBER;
        }
        if (path.contains("royal")) {
            return WEIGHT_ROYAL;
        }
        if (path.contains("corner")) {
            return WEIGHT_CORNER;
        }
        if (path.contains("straight")) {
            return WEIGHT_STRAIGHT;
        }
        if (path.contains("tee")) {
            return WEIGHT_TEE;
        }
        if (path.contains("cross")) {
            return WEIGHT_CROSS;
        }
        if (path.contains("hub")) {
            return WEIGHT_HUB;
        }
        return WEIGHT_DEFAULT;
    }

    /** In-place Fisher-Yates shuffle using the level RandomSource (Collections.shuffle needs a java.util.Random). */
    private static <T> void shuffle(List<T> list, RandomSource random) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            T tmp = list.get(i);
            list.set(i, list.get(j));
            list.set(j, tmp);
        }
    }
}
