package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.hive.growth.BiomassIncome;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.block.AlienBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.JigsawReplacementProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Goal-based hive builder. When {@link #ENABLED} (the default) it replaces the greedy {@link HiveStructurePlanner}: it
 * rolls the hive's {@link HiveBlueprint} and routes corridors from the network toward each room goal, dropping the room
 * when a route arrives. One piece per call, so growth stays gradual. Toggled with the router debug command.
 */
public final class HiveRouter {

    /**
     * Update flags for bulk hive placement: clients only, no neighbour updates, as vanilla structure generation uses.
     * Neighbour updates made every disturbed block schedule a tick and flooded the scheduled-tick queue. Trade-off:
     * fluids and sand don't flow into fresh carves. Interactive single placements (vats, spawners, harvest capture)
     * keep flag 3.
     */
    private static final int BULK_HIVE_BLOCK_FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS;

    /** Runtime toggle. Off = greedy planner; on = this router. */
    public static volatile boolean ENABLED = true;

    /**
     * Resin cost multiplier: a piece's resin debt is this times the hive's current per-chunk claim cost times its
     * footprint chunks, fixed at commission. Riding on claim cost makes it scale with hive size.
     */
    public static final double RESIN_COST_FACTOR = 1.5;

    public static final int BASE_EXTENT = 9; // base footprint radius (19x19)

    public static final int EMPRESS_EXTENT = 11; // empress-influenced footprint radius (23x23)

    private static final int GOAL_REACH = 1; // drop the room when a socket points within this many chunks of a goal

    private static final int RELOCATE_RADIUS = 4; // if a goal's spot is taken/boxed, look this far for a free chunk

    private static final int DOOR_SIZE = 8; // hive doors are a fixed 8x8 opening centred on the wall

    private static final int STITCH_RADIUS = 8; // leftover open doors this close try to connect before sealing

    private static final int HUB_BRIDGE_GAP = 3; // stitches longer than this many chunks may bridge with a hub

    private static final int STITCH_BUDGET = 300; // hard cap on stitch-phase ticks per hive (runaway backstop)

    private static final int VIA_MIN_ROUTE = 5; // routes to goals farther than this arc through a waypoint

    private static final int VIA_OFFSET_MAX = 3; // how far sideways (2..this) a route's waypoint swings

    /** Hives that have entered the stitching phase (all rooms/exits routed), for one-time phase logging. */
    private static final java.util.Map<HiveLocation, Boolean> STITCHING = java.util.Collections.synchronizedMap(
        new java.util.WeakHashMap<>()
    );

    /**
     * Hives under empress influence: larger footprint, expanded blueprint. Wired by the empress system via
     * {@link #setEmpressInfluence}; memory-only, so that system must re-assert influence on world load.
     */
    private static final Set<HiveLocation> EMPRESS_INFLUENCED =
        java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()));

    /** The footprint radius for the hive currently being routed (set at the top of {@link #route}). */
    private static int activeExtent = BASE_EXTENT;

    /** Stitch-phase tick counter per hive - past STITCH_BUDGET the hive seals and finishes (runaway backstop). */
    private static final java.util.Map<HiveLocation, Integer> STITCH_TICKS = java.util.Collections.synchronizedMap(
        new java.util.WeakHashMap<>()
    );

    /** Finished hives (nothing left to build/stitch) so their tick is a no-op instead of a full re-scan. */
    private static final java.util.Map<HiveLocation, Boolean> DONE = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private HiveRouter() {}

    /** Whether this hive is currently under empress influence (also raises the member cap in the economy). */
    public static boolean isEmpressInfluenced(HiveLocation location) {
        return EMPRESS_INFLUENCED.contains(location);
    }

    /**
     * Call when a hive gains or loses empress influence. Gaining it expands the footprint to EMPRESS_EXTENT, adds the
     * empress blueprint rooms and resumes construction on a finished hive. Memory-only: the caller re-asserts it on
     * load.
     */
    public static void setEmpressInfluence(HiveLocation location, boolean influenced) {
        boolean changed = influenced ? EMPRESS_INFLUENCED.add(location) : EMPRESS_INFLUENCED.remove(location);
        if (changed && influenced) {
            DONE.remove(location);
            STITCHING.remove(location);
            STITCH_TICKS.remove(location);
            Alien.LOGGER.info(
                "Hive at {}: empress influence gained - expanding to 23x23 and resuming construction.",
                location.centerPos()
            );
        }
    }

    /**
     * Advances the hive one piece toward its next unbuilt blueprint goal. Returns true if something was placed.
     * <p>
     * The router's own block edits (hub doorways, hallway re-stamps, 2x1 splits) run under breach suppression, as the
     * placer's do. Unsuppressed, each opening was recorded as damage and a repair crew walled it back up, leaving the
     * corridor a dead end.
     */
    public static boolean route(MinecraftServer server, ServerLevel level, HiveLocation location) {
        return HiveBuildSuppression.without(() -> routeSuppressed(server, level, location));
    }

    private static boolean routeSuppressed(MinecraftServer server, ServerLevel level, HiveLocation location) {
        // A piece mid-carve blocks all routing: its socket is consumed and its doorways aren't registered until it
        // finishes. Every placement path here is reachable only through route(), so this one gate covers them all.
        if (location.hasActiveCarveSite()) {
            return false;
        }
        if (Boolean.TRUE.equals(DONE.get(location))) {
            return false; // this hive finished building and stitching - don't re-scan every cycle
        }
        var frontier = location.frontierSockets();
        if (frontier.isEmpty()) {
            return false;
        }
        var registry = HivePieceRegistry.get(server);
        var center = new ChunkPos(location.centerPos());
        long currentTick = level.getGameTime();
        var random = level.getRandom();

        activeExtent = EMPRESS_INFLUENCED.contains(location) ? EMPRESS_EXTENT : BASE_EXTENT;
        var blueprint = HiveBlueprintGenerator.generate(center, BASE_EXTENT, center.toLong());
        if (activeExtent > BASE_EXTENT) {
            // Empress tier: same base plan, plus extra rooms and new rim exits out in the expanded band.
            blueprint = HiveBlueprintGenerator.expand(blueprint, center, BASE_EXTENT, EMPRESS_EXTENT, center.toLong());
        }

        // Repair for older foundings that recorded the queen chamber's outer cells without a piece id, so corridors can
        // never carve into the queen's chamber.
        for (var roleEntry : location.structureRoleByChunk().entrySet()) {
            var role = roleEntry.getValue();
            if (
                (role == HiveStructureRole.QUEEN_CHAMBER_CENTER || role == HiveStructureRole.QUEEN_CHAMBER_PART)
                    && !location.structurePieceByChunk().containsKey(roleEntry.getKey())
            ) {
                location.structurePieceByChunk()
                    .put(
                        roleEntry.getKey(),
                        HivePieceCatalog.queenChamber(location.lineageVariantOrNull()).toString()
                    );
            }
        }

        // Join open doors that have grown to meet head-on, so routes link into loops rather than lone lines.
        connectAlignedSockets(location, center);

        // Where a corridor head hits the side of a hallway, upgrade it in place (straight/corner -> tee, tee -> cross).
        mergeIntoHallways(level, registry, location, center);

        // Royal priority: an open royal doorway is tried first every cycle. Soft: if it can't fit this cycle, ordinary
        // growth continues and the socket is retried next cycle, so one blocked door never freezes the hive.
        if (placeRoyalHallways(level, registry, location, random, currentTick)) {
            return true;
        }

        // Special doors (scourge / jelly) attach their mandatory companion chamber directly, not as routed goals.
        if (attachSpecialRooms(level, registry, location, center, currentTick)) {
            return true;
        }

        // Reserve the space around every unbuilt room goal so routing can't scribble corridors over it.
        var reserved = new HashSet<ChunkPos>();
        var pending = new ArrayList<HiveBlueprint.Goal>();
        var goalRank = new java.util.HashMap<String, Integer>();
        for (var goal : blueprint.goals()) {
            // Rank-based completion: the Nth goal of a type is built only once N rooms of that type exist, so one
            // relocated room can't satisfy two neighbouring goals.
            int rank = goalRank.merge(goal.roomType(), 1, Integer::sum) - 1;
            // Raid rule 1: at most one raid chamber, two under an empress, however many goals the blueprint carries.
            if (
                goal.roomType().contains("chamber_raid")
                    && countRoomsOfType(location, "chamber_raid") >= raidChamberCap(location)
            ) {
                continue;
            }
            if (countRoomsOfType(location, goal.roomType()) > rank) {
                continue;
            }
            pending.add(goal);
            // Right-sized reserves: 1x1 rooms (egg, jelly) reserve only their chunk; 2x2 rooms keep the 3x3 margin.
            boolean big = goal.roomType().contains("chamber_host")
                || goal.roomType().contains("chamber_raid") || goal.roomType().contains("hub");
            int r = big ? 1 : 0;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    reserved.add(new ChunkPos(goal.chunk().x + dx, goal.chunk().z + dz));
                }
            }
        }
        // Harvest chambers exist only while captured spawners are pending: one, plus another once every existing
        // chamber's four slots are full.
        if (!location.pendingHarvestSpawners().isEmpty()) {
            int builtHarvest = countRoomsOfType(location, "chamber_harvest");
            int wantedHarvest = HarvestChamberTask.isCapacityFull(location)
                ? builtHarvest + 1
                : Math.max(1, builtHarvest);
            if (wantedHarvest > builtHarvest) {
                var harvestTarget = harvestGoalChunk(location, center);
                if (harvestTarget != null) {
                    pending.add(new HiveBlueprint.Goal("chamber_harvest", harvestTarget));
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            reserved.add(new ChunkPos(harvestTarget.x + dx, harvestTarget.z + dz));
                        }
                    }
                }
            }
        }

        // Mandatory rooms route first, onto pristine ground: priority class, then distance.
        pending.sort(
            java.util.Comparator
                .comparingInt((HiveBlueprint.Goal g) -> goalPriority(location, g.roomType()))
                .thenComparingInt(g -> cheby(g.chunk(), center))
        );

        // Also reserve the chunk each unattached special door faces, so corridors can't steal a mandatory room's spot.
        for (FrontierSocket socket : frontier) {
            if (isSpecialDoor(socket.doorType())) {
                reserved.add(growthChunk(socket));
            }
        }

        // Try each target nearest-first: drop its room if a socket is beside it, else advance one piece that makes real
        // progress. A blocked target is skipped rather than ground against.
        for (var goal : pending) {
            boolean bigRoom = goal.roomType().contains("chamber_host")
                || goal.roomType().contains("chamber_raid") || goal.roomType().contains("hub");
            var eff = effectiveTarget(location, goal.chunk(), center, bigRoom ? RELOCATE_RADIUS + 2 : RELOCATE_RADIUS);
            if (eff == null) {
                continue; // boxed in - skip
            }
            // The room may use its own reserved 3x3, but never another unbuilt goal's.
            var othersReserved = new HashSet<>(reserved);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    othersReserved.remove(new ChunkPos(goal.chunk().x + dx, goal.chunk().z + dz));
                }
            }
            if (tryDropRoom(level, registry, location, goal.roomType(), eff, center, othersReserved, currentTick)) {
                return true;
            }
            // A rim-refused room (raid chambers must sit a ring inside the border) retries one ring further in, but
            // only for types with a rim margin and only until the target reaches the core.
            if (rimMarginFor(goal.roomType()) > 0) {
                var pulledIn = eff;

                for (int step = 0; step < RIM_RETRY_STEPS; step++) {
                    pulledIn = stepTowardCenter(pulledIn, center);

                    if (pulledIn == null) {
                        break; // reached the core - nowhere further in to try
                    }

                    if (
                        tryDropRoom(
                            level,
                            registry,
                            location,
                            goal.roomType(),
                            pulledIn,
                            center,
                            othersReserved,
                            currentTick
                        )
                    ) {
                        return true;
                    }
                }
            }
            // Long routes arc through a seeded sideways waypoint first, so corridors curve instead of running straight.
            var via = viaPoint(goal.chunk(), center, reserved);
            if (via != null && !location.structurePieceByChunk().containsKey(via)) {
                if (advanceToward(level, registry, location, via, center, reserved, currentTick, random)) {
                    return true;
                }
            }
            if (advanceToward(level, registry, location, eff, center, reserved, currentTick, random)) {
                return true;
            }
        }
        // Exits are guaranteed openings, one per side: a rim hallway without an outward door gets one carved; a room in
        // the way slides the exit along the rim; otherwise route to it.
        for (var exit : blueprint.exits()) {
            var side = exitSide(exit, center);
            if (side == null) {
                continue; // not on the current rim (e.g. an old 19x19 exit after empress expansion) - already open
            }
            var resolved = resolveExit(location, exit, side, center);
            if (resolved == null) {
                continue; // whole stretch of rim blocked by rooms - nothing workable near this exit
            }
            if (!isChunkLoaded(level, resolved)) {
                continue; // this rim exit waits until its chunk is loaded (see isChunkLoaded)
            }
            String pieceId = location.structurePieceByChunk().get(resolved);
            if (pieceId == null) {
                if (advanceToward(level, registry, location, resolved, center, reserved, currentTick, random)) {
                    return true;
                }
                continue;
            }
            var faces = openDoorFaces(level, location, resolved);
            if (!faces.isEmpty() && !faces.contains(side) && faces.size() < 4) {
                var desired = EnumSet.copyOf(faces);
                desired.add(side);
                if (restampHallway(level, registry, location, resolved, desired)) {
                    Alien.LOGGER.info("Hive {}: carved {} exit opening at {}.", center, side, resolved);
                    return true;
                }
            }
        }

        // Stitch pass: leftover open interior doors route toward their nearest open neighbour before anything is
        // sealed. The join and merge passes fuse them on arrival.
        if (STITCHING.putIfAbsent(location, Boolean.TRUE) == null) {
            Alien.LOGGER.info("Hive {}: building complete - now stitching leftover doorways together.", center);
        }
        int stitchTicks = STITCH_TICKS.merge(location, 1, Integer::sum);
        if (stitchTicks > STITCH_BUDGET) {
            int sealedNow = finalizeHive(level, registry, location, center, currentTick);
            // finalizeHive stops at the first piece it commissions; the pass resumes when that is built.
            if (location.hasActiveCarveSite()) {
                return true;
            }
            if (hasWaitingInteriorSockets(level, location, center)) {
                return sealedNow > 0; // the rest waits for its chunks; finish later
            }
            Alien.LOGGER.warn(
                "Hive {}: stitch budget exhausted - sealed {} remaining doorways and finished. Rooms: {}.",
                center,
                sealedNow,
                roomSummary(location)
            );
            warnMissingRooms(location, blueprint, center);
            DONE.put(location, Boolean.TRUE);
            return sealedNow > 0;
        }
        // Bridge junctions fill the under-quota hub type first.
        int fourWayGoals = 0;
        for (var g : blueprint.goals()) {
            if (g.roomType().contains("hub_2x2_4way")) {
                fourWayGoals++;
            }
        }
        String bridgeHubType =
            countRoomsOfType(location, "hub_2x2_4way") < fourWayGoals ? "hub_2x2_4way" : "hub";

        var interior = new ArrayList<FrontierSocket>();
        for (FrontierSocket socket : frontier) {
            // A doorway whose chunks aren't loaded neither stitches nor is stitched to; it waits.
            if (cheby(growthChunk(socket), center) <= activeExtent && isSocketLoaded(level, socket)) {
                interior.add(socket);
            }
        }
        for (FrontierSocket socket : interior) {
            var partner = nearestStitchPartner(interior, socket);
            if (partner == null) {
                // No open door to pair with: target the nearest hallway chunk, which the side-merge upgrades on
                // contact.
                var hall = nearestHallwayChunk(location, socket);
                if (
                    hall != null
                        && advanceToward(level, registry, location, hall, center, reserved, currentTick, random, socket, true)
                ) {
                    return true;
                }
                continue;
            }
            var g1 = growthChunk(socket);
            var g2 = growthChunk(partner);
            var mid = new ChunkPos((g1.x + g2.x) / 2, (g1.z + g2.z) / 2);
            // A stitch longer than HUB_BRIDGE_GAP chunks may bridge with a hub at the midpoint.
            if (
                cheby(g1, g2) > HUB_BRIDGE_GAP
                    && tryDropRoom(level, registry, location, bridgeHubType, mid, center, reserved, currentTick)
            ) {
                return true;
            }
            if (advanceToward(level, registry, location, mid, center, reserved, currentTick, random, socket, true)) {
                return true;
            }
        }

        // Nothing can progress: seal leftover interior doors, keep the rim entrances, and mark the hive done.
        int sealed = finalizeHive(level, registry, location, center, currentTick);
        // finalizeHive stops at the first piece it commissions; the pass resumes when that is built.
        if (location.hasActiveCarveSite()) {
            return true;
        }
        if (hasWaitingInteriorSockets(level, location, center)) {
            return sealed > 0; // doorways in unloaded chunks are still waiting; finish once they are done
        }
        Alien.LOGGER.info(
            "Hive {}: stitching complete - {} unconnectable doorways sealed. Hive finished. Rooms: {}.",
            center,
            sealed,
            roomSummary(location)
        );
        warnMissingRooms(location, blueprint, center);
        DONE.put(location, Boolean.TRUE);
        return sealed > 0;
    }

    /**
     * A deterministic sideways waypoint for a long route: near the midpoint, offset 2..VIA_OFFSET_MAX chunks
     * perpendicular to the dominant axis (seeded per goal). Null for short routes, out-of-bounds swings or reserved
     * ground.
     */
    private static ChunkPos viaPoint(ChunkPos goal, ChunkPos center, Set<ChunkPos> reserved) {
        int dx = goal.x - center.x;
        int dz = goal.z - center.z;
        if (Math.max(Math.abs(dx), Math.abs(dz)) <= VIA_MIN_ROUTE) {
            return null; // short route - straight is fine
        }
        var rnd = net.minecraft.util.RandomSource.create(center.toLong() ^ (31L * goal.toLong()) ^ 0x9E3779B97F4A7C15L);
        int off = (2 + rnd.nextInt(VIA_OFFSET_MAX - 1)) * (rnd.nextBoolean() ? 1 : -1);
        int midX = center.x + dx / 2;
        int midZ = center.z + dz / 2;
        // Offset perpendicular to the dominant travel axis.
        var via = (Math.abs(dx) >= Math.abs(dz))
            ? new ChunkPos(midX, midZ + off)
            : new ChunkPos(midX + off, midZ);
        if (Math.max(Math.abs(via.x - center.x), Math.abs(via.z - center.z)) > activeExtent || reserved.contains(via)) {
            return null; // swing would leave the footprint or sit in a room's reserved ground - go direct instead
        }
        return via;
    }

    /** Human-readable inventory of the hive's placed rooms, e.g. "5 egg chambers, 2 host chambers, 1 raid chamber". */
    private static String roomSummary(HiveLocation location) {
        int egg = 0;
        int host = 0;
        int raid = 0;
        int jellyVault = 0;
        int jellyRoyal = 0;
        int scourge = 0;
        int hub4 = 0;
        int hub3 = 0;
        for (String id : location.structurePieceByChunk().values()) {
            if (id.contains("chamber_egg")) {
                egg++;
            } else if (id.contains("chamber_host")) {
                host++;
            } else if (id.contains("chamber_raid")) {
                raid++;
            } else if (id.contains("chamber_jelly_vault")) {
                jellyVault++;
            } else if (id.contains("chamber_jelly_royal")) {
                jellyRoyal++;
            } else if (id.contains("chamber_scourge")) {
                scourge++;
            } else if (id.contains("hub_2x2_4way")) {
                hub4++;
            } else if (id.contains("hub_2x2_3way")) {
                hub3++;
            }
        }
        var parts = new ArrayList<String>();
        addCount(parts, egg, "egg chamber"); // 1x1: chunks = placements
        addCount(parts, host / 4, "host chamber"); // 2x2: four chunks per placement
        addCount(parts, raid / 4, "raid chamber");
        addCount(parts, jellyVault, "jelly vault");
        addCount(parts, jellyRoyal, "royal jelly chamber");
        addCount(parts, scourge, "scourge chamber");
        addCount(parts, hub4 / 4, "four-way hub");
        addCount(parts, hub3 / 4, "three-way hub");
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    private static void addCount(java.util.List<String> parts, int count, String name) {
        if (count > 0) {
            parts.add(count + " " + name + (count == 1 ? "" : "s"));
        }
    }

    /** The nearest non-royal hallway chunk within STITCH_RADIUS of this door (excluding its own piece), or null. */
    private static ChunkPos nearestHallwayChunk(HiveLocation location, FrontierSocket socket) {
        var from = growthChunk(socket);
        ChunkPos best = null;
        int bestD = Integer.MAX_VALUE;
        for (var entry : location.structurePieceByChunk().entrySet()) {
            String id = entry.getValue();
            if (!id.contains("hallway") || id.contains("hallway_royal")) {
                continue; // 2x1s are fine targets now - the side-merge splits them into a junction + straight
            }
            ChunkPos chunk = entry.getKey();
            if (cheby(chunk, socket.chunk()) <= 1) {
                continue; // its own piece / immediate neighbour - not a stitch, a micro-loop
            }
            // Forward half-space only (see nearestStitchPartner) - behind the door is its own arm.
            if (socket.facing().getStepX() * (chunk.x - from.x) + socket.facing().getStepZ() * (chunk.z - from.z) < 0) {
                continue;
            }
            int d = cheby(from, chunk);
            if (d <= STITCH_RADIUS && d < bestD) {
                bestD = d;
                best = chunk;
            }
        }
        return best;
    }

    /** The nearest OTHER open interior door within STITCH_RADIUS (by growth-chunk distance), or null. */
    private static FrontierSocket nearestStitchPartner(java.util.List<FrontierSocket> interior, FrontierSocket socket) {
        var from = growthChunk(socket);
        FrontierSocket best = null;
        int bestD = Integer.MAX_VALUE;
        var facing = socket.facing();
        for (FrontierSocket other : interior) {
            if (other.equals(socket) || cheby(other.chunk(), socket.chunk()) <= 1) {
                continue; // not itself, and not a sibling door of the same/adjacent piece (a micro-loop, not a stitch)
            }
            var og = growthChunk(other);
            // Forward half-space only: behind the door is its own arm, and a route there can't make progress.
            if (facing.getStepX() * (og.x - from.x) + facing.getStepZ() * (og.z - from.z) < 0) {
                continue;
            }
            int d = cheby(from, og);
            if (d <= STITCH_RADIUS && d < bestD) {
                bestD = d;
                best = other;
            }
        }
        return best;
    }

    /** Step 1: if a socket already points within GOAL_REACH of the target, place the goal's room there. */
    private static boolean tryDropRoom(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        String roomType,
        ChunkPos goalChunk,
        ChunkPos center,
        Set<ChunkPos> forbidden,
        long currentTick
    ) {
        // Build checks test structure occupancy, never claims: claimed-but-empty ground is buildable.
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);
        for (FrontierSocket socket : new ArrayList<>(location.frontierSockets())) {
            if (cheby(growthChunk(socket), goalChunk) > GOAL_REACH) {
                continue;
            }
            for (PieceMatch match : HivePieceMatcher.matchesFromRegistry(socket, registry, chunkIsFree, location.lineageVariantOrNull())) {
                if (
                    matchesType(match, roomType) && withinExtent(match, center, rimMarginFor(roomType))
                        && !occupiesReserved(match, forbidden)
                        && !(roomType.contains("chamber_raid") && tooCloseToRaidChamber(location, match))
                        && place(level, location, match, socket, currentTick)
                ) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Step 2: one corridor piece toward the target - only if it truly progresses; false = blocked, caller skips. */
    private static boolean advanceToward(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos goalChunk,
        ChunkPos center,
        Set<ChunkPos> reserved,
        long currentTick,
        net.minecraft.util.RandomSource random
    ) {
        return advanceToward(level, registry, location, goalChunk, center, reserved, currentTick, random, null, false);
    }

    /**
     * As above; {@code only} restricts growth to that one socket and {@code plainOnly} to 1x1 straights/corners.
     * Together they make stitching convergent: every stitch reduces the open-door count, so the phase terminates.
     */
    private static boolean advanceToward(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos goalChunk,
        ChunkPos center,
        Set<ChunkPos> reserved,
        long currentTick,
        net.minecraft.util.RandomSource random,
        FrontierSocket only,
        boolean plainOnly
    ) {
        // Build checks test structure occupancy, never claims: claimed-but-empty ground is buildable.
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);
        var frontier = location.frontierSockets();

        // How close we already get; a placement must beat it or open a doorway that will. When stitching, measured from
        // that one socket so an unrelated nearer door can't veto the stitch.
        int currentReach = Integer.MAX_VALUE;
        if (only != null) {
            currentReach = cheby(growthChunk(only), goalChunk);
        } else {
            for (FrontierSocket socket : frontier) {
                currentReach = Math.min(currentReach, cheby(growthChunk(socket), goalChunk));
            }
        }

        int bestScore = Integer.MAX_VALUE;
        PieceMatch bestMatch = null;
        FrontierSocket bestSocket = null;
        var candidates = (only != null) ? java.util.List.of(only) : new ArrayList<>(frontier);
        for (FrontierSocket socket : candidates) {
            for (PieceMatch match : HivePieceMatcher.matchesFromRegistry(socket, registry, chunkIsFree, location.lineageVariantOrNull())) {
                if (!withinExtent(match, center) || !isCorridor(match) || occupiesReserved(match, reserved)) {
                    continue;
                }
                if (plainOnly && !isPlainCorridor(match)) {
                    continue;
                }
                // Junction spacing: a routed tee/cross may not sit next to another; collision merges are exempt.
                if (isBrancher(match) && nearJunction(location, match)) {
                    continue;
                }
                int dist = distanceToGoal(match, goalChunk);
                // Progress rule: land closer than the current reach, land on the target itself, or open a doorway onto
                // a closer free chunk. Otherwise a blocked route lays sideways filler forever.
                if (dist != 0 && dist >= currentReach && !opensCloser(match, socket, goalChunk, currentReach, built, center)) {
                    continue;
                }
                int score = dist * 4 + pieceBias(match, random)
                    + 3 * doomedDoorways(match, socket, location, center);
                if (score < bestScore) {
                    bestScore = score;
                    bestMatch = match;
                    bestSocket = socket;
                }
            }
        }
        return bestMatch != null && place(level, location, bestMatch, bestSocket, currentTick);
    }

    private static boolean occupiesReserved(PieceMatch match, Set<ChunkPos> reserved) {
        for (ChunkPos c : match.occupiedChunks()) {
            if (reserved.contains(c)) {
                return true;
            }
        }
        return false;
    }

    /** True if the piece's new doorways include one opening onto a free in-bounds chunk closer than currentReach. */
    private static boolean opensCloser(
        PieceMatch match,
        FrontierSocket socket,
        ChunkPos goalChunk,
        int currentReach,
        Set<ChunkPos> built,
        ChunkPos center
    ) {
        int cellX = socket.chunk().x + socket.facing().getStepX() - match.originChunk().x;
        int cellZ = socket.chunk().z + socket.facing().getStepZ() - match.originChunk().z;
        for (FrontierSocket ns : match.openFrontierSockets(cellX, cellZ, socket.facing().getOpposite(), 0, 0)) {
            var faced = growthChunk(ns);
            if (faced.equals(goalChunk)) {
                return true; // a doorway opening AT the target is the point - even (especially) if it's claimed,
                // because that's how a route reaches a hallway chunk for the side-merge to fuse into
            }
            if (cheby(faced, goalChunk) < currentReach && cheby(faced, center) <= activeExtent && !built.contains(faced)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attempts one open royal doorway with a random fitting royal variant, commissioned through {@link #place} as an
     * ordinary carve site. Returns true if a hall was commissioned this cycle.
     */
    private static boolean placeRoyalHallways(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        net.minecraft.util.RandomSource random,
        long currentTick
    ) {
        // Hard ceiling of four royal hallways: the core's four doorways are eight jigsaw blocks, so sockets alone could
        // invite eight.
        if (countRoomsOfType(location, "hallway_royal") >= MAX_ROYAL_HALLWAYS) {
            return false;
        }
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);
        for (FrontierSocket socket : new ArrayList<>(location.frontierSockets())) {
            if (!isRoyalDoor(socket.doorType())) {
                continue;
            }
            // Royal halls attach only to the queen chamber's doors. A royal socket on any other piece is a leftover
            // from an old chain bug; heal it into an ordinary hive door.
            var hostPieceId = location.structurePieceByChunk().get(socket.chunk());
            if (hostPieceId == null || !hostPieceId.contains("core")) {
                location.frontierSockets().remove(socket);
                location.frontierSockets()
                    .add(
                        new FrontierSocket(
                            socket.chunk(),
                            socket.facing(),
                            socket.doorType().replace("_royal_door", "_door"),
                            socket.cornerRun(),
                            socket.straightRun()
                        )
                    );
                continue;
            }
            var matches = HivePieceMatcher.matchesFromRegistry(socket, registry, chunkIsFree, location.lineageVariantOrNull());
            // Royal rule 2: no royal hallway may touch another (chebyshev <= 1, diagonals included).
            var standaloneMatches = new ArrayList<PieceMatch>(matches.size());
            for (PieceMatch candidate : matches) {
                if (!touchesRoyalHall(location, candidate)) {
                    standaloneMatches.add(candidate);
                }
            }
            if (standaloneMatches.isEmpty()) {
                continue; // no fit this cycle - ordinary growth proceeds, this door retries next cycle
            }
            var match = standaloneMatches.get(random.nextInt(standaloneMatches.size()));
            if (place(level, location, match, socket, currentTick)) {
                return true;
            }
        }
        return false;
    }

    /** Raid rule 1: one raid chamber normally, a second only under empress influence. */
    private static int raidChamberCap(HiveLocation location) {
        return location.isEmpressInfluenced() ? 2 : 1;
    }

    /** Raid rule 2: true when any chunk of this candidate is within chebyshev 2 of an existing raid chamber. */
    private static boolean tooCloseToRaidChamber(HiveLocation location, PieceMatch match) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (!entry.getValue().contains("chamber_raid")) {
                continue;
            }
            for (ChunkPos candidate : match.occupiedChunks()) {
                if (candidate.getChessboardDistance(entry.getKey()) <= 2) {
                    return true;
                }
            }
        }
        return nearActiveCarveSite(location, match, "chamber_raid", 2);
    }

    /** True when any chunk of this candidate touches (chebyshev <= 1) a chunk of an already-placed royal hall. */
    private static boolean touchesRoyalHall(HiveLocation location, PieceMatch match) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (!entry.getValue().contains("hallway_royal")) {
                continue;
            }
            for (ChunkPos candidate : match.occupiedChunks()) {
                if (candidate.getChessboardDistance(entry.getKey()) <= 1) {
                    return true;
                }
            }
        }
        return nearActiveCarveSite(location, match, "hallway_royal", 1);
    }

    /**
     * The one chamber a special doorway may grow, by door type, or null for ordinary doors. Door types are shared
     * (royal hallways carry jelly doors, raid chambers scourge doors), so matching on type alone would regrow the
     * parent piece.
     */
    private static @Nullable String companionRoomFor(@Nullable String doorType) {
        if (doorType == null) {
            return null;
        }
        if (doorType.contains("scourge")) {
            return "chamber_scourge";
        }
        if (doorType.contains("jelly")) {
            return "chamber_jelly_royal";
        }
        return null;
    }

    /**
     * The choke point for piece-class rules: every placement path funnels through {@link #place}, so a rule enforced
     * here can't be bypassed.
     */
    private static boolean allowedByPieceClassRules(
        HiveLocation location,
        PieceMatch match,
        @Nullable FrontierSocket socket
    ) {
        var path = match.piece().id().getPath();
        var doorType = socket == null ? null : socket.doorType();
        if (path.contains("hallway_royal")) {
            // Royal rule 1: a royal hallway only attaches to the queen chamber's royal doors.
            if (!isRoyalDoor(doorType)) {
                return refusePlacement(match, "royal hallways grow only from a royal doorway");
            }
            var hostPieceId = socket == null ? null : location.structurePieceByChunk().get(socket.chunk());
            if (hostPieceId == null || !hostPieceId.contains("core")) {
                return refusePlacement(match, "that royal doorway is not on the queen's chamber");
            }
            // Royal rule 3: one per direction, four in all.
            if (committedRoomsOfType(location, "hallway_royal") >= MAX_ROYAL_HALLWAYS) {
                return refusePlacement(match, "hive already has its " + MAX_ROYAL_HALLWAYS + " royal hallways");
            }
            // Royal rule 2: royal hallways can't be built next to each other.
            if (touchesRoyalHall(location, match)) {
                return refusePlacement(match, "would stand beside an existing royal hallway");
            }
        } else if (path.contains("chamber_raid")) {
            // Raid rule 1: one raid chamber, two under empress influence, whichever routine asked.
            int cap = raidChamberCap(location);
            if (committedRoomsOfType(location, "chamber_raid") >= cap) {
                return refusePlacement(match, "hive already has its " + cap + " raid chamber(s)");
            }
            // Raid rule 2: raid chambers stay more than 2 chunks apart.
            if (tooCloseToRaidChamber(location, match)) {
                return refusePlacement(match, "would stand within 2 chunks of an existing raid chamber");
            }
        }
        return true;
    }

    /** Refusal with its reason, at debug level: legitimate routing retries constantly and must not spam the log. */
    private static boolean refusePlacement(PieceMatch match, String reason) {
        Alien.LOGGER.debug("Hive: refused {} at {} - {}.", match.piece().id(), match.originChunk(), reason);
        return false;
    }

    /**
     * Rooms of this type the hive has committed to: placed pieces plus the one being carved, so a cap isn't judged
     * against a hive missing its newest room.
     */
    private static int committedRoomsOfType(HiveLocation location, String roomType) {
        int rooms = countRoomsOfType(location, roomType);
        var site = location.activeCarveSite();
        if (site != null && site.match().piece().id().getPath().contains(roomType)) {
            rooms++;
        }
        return rooms;
    }

    /** The adjacency tests above, applied to the piece currently under the claws rather than one already standing. */
    private static boolean nearActiveCarveSite(HiveLocation location, PieceMatch match, String roomType, int range) {
        var site = location.activeCarveSite();
        if (site == null || !site.match().piece().id().getPath().contains(roomType)) {
            return false;
        }
        for (ChunkPos inFlight : site.match().occupiedChunks()) {
            for (ChunkPos candidate : match.occupiedChunks()) {
                if (candidate.getChessboardDistance(inFlight) <= range) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Hard limit on royal hallways per hive. */
    private static final int MAX_ROYAL_HALLWAYS = 4;

    /** A royal door: the grand connections off the queen chamber, buildable only with royal-hallway pieces. */
    private static boolean isRoyalDoor(String doorType) {
        return doorType != null && doorType.contains("royal");
    }

    private static boolean place(ServerLevel level, HiveLocation location, PieceMatch match, FrontierSocket socket, long tick) {
        // Piece-class rules are enforced here and nowhere else: every placement path calls this function.
        if (!allowedByPieceClassRules(location, match, socket)) {
            return false;
        }
        // Capture terrain mob spawners BEFORE the stamp destroys them - they become pending harvest-chamber stock.
        HarvestSpawnerCapture.captureBeforeStamp(level, location, match.occupiedChunks());
        // And evict any hostile vermin standing in the footprint - construction does not leave cave mobs inside.
        HiveStampEviction.evict(level, location, match.occupiedChunks());
        if (!commission(level, location, match, socket)) {
            return false;
        }
        for (ChunkPos c : match.occupiedChunks()) {
            HiveLocationClaims.claim(level, location, c, tick);
        }
        // Jelly vats grow at carve completion (CarveSiteWork calls growVatsIfJellyChamber), not at commission.
        return true;
    }

    /**
     * A completed jelly chamber (vault or royal jelly chamber) grows its vats on its tendril-floor slots. Called by the
     * carve tick at completion, when the chamber physically exists.
     */
    public static void growVatsIfJellyChamber(ServerLevel level, HiveLocation location, PieceMatch match) {
        if (
            match.piece().id().getPath().contains("chamber_jelly")
                || match.piece().id().getPath().contains("chamber_scourge")
        ) {
            if (!isChunkLoaded(level, match.originChunk())) {
                return; // never grow vats into an unloaded chunk
            }
            var vats = HiveChamberSlots.vatSlots(level, location, match.originChunk());
            for (BlockPos slot : vats) {
                if (!level.hasChunkAt(slot)) {
                    continue;
                }
                level.setBlock(slot, AlienBlocks.JELLY_VAT.get().defaultBlockState(), 3);
                // Explicit and idempotent: block-entity registration order differs between loaders, so this makes the
                // vat wear the hive's shell the tick it grows.
                if (level.getBlockEntity(slot) instanceof com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity vat) {
                    vat.adoptHiveStrain();
                }
            }
            Alien.LOGGER.info("Hive: jelly chamber at {} grew {} vats.", match.originChunk(), vats.size());
        }
    }

    /**
     * Commissions a routed piece: creates the {@code CarveSite}, consumes the frontier socket and registers the site as
     * the hive's active build. No world work here: {@code CarveSiteWork} advances it on the loaded tick and
     * {@code finalizePlacement} runs at completion, so a half-built piece exposes no doorways. The site saves with the
     * location, so a save mid-build resumes.
     */
    private static boolean commission(ServerLevel level, HiveLocation location, PieceMatch match, FrontierSocket socket) {
        var site = new com.alien.common.gameplay.hive.structure.carve.CarveSite(match, socket, location);
        // Resin debt is extra to the claim cost, paid as the fill stamps in, and fixed now so later claims can't
        // reprice it.
        var config = HiveLocationRegistry.INSTANCE.config();
        // Free, not instant: irradiated hives and a forced empress's founding core pay no resin debt, but the site is
        // still dug and filled at the ordinary pace. Only the forced empress's core is free; everything after it is
        // priced.
        var forcedCoreFree = location.isForcedEmpressFounding() && site.isFoundingCore();
        var resinCost = com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(location)
            || forcedCoreFree
                ? 0
                : (int) Math.ceil(
                    RESIN_COST_FACTOR * BiomassIncome.claimCost(location, config) * match.occupiedChunks().size()
                );
        site.setResinBiomassOwed(resinCost);
        // Consume the socket now: a mid-build piece must expose no routable doorway. finalizePlacement registers the
        // new ones.
        location.frontierSockets().remove(socket);
        location.setActiveCarveSite(site);
        Alien.LOGGER.info("Hive: commissioned {} (resin cost {})", site.describe(), resinCost);
        return true;
    }

    /**
     * The nearest free, in-bounds chunk to {@code goalChunk} within the radius (the goal itself if free), or null when
     * the goal is boxed in and gets skipped.
     */
    private static ChunkPos effectiveTarget(HiveLocation location, ChunkPos goalChunk, ChunkPos center, int radius) {
        var built = location.structurePieceByChunk().keySet();
        ChunkPos best = null;
        int bestD = Integer.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                var c = new ChunkPos(goalChunk.x + dx, goalChunk.z + dz);
                if (cheby(c, center) > activeExtent || built.contains(c)) {
                    continue;
                }
                int d = Math.max(Math.abs(dx), Math.abs(dz));
                if (d < bestD) {
                    bestD = d;
                    best = c;
                }
            }
        }
        return best;
    }

    /**
     * Warns about any blueprint room type with fewer rooms standing than goals, computed from blueprint and world
     * state.
     */
    private static void warnMissingRooms(HiveLocation location, HiveBlueprint blueprint, ChunkPos center) {
        var expected = new java.util.LinkedHashMap<String, Integer>();
        for (var goal : blueprint.goals()) {
            expected.merge(goal.roomType(), 1, Integer::sum);
        }
        var missing = new ArrayList<String>();
        for (var entry : expected.entrySet()) {
            int built = countRoomsOfType(location, entry.getKey());
            if (built < entry.getValue()) {
                missing.add(entry.getKey() + " (" + built + "/" + entry.getValue() + ")");
            }
        }
        if (!missing.isEmpty()) {
            Alien.LOGGER.warn(
                "Hive {}: finished WITHOUT these planned rooms: {}.",
                center,
                String.join(", ", missing)
            );
        }
    }

    /**
     * A stable target chunk for a synthesized harvest-chamber goal: ring-scan outward from radius 3 in seeded order for
     * the first free 2x2 footprint. Null when the map is full.
     */
    private static @Nullable ChunkPos harvestGoalChunk(HiveLocation location, ChunkPos center) {
        var built = location.structurePieceByChunk();
        long seed = center.toLong() ^ 0x4A57BEEFL;
        int startDir = (int) Math.floorMod(seed, 4L);
        for (int radius = 3; radius <= 6; radius++) {
            for (int i = 0; i < 4; i++) {
                int dir = (startDir + i) % 4;
                int dx = switch (dir) {
                    case 0 -> radius;
                    case 1 -> -radius;
                    case 2 -> 0;
                    default -> 0;
                };
                int dz = switch (dir) {
                    case 0 -> 0;
                    case 1 -> 0;
                    case 2 -> radius;
                    default -> -radius;
                };
                var candidate = new ChunkPos(center.x + dx, center.z + dz);
                boolean clear = true;
                for (int cx = 0; cx <= 1 && clear; cx++) {
                    for (int cz = 0; cz <= 1 && clear; cz++) {
                        clear = !built.containsKey(new ChunkPos(candidate.x + cx, candidate.z + cz));
                    }
                }
                if (clear) {
                    return candidate;
                }
            }
        }
        return null;
    }

    /**
     * Routing priority class for pending goals; lower routes first, ties broken by distance. The first egg chamber
     * outranks everything: without a nursery, no eggs hatch and there are no drones to carve one. Jelly vaults sit
     * below eggs.
     */
    private static int goalPriority(HiveLocation location, String roomType) {
        if (roomType.contains("chamber_egg") && countRoomsOfType(location, "chamber_egg") == 0) {
            return -1; // existential - the hive cannot grow a workforce without one
        }
        if (roomType.contains("chamber_raid")) {
            return 0; // mandatory, 2x2, needs its scourge companion beside it - gets the emptiest map
        }
        if (roomType.contains("chamber_host")) {
            return 1; // mandatory pair, 2x2
        }
        if (roomType.contains("hub")) {
            return 2; // 2x2 junctions
        }
        if (roomType.contains("chamber_harvest")) {
            return 2; // conditional 2x2, routed with the junctions once spawners are pending
        }
        if (roomType.contains("chamber_jelly")) {
            return 4; // below eggs
        }
        return 3; // eggs and anything unlisted - 1x1 rooms that fit almost anywhere
    }

    /** How many rooms of this type stand in the hive. Public for the purchase-condition system. */
    public static int countRoomsOfType(HiveLocation location, String roomType) {
        // Counted from builtPlacements, one entry per placed piece, not chunks over footprint (which undercounted).
        int rooms = 0;
        for (var placement : location.builtPlacements().values()) {
            var id = placement.pieceId();
            // The "chamber_jelly" goal means jelly vaults; royal-jelly chambers share the substring and mustn't count.
            if (id.contains(roomType) && !(roomType.equals("chamber_jelly") && id.contains("jelly_royal"))) {
                rooms++;
            }
        }
        return rooms;
    }

    /**
     * If this door faces a free chunk whose far side offers a connection (an open door facing back, a 1x1 hallway, or
     * an opening in that wall), place a bridging straight into the gap. Returns true if placed.
     */
    private static boolean fillOneChunkGap(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        FrontierSocket socket,
        ChunkPos center
    ) {
        var gap = growthChunk(socket);
        var built = location.structurePieceByChunk().keySet();
        if (built.contains(gap) || cheby(gap, center) > activeExtent) {
            return false;
        }
        var facing = socket.facing();
        var beyond = new ChunkPos(gap.x + facing.getStepX(), gap.z + facing.getStepZ());
        if (
            connectableFrom(level, location, beyond, facing.getOpposite())
                && placeBridgingStraight(level, registry, location, socket, beyond)
        ) {
            return true;
        }
        // Nothing straight through, but a corridor may run beside the gap: a corner turns the connection toward it.
        for (Direction lateral : new Direction[] { facing.getClockWise(), facing.getCounterClockWise() }) {
            var side = new ChunkPos(gap.x + lateral.getStepX(), gap.z + lateral.getStepZ());
            if (
                cheby(side, center) <= activeExtent
                    && connectableFrom(level, location, side, lateral.getOpposite())
                    && placeBridgingStraight(level, registry, location, socket, side)
            ) {
                return true;
            }
        }
        return false;
    }

    /** Places a plain 1x1 straight OR corner off {@code fromSocket} whose far doorway opens onto {@code farChunk}. */
    private static boolean placeBridgingStraight(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        FrontierSocket fromSocket,
        ChunkPos farChunk
    ) {
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);
        var facing = fromSocket.facing();
        // The hive's own strain set, as every other placement here uses; the strain-less lookup recorded normal-set
        // pieces in strain hives.
        for (PieceMatch match : HivePieceMatcher.matchesFromRegistry(fromSocket, registry, chunkIsFree, location.lineageVariantOrNull())) {
            String path = match.piece().id().getPath();
            if (
                (!path.contains("hallway_straight") && !path.contains("hallway_corner"))
                    || match.piece().footprintChunksX() != 1 || match.piece().footprintChunksZ() != 1
            ) {
                continue;
            }
            int cellX = fromSocket.chunk().x + facing.getStepX() - match.originChunk().x;
            int cellZ = fromSocket.chunk().z + facing.getStepZ() - match.originChunk().z;
            boolean opensBeyond = false;
            for (FrontierSocket ns : match.openFrontierSockets(cellX, cellZ, facing.getOpposite(), 0, 0)) {
                if (growthChunk(ns).equals(farChunk)) {
                    opensBeyond = true;
                    break;
                }
            }
            if (opensBeyond && place(level, location, match, fromSocket, level.getGameTime())) {
                return true;
            }
        }
        return false;
    }

    /** Whether {@code chunk} offers a connection on its {@code side} wall for a gap-filler to fuse into. */
    private static boolean connectableFrom(ServerLevel level, HiveLocation location, ChunkPos chunk, Direction side) {
        String id = location.structurePieceByChunk().get(chunk);
        if (id == null) {
            return false; // nothing there - a filler would just move the dead end one chunk over
        }
        for (FrontierSocket other : location.frontierSockets()) {
            if (other.chunk().equals(chunk) && other.facing() == side) {
                return true; // an open door already faces back into the gap
            }
        }
        if (id.contains("hallway") && !id.contains("hallway_royal")) {
            return true; // a 1x1 hallway, or a 2x1 (the side-merge splits it into a junction + straight)
        }
        if (id.contains("hub")) {
            return true; // a hub - the merge pass carves a doorway into it on contact
        }
        return openDoorFaces(level, location, chunk).contains(side); // an existing physical opening in that wall
    }

    /** The outward direction if this exit sits on the current rim, else null (e.g. old-rim exits after expansion). */
    private static Direction exitSide(ChunkPos exit, ChunkPos center) {
        int dx = exit.x - center.x;
        int dz = exit.z - center.z;
        if (dx == activeExtent) {
            return Direction.EAST;
        }
        if (dx == -activeExtent) {
            return Direction.WEST;
        }
        if (dz == activeExtent) {
            return Direction.SOUTH;
        }
        if (dz == -activeExtent) {
            return Direction.NORTH;
        }
        return null;
    }

    /**
     * The rim chunk this exit should use: the planned chunk if free or a carvable 1x1 hallway, else the nearest such
     * chunk along the rim (+/-4). Null when rooms block the whole stretch.
     */
    private static ChunkPos resolveExit(HiveLocation location, ChunkPos exit, Direction side, ChunkPos center) {
        boolean northSouth = (side == Direction.NORTH || side == Direction.SOUTH);
        for (int i = 0; i <= 8; i++) {
            int off = (i % 2 == 0) ? i / 2 : -(i / 2 + 1); // 0, -1, +1, -2, +2 ...
            var candidate = northSouth
                ? new ChunkPos(exit.x + off, exit.z)
                : new ChunkPos(exit.x, exit.z + off);
            if (Math.max(Math.abs(candidate.x - center.x), Math.abs(candidate.z - center.z)) != activeExtent) {
                continue; // slid off the rim (corner) - not a valid exit chunk
            }
            String id = location.structurePieceByChunk().get(candidate);
            if (id == null) {
                return candidate; // free - route to it
            }
            if (id.contains("hallway") && !id.contains("hallway_royal") && !id.contains("2x1")) {
                return candidate; // a carvable 1x1 hallway (exits keep excluding 2x1s - the carve has no split logic)
            }
        }
        return null;
    }

    private static ChunkPos growthChunk(FrontierSocket socket) {
        return new ChunkPos(socket.chunk().x + socket.facing().getStepX(), socket.chunk().z + socket.facing().getStepZ());
    }

    private static int distanceToGoal(PieceMatch match, ChunkPos goal) {
        int min = Integer.MAX_VALUE;
        for (ChunkPos c : match.occupiedChunks()) {
            min = Math.min(min, cheby(c, goal));
        }
        return min;
    }

    /**
     * Raid chambers sit at least one ring in from the border, so the scourge companion has room on the outward side.
     */
    private static final int RAID_PLACEMENT_RIM_MARGIN = 1;

    /** How many rings inward a rim-refused room may walk its target before giving up for this pass. */
    private static final int RIM_RETRY_STEPS = 3;

    /** The core ring goals never cross - mirrors HiveBlueprintGenerator.MIN_GOAL_DIST, which is private there. */
    private static final int MIN_GOAL_RING = 3;

    /**
     * True if every chunk of the match stays within the footprint (Chebyshev radius activeExtent of the core centre).
     */
    private static boolean withinExtent(PieceMatch match, ChunkPos center) {
        return withinExtent(match, center, 0);
    }

    /**
     * The extent test with a rim margin. Enforced where the piece lands, not where the goal was rolled: a raid chamber
     * on the last ring has nowhere for its mandatory scourge companion.
     */
    private static boolean withinExtent(PieceMatch match, ChunkPos center, int rimMargin) {
        var limit = activeExtent - rimMargin;

        for (ChunkPos c : match.occupiedChunks()) {
            if (cheby(c, center) > limit) {
                return false;
            }
        }
        return true;
    }

    /** One ring closer to the centre on the furthest-out axis, or null once at the core. */
    private static @Nullable ChunkPos stepTowardCenter(ChunkPos from, ChunkPos center) {
        var dx = from.x - center.x;
        var dz = from.z - center.z;

        if (Math.max(Math.abs(dx), Math.abs(dz)) <= MIN_GOAL_RING) {
            return null;
        }

        // Move on the dominant axis so the target walks straight in.
        if (Math.abs(dx) >= Math.abs(dz)) {
            return new ChunkPos(from.x - Integer.signum(dx), from.z);
        }

        return new ChunkPos(from.x, from.z - Integer.signum(dz));
    }

    /** How far off the rim a room of this type must stay; every chunk the piece occupies is tested. */
    private static int rimMarginFor(String roomType) {
        return roomType.contains("chamber_raid") ? RAID_PLACEMENT_RIM_MARGIN : 0;
    }

    private static boolean matchesType(PieceMatch match, String roomType) {
        return match.piece().id().getPath().contains(roomType);
    }

    /**
     * A corridor piece the router routes with: any hallway (straight, corner, tee, cross) - so routes can branch and
     * connect - but never a room, a hub, or a royal hallway.
     */
    private static boolean isCorridor(PieceMatch match) {
        String path = match.piece().id().getPath();
        return path.contains("hallway") && !path.contains("hallway_royal");
    }

    /** A branching corridor piece - a tee or a cross. */
    private static boolean isBrancher(PieceMatch match) {
        String path = match.piece().id().getPath();
        return path.contains("hallway_tee") || path.contains("hallway_cross");
    }

    /** True if any chunk of the match sits within 1 chunk (Chebyshev) of an existing tee/cross junction. */
    private static boolean nearJunction(HiveLocation location, PieceMatch match) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            String id = entry.getValue();
            if (!id.contains("hallway_tee") && !id.contains("hallway_cross")) {
                continue;
            }
            ChunkPos junction = entry.getKey();
            for (ChunkPos c : match.occupiedChunks()) {
                if (cheby(c, junction) <= 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A plain 1x1 straight or corner - the only pieces stitch routes may lay (they add no spare doorways). */
    private static boolean isPlainCorridor(PieceMatch match) {
        String path = match.piece().id().getPath();
        return (path.contains("hallway_straight") || path.contains("hallway_corner"))
            && match.piece().footprintChunksX() == 1 && match.piece().footprintChunksZ() == 1;
    }

    /**
     * How many of the piece's new doorways would open into a chamber or royal-hallway wall (doors that can never
     * connect). Routing pays 3 per doomed door, so spare doors go where they have a future.
     */
    private static int doomedDoorways(PieceMatch match, FrontierSocket socket, HiveLocation location, ChunkPos center) {
        int cellX = socket.chunk().x + socket.facing().getStepX() - match.originChunk().x;
        int cellZ = socket.chunk().z + socket.facing().getStepZ() - match.originChunk().z;
        int doomed = 0;
        for (FrontierSocket ns : match.openFrontierSockets(cellX, cellZ, socket.facing().getOpposite(), 0, 0)) {
            var faced = growthChunk(ns);
            String id = location.structurePieceByChunk().get(faced);
            if (id != null && (id.contains("chamber") || id.contains("hallway_royal"))) {
                doomed++;
            }
        }
        return doomed;
    }

    /**
     * Selection bias: corners cost a flat 3; straights/branchers roll 0-2; 2x1 pieces pay a handicap so 1x1s dominate.
     */
    private static int pieceBias(PieceMatch match, net.minecraft.util.RandomSource random) {
        int bias = match.piece().id().getPath().contains("corner") ? 3 : random.nextInt(3);
        if (match.piece().footprintChunksX() * match.piece().footprintChunksZ() > 1) {
            bias += 5;
        }
        return bias;
    }

    /**
     * Once the blueprint is fully built, caps every leftover interior doorway so no dead-end holes remain. Rim doorways
     * stay open as entrances.
     */
    private static int finalizeHive(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos center,
        long currentTick
    ) {
        var frontier = location.frontierSockets();

        // Gap-fill sweep: a dead-end door one free chunk from something connectable gets a bridging straight instead of
        // a seal; the merge and join passes then fuse it.
        int filled = 0;
        int gapCandidates = 0;
        for (FrontierSocket socket : new ArrayList<>(frontier)) {
            if (cheby(growthChunk(socket), center) > activeExtent) {
                continue;
            }
            if (!isSocketLoaded(level, socket)) {
                continue; // waits for its chunks
            }
            gapCandidates++;
            if (fillOneChunkGap(level, registry, location, socket, center)) {
                filled++;
                // A hive builds one piece at a time (it has one active site). Commissioning more in this pass
                // overwrote the earlier ones: their doorways were used up but never built, left as open holes.
                break;
            }
        }
        if (location.hasActiveCarveSite()) {
            return 0;
        }
        Alien.LOGGER.info(
            "Hive {}: gap-fill pass checked {} leftover doorways, bridged {}.",
            center,
            gapCandidates,
            filled
        );
        mergeIntoHallways(level, registry, location, center);
        connectAlignedSockets(location, center);

        // Redirect sweep: a 1x1 hallway whose door dead-ends but whose other wall touches something connectable is
        // re-stamped with the door rotated to face it, and the neighbour's side opened.
        var redirectSkips = new java.util.LinkedHashMap<String, Integer>();
        int redirected = redirectDeadDoors(level, registry, location, center, redirectSkips);
        if (location.hasActiveCarveSite()) {
            return 0; // a flank bridge was commissioned: one piece at a time
        }
        Alien.LOGGER.info(
            "Hive {}: redirect pass re-stamped {} pieces toward touching neighbours (skips: {}).",
            center,
            redirected,
            redirectSkips.isEmpty() ? "none" : redirectSkips.toString()
        );
        mergeIntoHallways(level, registry, location, center);
        connectAlignedSockets(location, center);

        // Cap the remaining interior dead ends; rim doors stay open. A special door gets one last attach attempt first.
        int sealed = 0;
        var sealReasons = new java.util.HashMap<String, Integer>();
        for (FrontierSocket socket : new ArrayList<>(frontier)) {
            if (cheby(growthChunk(socket), center) > activeExtent) {
                continue;
            }
            if (!isSocketLoaded(level, socket)) {
                continue; // never sealed unseen: it stays open in the frontier until its chunks load
            }
            // A room was attached a moment ago: one piece at a time, the rest wait for the next pass.
            if (location.hasActiveCarveSite()) {
                return sealed;
            }
            if (isSpecialDoor(socket.doorType())) {
                if (attachAt(level, registry, location, socket, center, currentTick)) {
                    continue; // room attached; socket consumed by the placer
                }
                Alien.LOGGER.warn(
                    "Hive {}: mandatory special room ({}) could NOT attach at {} - sealing its doorway.",
                    center,
                    socket.doorType(),
                    socket.chunk()
                );
            }
            // Never wall over a working passage: if the faced chunk is open toward us, drop the socket and keep the
            // passage.
            var facedChunk = growthChunk(socket);
            if (
                location.structurePieceByChunk().containsKey(facedChunk)
                    && openDoorFaces(level, location, facedChunk).contains(socket.facing().getOpposite())
            ) {
                frontier.remove(socket);
                continue;
            }
            // A dead end can become a missing egg chamber (same 1x1 footprint) instead of being walled off. Recount
            // every iteration, or one dead end would authorise many.
            if (
                countRoomsOfType(location, "chamber_egg") < HiveStructurePlanner.targetEggChambers(location)
                    && attachEggChamberAt(level, registry, location, socket, center, currentTick)
            ) {
                Alien.LOGGER.info(
                    "Hive {}: converted a dead end at {} into an egg chamber ({}/{}) instead of sealing it.",
                    center,
                    growthChunk(socket),
                    countRoomsOfType(location, "chamber_egg"),
                    HiveStructurePlanner.targetEggChambers(location)
                );
                continue; // socket consumed by the placer
            }

            capDoorway(level, location, socket);
            frontier.remove(socket);
            sealed++;
            sealReasons.merge(sealCategory(location, socket), 1, Integer::sum);
        }
        if (sealed > 0) {
            var parts = new ArrayList<String>();
            for (var entry : sealReasons.entrySet()) {
                parts.add(entry.getValue() + " " + entry.getKey());
            }
            Alien.LOGGER.info("Hive {}: sealed-door breakdown: {}.", center, String.join(", ", parts));
        }
        return sealed;
    }

    /** What a sealed door was facing - the diagnostic for why it couldn't connect. */
    private static String sealCategory(HiveLocation location, FrontierSocket socket) {
        var faced = growthChunk(socket);
        String id = location.structurePieceByChunk().get(faced);
        if (id == null) {
            return location.claimedChunks().contains(faced)
                ? "facing claimed-empty ground"
                : "facing open ground (no reachable connection ahead)";
        }
        if (id.contains("hallway_royal")) {
            return "facing a royal hallway";
        }
        if (id.contains("2x1")) {
            return "facing a 2x1 hallway";
        }
        if (id.contains("hallway")) {
            return "facing a 1x1 hallway (merge failed)";
        }
        if (id.contains("hub")) {
            return "facing a hub";
        }
        return "facing a chamber";
    }

    /** Scourge / jelly doors - doorways whose companion chamber is mandatory and attaches directly, un-routed. */
    private static boolean isSpecialDoor(String doorType) {
        return doorType != null && (doorType.contains("scourge") || doorType.contains("jelly"));
    }

    /** Attaches the matching chamber to every currently attachable special door (one placement per call). */
    private static boolean attachSpecialRooms(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos center,
        long currentTick
    ) {
        for (FrontierSocket socket : new ArrayList<>(location.frontierSockets())) {
            if (!isSpecialDoor(socket.doorType())) {
                continue;
            }
            // Raid rule 3: each raid chamber gets exactly one scourge chamber. A scourge socket that already has one
            // within chebyshev 2 is a leftover twin jigsaw; remove it.
            if (
                socket.doorType() != null && socket.doorType().contains("scourge")
                    && hasRoomOfTypeNear(location, socket.chunk(), "chamber_scourge", 2)
            ) {
                location.frontierSockets().remove(socket);
                continue;
            }
            if (attachAt(level, registry, location, socket, center, currentTick)) {
                return true;
            }
        }
        return false;
    }

    /** True when a placed piece of this room type stands within {@code range} chunks (chebyshev) of {@code near}. */
    private static boolean hasRoomOfTypeNear(HiveLocation location, ChunkPos near, String roomType, int range) {
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (entry.getValue().contains(roomType) && near.getChessboardDistance(entry.getKey()) <= range) {
                return true;
            }
        }
        return false;
    }

    /** Attaches a special door's ONE companion chamber - and nothing else that happens to share the door type. */
    private static boolean attachAt(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        FrontierSocket socket,
        ChunkPos center,
        long currentTick
    ) {
        // Build checks test structure occupancy, never claims: claimed-but-empty ground is buildable.
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);
        var companion = companionRoomFor(socket.doorType());
        for (PieceMatch match : HivePieceMatcher.matchesFromRegistry(socket, registry, chunkIsFree, location.lineageVariantOrNull())) {
            // Pieces other than the companion carry this door type too (royal hallways a jelly door, raid chambers a
            // scourge door). Take the companion or nothing, or a door regrows its own parent.
            if (companion != null && !match.piece().id().getPath().contains(companion)) {
                continue;
            }
            if (withinExtent(match, center) && place(level, location, match, socket, currentTick)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Attaches an egg chamber specifically, for the dead-end conversion. Like {@link #attachAt} but filtered to
     * {@code chamber_egg_1x1}. Returning false (it doesn't fit) is normal; the caller caps the doorway instead.
     */
    private static boolean attachEggChamberAt(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        FrontierSocket socket,
        ChunkPos center,
        long currentTick
    ) {
        var built = location.structurePieceByChunk().keySet();
        Predicate<ChunkPos> chunkIsFree = c -> !built.contains(c);

        for (
            PieceMatch match : HivePieceMatcher.matchesFromRegistry(
                socket,
                registry,
                chunkIsFree,
                location.lineageVariantOrNull()
            )
        ) {
            if (!match.piece().id().getPath().contains("chamber_egg")) {
                continue;
            }
            if (withinExtent(match, center) && place(level, location, match, socket, currentTick)) {
                return true;
            }
        }
        return false;
    }

    /** Joins every pair of open doors that meet head-on (aligned across a shared wall) into a passage - a loop. */
    private static boolean connectAlignedSockets(HiveLocation location, ChunkPos center) {
        var frontier = location.frontierSockets();
        var handled = new HashSet<FrontierSocket>();
        boolean joined = false;
        for (FrontierSocket socket : new ArrayList<>(frontier)) {
            if (handled.contains(socket) || cheby(growthChunk(socket), center) > activeExtent) {
                continue; // rim-facing doors stay open as entrances
            }
            var aligned = findAlignedSocket(socket, frontier, handled);
            if (aligned != null) {
                handled.add(socket);
                handled.add(aligned);
                frontier.remove(socket);
                frontier.remove(aligned); // both consumed - the coinciding openings are now a connecting passage
                joined = true;
            }
        }
        return joined;
    }

    /**
     * Side-collision merge: a corridor head facing a 1x1 hallway upgrades it in place (a straight or corner becomes a
     * tee, a tee a cross). The hallway's doors are read from the world, the incoming face added, and the piece
     * re-stamped.
     */
    private static void mergeIntoHallways(ServerLevel level, HivePieceRegistry registry, HiveLocation location, ChunkPos center) {
        var frontier = location.frontierSockets();
        for (FrontierSocket socket : new ArrayList<>(frontier)) {
            var faced = growthChunk(socket);
            if (cheby(faced, center) > activeExtent) {
                continue;
            }
            // Both sides of the meeting must be loaded (see isChunkLoaded); otherwise it waits.
            if (!isChunkLoaded(level, faced) || !isChunkLoaded(level, socket.chunk())) {
                continue;
            }
            String pieceId = location.structurePieceByChunk().get(faced);
            if (pieceId == null) {
                continue;
            }
            if (pieceId.contains("hub")) {
                // Hubs take extra doors: cut an 8-wide opening through the hub's wall (see carveDoorway).
                carveDoorway(level, location, faced, socket.facing().getOpposite());
                frontier.remove(socket);
                continue;
            }
            if (!pieceId.contains("hallway") || pieceId.contains("hallway_royal")) {
                continue;
            }
            var existing = openDoorFaces(level, location, faced);
            if (existing.isEmpty()) {
                continue; // couldn't read the hallway's doors - leave it alone
            }
            var needed = socket.facing().getOpposite();
            if (existing.contains(needed)) {
                frontier.remove(socket); // the openings already coincide - connected as-is
                continue;
            }
            if (pieceId.contains("2x1")) {
                // A 2x1 hallway splits on side impact: the struck half becomes the junction, the other a plain 1x1
                // straight.
                if (splitTwoByOne(level, registry, location, faced, existing, needed)) {
                    frontier.remove(socket);
                }
                continue;
            }
            if (existing.size() >= 4) {
                continue; // already a cross; nothing to upgrade
            }
            var desired = EnumSet.copyOf(existing);
            desired.add(needed);
            if (restampHallway(level, registry, location, faced, desired)) {
                frontier.remove(socket); // the upgraded hallway now opens onto this doorway - joined
            }
        }
    }

    /**
     * Redirect pass: a dead door on a plain 1x1 hallway is rotated onto another wall that touches something
     * connectable, and the neighbour's side is opened. Prefers a neighbour already open toward us, then an upgradeable
     * 1x1, then a splittable 2x1. Rooms without an opening are never punched into; a hub gets a doorway carved into its
     * wall. The neighbour must be loaded, or its half of the join could not be done and the door would open onto a
     * wall.
     */
    private static int redirectDeadDoors(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos center,
        java.util.Map<String, Integer> skips
    ) {
        int redirected = 0;
        for (FrontierSocket socket : new ArrayList<>(location.frontierSockets())) {
            // A flank bridge was commissioned: one piece at a time (see finalizeHive).
            if (location.hasActiveCarveSite()) {
                break;
            }
            if (cheby(growthChunk(socket), center) > activeExtent) {
                continue; // rim entrances aren't dead doors; not counted as a skip
            }
            if (!isSocketLoaded(level, socket)) {
                continue; // waits for its chunks
            }
            var pieceChunk = socket.chunk();
            String pid = location.structurePieceByChunk().get(pieceChunk);
            if (pid == null) {
                skips.merge("no piece at socket chunk", 1, Integer::sum);
                continue;
            }
            if (!pid.contains("hallway") || pid.contains("hallway_royal") || pid.contains("2x1")) {
                skips.merge(pid.contains("2x1") ? "piece is a 2x1" : "piece not a plain hallway", 1, Integer::sum);
                continue; // only plain 1x1 hallway pieces re-stamp themselves
            }
            var faces = openDoorFaces(level, location, pieceChunk);
            var dead = socket.facing();
            if (!faces.contains(dead)) {
                skips.merge("doors unreadable (dead face not open in world)", 1, Integer::sum);
                continue; // can't read this piece's doors reliably - leave it alone
            }
            // A hallway with only one open face can't be turned (no one-door hallway piece exists). Skip it;
            // finalizeHive converts or seals it right after this pass.
            if (faces.size() < 2) {
                skips.merge("only open face is the dead door", 1, Integer::sum);
                continue;
            }

            Direction best = null;
            int bestMode = Integer.MAX_VALUE; // 0 = already open toward us, 1 = upgradeable 1x1, 2 = splittable 2x1
            for (Direction d : Direction.Plane.HORIZONTAL) {
                if (d == dead || faces.contains(d)) {
                    continue;
                }
                var neighbour = new ChunkPos(pieceChunk.x + d.getStepX(), pieceChunk.z + d.getStepZ());
                if (cheby(neighbour, center) > activeExtent) {
                    continue;
                }
                if (!isChunkLoaded(level, neighbour)) {
                    continue; // its side can't be opened or read while unloaded; this door waits for it
                }
                String nid = location.structurePieceByChunk().get(neighbour);
                if (nid != null && nid.contains("hallway_royal")) {
                    continue;
                }
                int mode;
                if (nid == null) {
                    // Flank gap: the wall touches open ground with something connectable one chunk beyond. Turn the
                    // door and bridge.
                    var beyond = new ChunkPos(neighbour.x + d.getStepX(), neighbour.z + d.getStepZ());
                    if (
                        cheby(beyond, center) <= activeExtent
                            && connectableFrom(level, location, beyond, d.getOpposite())
                    ) {
                        mode = 3;
                    } else {
                        continue;
                    }
                } else if (openDoorFaces(level, location, neighbour).contains(d.getOpposite())) {
                    mode = 0;
                } else if (nid.contains("hub")) {
                    mode = 1; // a hub takes extra doors: one is carved into its wall after our re-stamp
                } else if (nid.contains("hallway") && !nid.contains("2x1")) {
                    mode = 1;
                } else if (nid.contains("2x1")) {
                    if (!twoByOnePartnersLoaded(level, location, neighbour)) {
                        continue; // the split needs its partner half loaded too
                    }
                    mode = 2;
                } else {
                    continue; // a room without an opening - don't punch doors into it
                }
                if (mode < bestMode) {
                    bestMode = mode;
                    best = d;
                }
            }
            if (best == null) {
                skips.merge("no connectable wall", 1, Integer::sum);
                continue;
            }

            var neighbour = new ChunkPos(pieceChunk.x + best.getStepX(), pieceChunk.z + best.getStepZ());
            if (bestMode == 3) {
                // Flank gap: place the bridge first; only if it stands is our wall opened toward it, else this door
                // seals.
                var beyond = new ChunkPos(neighbour.x + best.getStepX(), neighbour.z + best.getStepZ());
                var synth = new FrontierSocket(pieceChunk, best, socket.doorType(), 0, 0);
                if (!placeBridgingStraight(level, registry, location, synth, beyond)) {
                    skips.merge("flank bridge failed to place", 1, Integer::sum);
                    continue;
                }
            }
            var desired = EnumSet.copyOf(faces);
            desired.remove(dead);
            desired.add(best);
            if (!restampHallway(level, registry, location, pieceChunk, desired)) {
                skips.merge("self re-stamp failed", 1, Integer::sum);
                continue; // rare; in mode 3 the bridge stands with its near door at our wall - cosmetic
            }
            if (bestMode == 1) {
                var neighbourId = location.structurePieceByChunk().get(neighbour);
                if (neighbourId != null && neighbourId.contains("hub")) {
                    carveDoorway(level, location, neighbour, best.getOpposite());
                } else {
                    var nFaces = openDoorFaces(level, location, neighbour);
                    if (!nFaces.isEmpty() && nFaces.size() < 4) {
                        var nDesired = EnumSet.copyOf(nFaces);
                        nDesired.add(best.getOpposite());
                        restampHallway(level, registry, location, neighbour, nDesired);
                    }
                }
            } else if (bestMode == 2) {
                splitTwoByOne(
                    level,
                    registry,
                    location,
                    neighbour,
                    openDoorFaces(level, location, neighbour),
                    best.getOpposite()
                );
            }
            location.frontierSockets().remove(socket);
            redirected++;
        }
        return redirected;
    }

    /** Whether every 2x1 chunk next to this 2x1 half is loaded, so splitTwoByOne can find and re-stamp its partner. */
    private static boolean twoByOnePartnersLoaded(ServerLevel level, HiveLocation location, ChunkPos half) {
        for (Direction face : Direction.Plane.HORIZONTAL) {
            var next = new ChunkPos(half.x + face.getStepX(), half.z + face.getStepZ());
            String id = location.structurePieceByChunk().get(next);
            if (id != null && id.contains("2x1") && !isChunkLoaded(level, next)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Splits a 2x1 straight struck side-on: the struck half becomes the tee/cross, its partner a plain 1x1 straight.
     * The seam is told from an end door by sampling outside the 8x8 door span, where a seam is fully open.
     */
    private static boolean splitTwoByOne(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos struck,
        EnumSet<Direction> existing,
        Direction needed
    ) {
        // Find the seam: an open face whose neighbour is also 2x1 and whose wall is open outside the door span.
        Direction seam = null;
        ChunkPos partner = null;
        for (Direction face : existing) {
            var neighbour = new ChunkPos(struck.x + face.getStepX(), struck.z + face.getStepZ());
            String nid = location.structurePieceByChunk().get(neighbour);
            if (nid == null || !nid.contains("2x1")) {
                continue;
            }
            if (!isChunkLoaded(level, neighbour)) {
                continue; // the partner half is unloaded; the split waits for it
            }
            int y = location.hiveFloorY() + 2;
            BlockPos probe = (face == Direction.NORTH || face == Direction.SOUTH)
                ? new BlockPos(
                    struck.getMinBlockX() + 2,
                    y,
                    face == Direction.NORTH ? struck.getMinBlockZ() : struck.getMaxBlockZ()
                )
                : new BlockPos(
                    face == Direction.WEST ? struck.getMinBlockX() : struck.getMaxBlockX(),
                    y,
                    struck.getMinBlockZ() + 2
                );
            if (level.getBlockState(probe).isAir()) {
                seam = face;
                partner = neighbour;
                break;
            }
        }
        if (seam == null) {
            return false; // couldn't identify the pair - leave it alone rather than guess
        }
        var desired = EnumSet.copyOf(existing);
        desired.add(needed);
        if (!restampHallway(level, registry, location, struck, desired)) {
            return false;
        }
        // The partner becomes a plain straight along the old axis: seam side (toward the new junction) + its far end.
        var partnerDesired = EnumSet.of(seam, seam.getOpposite());
        if (!restampHallway(level, registry, location, partner, partnerDesired)) {
            Alien.LOGGER.warn("Hive: split a 2x1 at {} but could not re-stamp its partner half at {}.", struck, partner);
        }
        return true;
    }

    /**
     * Which faces of this chunk have an open doorway, read from the world. Open means passable (water, lava and resin
     * web count), or a flooded doorway reads as closed and gets re-stamped forever.
     */
    private static EnumSet<Direction> openDoorFaces(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        var faces = EnumSet.noneOf(Direction.class);
        if (!isChunkLoaded(level, chunk)) {
            return faces; // unreadable without loading it; every caller treats empty as "couldn't read"
        }
        int y = location.hiveFloorY() + 2;
        int cx = chunk.getMinBlockX() + 8;
        int cz = chunk.getMinBlockZ() + 8;
        // A hub's wall is inset behind a structure_void margin that the carve leaves as air, so its edge cell reads
        // open
        // on every side; probe a few blocks in. Hallway doors run to the edge, so one cell is enough there.
        var pieceId = location.structurePieceByChunk().get(chunk);
        int depth = pieceId != null && pieceId.contains("hub") ? HUB_FACE_PROBE_DEPTH : 1;
        if (isDoorwayOpen(level, new BlockPos(cx, y, chunk.getMinBlockZ()), Direction.SOUTH, depth)) {
            faces.add(Direction.NORTH);
        }
        if (isDoorwayOpen(level, new BlockPos(cx, y, chunk.getMaxBlockZ()), Direction.NORTH, depth)) {
            faces.add(Direction.SOUTH);
        }
        if (isDoorwayOpen(level, new BlockPos(chunk.getMinBlockX(), y, cz), Direction.EAST, depth)) {
            faces.add(Direction.WEST);
        }
        if (isDoorwayOpen(level, new BlockPos(chunk.getMaxBlockX(), y, cz), Direction.WEST, depth)) {
            faces.add(Direction.EAST);
        }
        return faces;
    }

    /** How many cells in from the edge a hub face must be passable to count as open (hub walls sit 1-3 deep there). */
    private static final int HUB_FACE_PROBE_DEPTH = 4;

    /** Whether {@code depth} cells from {@code edge} going {@code inward} are all passable. */
    private static boolean isDoorwayOpen(ServerLevel level, BlockPos edge, Direction inward, int depth) {
        for (int i = 0; i < depth; i++) {
            if (!isDoorwayOpen(level, edge.relative(inward, i))) {
                return false;
            }
        }
        return true;
    }

    /** Open means passable, not empty: air, water, lava and resin web all count. */
    private static boolean isDoorwayOpen(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);

        return state.isAir() || !state.getFluidState().isEmpty() || state.canBeReplaced();
    }

    /** Re-stamps {@code chunk} with the 1x1 hallway whose doors (under some rotation) equal {@code desired}. */
    private static boolean restampHallway(
        ServerLevel level,
        HivePieceRegistry registry,
        HiveLocation location,
        ChunkPos chunk,
        EnumSet<Direction> desired
    ) {
        if (!isChunkLoaded(level, chunk)) {
            return false; // never stamp into an unloaded chunk; every caller already handles false
        }
        // No hallway piece has fewer than two doors; every caller handles false.
        if (desired.size() < 2) {
            return false;
        }

        String want;
        if (desired.size() == 4) {
            want = "hallway_cross";
        } else if (desired.size() == 3) {
            want = "hallway_tee";
        } else {
            var it = desired.iterator();
            want = (it.next().getOpposite() == it.next()) ? "hallway_straight" : "hallway_corner";
        }
        for (HivePiece piece : registry.piecesWithDoorType("avp_alien:hive_door", location.lineageVariantOrNull())) {
            if (!piece.id().getPath().contains(want) || piece.footprintChunksX() != 1 || piece.footprintChunksZ() != 1) {
                continue;
            }
            for (Rotation rotation : Rotation.values()) {
                var faces = EnumSet.noneOf(Direction.class);
                for (DoorwaySocket ds : piece.socketsRotated(rotation)) {
                    faces.add(ds.facing());
                }
                if (!faces.equals(desired)) {
                    continue;
                }
                var templateOpt = level.getServer().getStructureManager().get(piece.id());
                if (templateOpt.isEmpty()) {
                    return false;
                }
                var template = templateOpt.get();
                var size = template.getSize();
                var correction = switch (rotation) {
                    case CLOCKWISE_90 -> new BlockPos(size.getZ() - 1, 0, 0);
                    case CLOCKWISE_180 -> new BlockPos(size.getX() - 1, 0, size.getZ() - 1);
                    case COUNTERCLOCKWISE_90 -> new BlockPos(0, 0, size.getX() - 1);
                    default -> BlockPos.ZERO;
                };
                var placeAt = new BlockPos(
                    chunk.getMinBlockX() + correction.getX(),
                    location.hiveFloorY(),
                    chunk.getMinBlockZ() + correction.getZ()
                );
                // The same settings as every other stamp: dry interiors, unbreakable or protected blocks kept, and
                // what it overwrites salvaged first.
                var settings = new StructurePlaceSettings()
                    .setRotation(rotation)
                    .setIgnoreEntities(true)
                    .setLiquidSettings(net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings.IGNORE_WATERLOGGING)
                    .addProcessor(JigsawReplacementProcessor.INSTANCE)
                    .addProcessor(HiveStructurePlacer.KEEP_PROTECTED);
                com.alien.common.gameplay.hive.structure.carve.HiveSalvage.sweepBeforeStamp(
                    level,
                    location,
                    template.getBoundingBox(settings, placeAt),
                    com.alien.common.gameplay.hive.structure.carve.HiveSalvage.writtenCells(template, settings, placeAt)
                );
                if (!template.placeInWorld(level, placeAt, placeAt, settings, net.minecraft.util.RandomSource.create(), 2)) {
                    return false;
                }
                // Strain piece NBTs carry a normal resin vent: retint the stamp as HiveStructurePlacer does.
                HiveStrainNormalisation.normalise(level, location, template.getBoundingBox(settings, placeAt));
                // Every face of the new piece is open on purpose now; a seal left on one would make upkeep wall the
                // passage back up as a "hole".
                for (Direction face : desired) {
                    location.unsealDoorway(chunk, face, DOOR_SIZE);
                }
                location.assignStructure(chunk, HiveStructureRole.HALLWAY, piece.id().toString());
                // The repair list follows the new piece: left on the old one, the next repair stamped the old hallway
                // (or the whole 2x1) back over the junction and closed it.
                location.recordBuiltPlacement(chunk, piece.id().toString(), rotation);
                return true;
            }
        }
        return false;
    }

    /** An open socket in the chunk this one faces that opens straight back with the same door type (a head-on meet). */
    private static FrontierSocket findAlignedSocket(FrontierSocket socket, Set<FrontierSocket> frontier, Set<FrontierSocket> handled) {
        var faced = growthChunk(socket);
        var back = socket.facing().getOpposite();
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
     * How far into a hub the side doorway carve may cut. Hub walls are inset from the chunk edge (the edge column is
     * structure_void) and run 1-9 blocks deep across the 8-wide span; a line that reaches no open interior within this
     * depth is left alone rather than tunnelled.
     */
    private static final int HUB_DOOR_CARVE_DEPTH = 10;

    /**
     * Carves an 8-wide doorway into {@code side} of a hub chunk, centred on the chunk wall. Each line of cells, from
     * the walking row (two above the hive floor, the hub's floor being two thick) to the top of the 8-high opening, is
     * cut inward from the chunk edge through the hub's wall until it meets the open interior; the floor is left alone.
     * Every cut cell is recorded in HiveLocation.openedDoorCells so a later re-stamp of the hub (which still has the
     * wall) clears it again and upkeep does not report it as a hole.
     */
    private static void carveDoorway(ServerLevel level, HiveLocation location, ChunkPos chunk, Direction side) {
        if (!isChunkLoaded(level, chunk)) {
            return; // never cut into an unloaded chunk; callers check first, this is the backstop
        }
        // Opened on purpose: drop any seal here, or upkeep would wall it back up.
        location.unsealDoorway(chunk, side, DOOR_SIZE);
        int floorY = location.hiveFloorY();
        int start = (16 - DOOR_SIZE) / 2;
        var inward = side.getOpposite();
        var pos = new BlockPos.MutableBlockPos();
        var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        for (int along = start; along < start + DOOR_SIZE; along++) {
            for (int y = floorY + 2; y < floorY + DOOR_SIZE; y++) {
                int edgeX;
                int edgeZ;
                switch (side) {
                    case NORTH -> {
                        edgeX = chunk.getMinBlockX() + along;
                        edgeZ = chunk.getMinBlockZ();
                    }
                    case SOUTH -> {
                        edgeX = chunk.getMinBlockX() + along;
                        edgeZ = chunk.getMaxBlockZ();
                    }
                    case WEST -> {
                        edgeX = chunk.getMinBlockX();
                        edgeZ = chunk.getMinBlockZ() + along;
                    }
                    default -> {
                        edgeX = chunk.getMaxBlockX();
                        edgeZ = chunk.getMinBlockZ() + along;
                    }
                }
                carveDoorLine(level, location, pos, edgeX, y, edgeZ, inward, air);
            }
        }
    }

    /**
     * Cuts one line of a hub side doorway: finds how deep the wall runs (solid cells, then the first passable cell
     * behind them), and only if open interior lies within {@link #HUB_DOOR_CARVE_DEPTH} clears the solid cells before
     * it. A protected block stops the line.
     */
    private static void carveDoorLine(
        ServerLevel level,
        HiveLocation location,
        BlockPos.MutableBlockPos pos,
        int edgeX,
        int y,
        int edgeZ,
        Direction inward,
        net.minecraft.world.level.block.state.BlockState air
    ) {
        int interiorDepth = -1;
        boolean seenWall = false;
        for (int depth = 0; depth < HUB_DOOR_CARVE_DEPTH; depth++) {
            pos.set(edgeX + inward.getStepX() * depth, y, edgeZ + inward.getStepZ() * depth);
            var state = level.getBlockState(pos);
            if (isDoorwayOpen(level, pos)) {
                if (seenWall) {
                    interiorDepth = depth;
                    break;
                }
                continue; // structure_void margin in front of the wall
            }
            if (HiveBlockProtection.isProtected(level, pos, state)) {
                return;
            }
            seenWall = true;
        }
        if (interiorDepth < 0) {
            return; // already open, or no interior within reach: leave the line as it is
        }
        for (int depth = 0; depth < interiorDepth; depth++) {
            pos.set(edgeX + inward.getStepX() * depth, y, edgeZ + inward.getStepZ() * depth);
            if (isDoorwayOpen(level, pos)) {
                continue;
            }
            clearDoorwayCell(level, location, pos, air);
            location.openedDoorCells().add(pos.asLong()); // upkeep keeps it open
        }
    }

    /**
     * Clears one doorway cell. Protected blocks (bedrock, portal frames, the should-not-be-destroyed tag) are left
     * alone, and anything worth keeping, including container contents, is salvaged into the hive first, as every other
     * carve path does.
     */
    private static void clearDoorwayCell(
        ServerLevel level,
        HiveLocation location,
        BlockPos.MutableBlockPos pos,
        net.minecraft.world.level.block.state.BlockState air
    ) {
        var state = level.getBlockState(pos);
        if (state.isAir() || HiveBlockProtection.isProtected(level, pos, state)) {
            return;
        }
        var cell = pos.immutable();
        com.alien.common.gameplay.hive.structure.carve.HiveSalvage.capture(level, location, cell, state);
        level.setBlock(cell, air, BULK_HIVE_BLOCK_FLAGS);
    }

    /** Walls off a doorway: fills the fixed 8x8 opening (centred on the chunk wall, from the floor up) with resin. */
    private static void capDoorway(ServerLevel level, HiveLocation location, FrontierSocket socket) {
        // The hive's own strain: a seal is not a stamp, so strain normalisation never retints it.
        var resin = HiveStructurePlanner.strainRibbedResin(location).defaultBlockState();
        var chunk = socket.chunk();
        if (!isChunkLoaded(level, chunk)) {
            return; // belt and braces: the seal pass only runs with the whole frontier loaded
        }
        var facing = socket.facing();
        int floorY = location.hiveFloorY();
        int start = (16 - DOOR_SIZE) / 2;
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
     * Whether the router may touch this chunk. The router runs while any one claimed chunk is loaded but works across
     * the whole footprint; touching an unloaded chunk loads or generates it synchronously. Unloaded work is skipped
     * until that part of the hive loads. hasChunk never loads.
     */
    private static boolean isChunkLoaded(ServerLevel level, ChunkPos chunk) {
        return level.hasChunk(chunk.x, chunk.z);
    }

    /** Whether a doorway and the chunk it opens into are both loaded - the two chunks any work on it touches. */
    private static boolean isSocketLoaded(ServerLevel level, FrontierSocket socket) {
        return isChunkLoaded(level, socket.chunk()) && isChunkLoaded(level, growthChunk(socket));
    }

    /**
     * Whether an interior doorway (one the stitch and seal passes act on) is waiting for its chunks to load. The hive
     * is only marked finished once nothing is waiting. Rim entrances are ignored.
     */
    private static boolean hasWaitingInteriorSockets(ServerLevel level, HiveLocation location, ChunkPos center) {
        for (FrontierSocket socket : location.frontierSockets()) {
            if (cheby(growthChunk(socket), center) <= activeExtent && !isSocketLoaded(level, socket)) {
                return true;
            }
        }
        return false;
    }

    private static int cheby(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }
}
