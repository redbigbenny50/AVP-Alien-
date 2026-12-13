package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.JigsawReplacementProcessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

/**
 * Wires the structure system into hive founding: assigns the queen-chamber roles to the core chunks and commissions the
 * chamber's carve. When the chamber exists, {@link #finishFoundingStructure} adds the royal ring (one royal hallway per
 * royal exit) or registers the doorways as sockets for the router to grow from.
 */
public final class HiveStructureFounding {

    private HiveStructureFounding() {}

    /**
     * Establishes the queen chamber and its royal ring at founding. No-op (with a warning) if the queen-chamber piece
     * failed to load or the dimension isn't available. Safe to call once at founding.
     *
     * @param server      the server (to reach the parsed piece registry and structure templates)
     * @param location    the freshly founded location (its core chunks are already claimed by the caller)
     * @param centerChunk the founding center chunk (the chamber's center cell)
     */
    public static void establishQueenChamber(MinecraftServer server, HiveLocation location, ChunkPos centerChunk) {
        var registry = HivePieceRegistry.get(server);
        var chamber = registry.get(HivePieceCatalog.queenChamber(location.lineageVariantOrNull()));
        if (chamber == null) {
            Alien.LOGGER.warn("Queen chamber piece not loaded; founding without structure roles/sockets.");
            return;
        }

        // The chamber footprint is centred on centerChunk; originChunk maps chamber cell (0,0) to a world chunk.
        int halfX = (chamber.footprintChunksX() - 1) / 2;
        int halfZ = (chamber.footprintChunksZ() - 1) / 2;
        var originChunk = new ChunkPos(centerChunk.x - halfX, centerChunk.z - halfZ);

        String pieceId = HivePieceCatalog.queenChamber(location.lineageVariantOrNull()).toString();

        // Roles: center cell -> CENTER (carrying the piece id), every other cell -> PART.
        for (int cx = 0; cx < chamber.footprintChunksX(); cx++) {
            for (int cz = 0; cz < chamber.footprintChunksZ(); cz++) {
                var chunk = new ChunkPos(originChunk.x + cx, originChunk.z + cz);
                boolean isCenter = (cx == halfX && cz == halfZ);
                if (isCenter) {
                    location.assignStructure(chunk, HiveStructureRole.QUEEN_CHAMBER_CENTER, pieceId);
                } else {
                    // PART cells carry the piece id too, or the router (which checks structurePieceByChunk for
                    // occupancy) would route hallways into the queen's chamber.
                    location.assignStructure(chunk, HiveStructureRole.QUEEN_CHAMBER_PART, pieceId);
                }
            }
        }

        ServerLevel level = server.getLevel(location.dimension());
        if (level == null) {
            // No level to stamp into: just register the chamber doorways as open sockets for later.
            Alien.LOGGER.warn(
                "Queen chamber dimension {} not loaded; registering doorways as sockets only.",
                location.dimension().location()
            );
            for (DoorwaySocket doorway : chamber.sockets()) {
                var edgeChunk = new ChunkPos(originChunk.x + doorway.edgeChunkX(), originChunk.z + doorway.edgeChunkZ());
                location.frontierSockets().add(new FrontierSocket(edgeChunk, doorway.facing(), doorway.doorType(), 0, 0));
            }
            return;
        }

        // No queen chamber is ever commissioned above ground: every founding route passes through here and the hive is
        // built from hiveFloorY(), so lower a centre that sits in open air. Nothing is placed yet, so this is free.
        var groundCentre = com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.loweredOrNull(level, location);
        if (groundCentre != null) {
            Alien.LOGGER.warn(
                "Hive ground rule: the queen chamber of {} was about to be built {} blocks above the ground at {} - "
                    + "lowered to {}",
                location.id(),
                location.centerPos().getY() - groundCentre.getY(),
                location.centerPos(),
                groundCentre
            );
            location.setCenterPos(groundCentre);
        }

        // The queen carves her chamber rather than it appearing whole: commission the founding core site, dug outward
        // at her pace and resin-placed by her first drones. The royal ring and sockets wait for completion
        // (finishFoundingStructure). No resin debt on the core: the founding biomass tank already paid for it.
        var site = new com.alien.common.gameplay.hive.structure.carve.CarveSite(
            new PieceMatch(chamber, Rotation.NONE, originChunk),
            null,
            location
        );
        // Start the dig clock at commission, not on the first dig: CarveSiteWork.catchUpFoundingDig settles from
        // nextDigTick, so a core never loaded again would otherwise accrue nothing.
        site.startDigClock(level.getGameTime());

        location.setActiveCarveSite(site);
        Alien.LOGGER.info("Hive: commissioned founding core {} (queen-dug).", site.describe());
    }

    /**
     * The founding tail (royal ring, socket registration, blueprint roll), run once the chamber exists: at carve
     * completion, or at once on the never-wedge fallback. Re-derives the chamber piece and origin from the location.
     */
    public static void finishFoundingStructure(ServerLevel level, HiveLocation location, boolean stampRoyalRing) {
        var server = level.getServer();
        var registry = HivePieceRegistry.get(server);
        var chamber = registry.get(HivePieceCatalog.queenChamber(location.lineageVariantOrNull()));
        if (chamber == null) {
            Alien.LOGGER.warn("Queen chamber piece not loaded at founding completion; no royal ring registered.");
            return;
        }
        var centerChunk = new ChunkPos(location.centerPos());
        int halfX = (chamber.footprintChunksX() - 1) / 2;
        int halfZ = (chamber.footprintChunksZ() - 1) / 2;
        var originChunk = new ChunkPos(centerChunk.x - halfX, centerChunk.z - halfZ);

        // Register the queen chamber for structure upkeep; the founding core never goes through finalizePlacement, so
        // without this it was never repaired or re-stamped after a strain conversion.
        location.recordBuiltPlacement(
            originChunk,
            HivePieceCatalog.queenChamber(location.lineageVariantOrNull()).toString(),
            Rotation.NONE
        );

        // Instant paths (never-wedge fallbacks) stamp a royal hallway on each royal exit now. The carve path registers
        // every doorway as a socket instead, and the router's royal-priority pass commissions the halls as carve sites.
        var random = level.getRandom();
        long currentTick = level.getGameTime();
        int royalsPlaced = 0;
        int socketsRegistered = 0;
        for (DoorwaySocket doorway : chamber.sockets()) {
            var edgeChunk = new ChunkPos(originChunk.x + doorway.edgeChunkX(), originChunk.z + doorway.edgeChunkZ());
            var socket = new FrontierSocket(edgeChunk, doorway.facing(), doorway.doorType(), 0, 0);

            if (
                stampRoyalRing
                    && isRoyalDoor(socket.doorType())
                    && placeRoyalHallway(level, location, registry, socket, random, currentTick)
            ) {
                royalsPlaced++;
            } else {
                // A royal door awaiting the router, a non-royal door, or a blocked stamp: open on the frontier.
                location.frontierSockets().add(socket);
                socketsRegistered++;
            }
        }

        Alien.LOGGER.info(
            "Queen chamber established at {} ({}x{} chunks): {} royal hallways stamped, {} open sockets.",
            centerChunk,
            chamber.footprintChunksX(),
            chamber.footprintChunksZ(),
            royalsPlaced,
            socketsRegistered
        );

        // Roll this hive's blueprint (spaced room goals and per-side exits) and log it. Seeded from the founding chunk,
        // so the same spot gives the same plan.
        int blueprintExtent = 9; // Matches the planner's base footprint radius (19x19).
        var blueprint = HiveBlueprintGenerator.generate(centerChunk, blueprintExtent, centerChunk.toLong());
        Alien.LOGGER.info(
            "Hive blueprint for {} ({} room goals, {} exits):{}",
            centerChunk,
            blueprint.goals().size(),
            blueprint.exits().size(),
            HiveBlueprintGenerator.toAsciiMap(blueprint, centerChunk, blueprintExtent)
        );
    }

    /**
     * The founding never-wedge fallback: stamp the chamber, then run the founding tail. Used by {@code CarveSiteWork}
     * when a founding-core site can't hydrate or resume.
     */
    public static void legacyFoundingFallback(ServerLevel level, HiveLocation location) {
        var server = level.getServer();
        var registry = HivePieceRegistry.get(server);
        var chamber = registry.get(HivePieceCatalog.queenChamber(location.lineageVariantOrNull()));
        if (chamber == null) {
            Alien.LOGGER.warn("Queen chamber piece not loaded; founding fallback cannot stamp the chamber.");
            return;
        }
        var centerChunk = new ChunkPos(location.centerPos());
        int halfX = (chamber.footprintChunksX() - 1) / 2;
        int halfZ = (chamber.footprintChunksZ() - 1) / 2;
        var originChunk = new ChunkPos(centerChunk.x - halfX, centerChunk.z - halfZ);
        stampQueenChamber(level, server, location, originChunk);
        finishFoundingStructure(level, location, true);
    }

    /** Royal-door sockets are the only place a royal hallway attaches (only the core chamber has them). */
    private static boolean isRoyalDoor(String doorType) {
        return doorType != null && doorType.contains("royal");
    }

    /**
     * Picks a random royal-hallway variant that fits {@code socket}, stamps it via the shared placer (which registers
     * its downstream doors as sockets), and claims its chunks. Returns false if none fits or placement failed.
     */
    private static boolean placeRoyalHallway(
        ServerLevel level,
        HiveLocation location,
        HivePieceRegistry registry,
        FrontierSocket socket,
        RandomSource random,
        long currentTick
    ) {
        // Free-chunk test uses structure occupancy, not claims: by carve completion this hive has usually claimed the
        // ring's chunks already. Only chunks with structure, or claimed by a different hive, are off-limits.
        var matches = HivePieceMatcher.matchesFromRegistry(
            socket,
            registry,
            chunk -> {
                if (location.structurePieceByChunk().containsKey(chunk)) {
                    return false; // Already carries a piece of this hive.
                }
                var owner = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
                    .getByChunk(level.dimension(), chunk);
                return owner == null || owner == location; // Unclaimed, or this hive's own plain claim.
            }
        );
        if (matches.isEmpty()) {
            return false;
        }
        var match = matches.get(random.nextInt(matches.size()));
        if (!HiveStructurePlacer.place(level, location, match, socket)) {
            return false;
        }
        for (ChunkPos chunk : match.occupiedChunks()) {
            HiveLocationClaims.claim(level, location, chunk, currentTick);
        }
        return true;
    }

    /**
     * Places the queen-chamber template with its (0,0,0) corner at {@code originChunk}'s min corner and its floor on
     * the hive floor, the same convention {@link HiveStructurePlacer} uses. Rotation NONE; jigsaw blocks become air.
     */
    private static void stampQueenChamber(
        ServerLevel level,
        MinecraftServer server,
        HiveLocation location,
        ChunkPos originChunk
    ) {
        var chamberId = HivePieceCatalog.queenChamber(location.lineageVariantOrNull());
        var templateOpt = server.getStructureManager().get(chamberId);
        if (templateOpt.isEmpty()) {
            Alien.LOGGER.warn("Queen chamber not stamped: template {} not found.", chamberId);
            return;
        }

        var placeAt = new BlockPos(originChunk.getMinBlockX(), location.hiveFloorY(), originChunk.getMinBlockZ());
        // The same settings as every other stamp: dry interiors, and unbreakable or protected blocks left in place.
        var settings = new StructurePlaceSettings()
            .setRotation(Rotation.NONE)
            .setIgnoreEntities(true)
            .setLiquidSettings(net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings.IGNORE_WATERLOGGING)
            .addProcessor(JigsawReplacementProcessor.INSTANCE)
            .addProcessor(HiveStructurePlacer.KEEP_PROTECTED);
        var template = templateOpt.get();
        // Ores and containers in the cells it writes are salvaged first, as for any stamp.
        com.alien.common.gameplay.hive.structure.carve.HiveSalvage.sweepBeforeStamp(
            level,
            location,
            template.getBoundingBox(settings, placeAt),
            com.alien.common.gameplay.hive.structure.carve.HiveSalvage.writtenCells(template, settings, placeAt)
        );
        boolean placed = HiveBuildSuppression.without(
            () -> template.placeInWorld(level, placeAt, placeAt, settings, RandomSource.create(), 2)
        );
        if (!placed) {
            Alien.LOGGER.warn("Queen chamber placement returned false at {}.", placeAt);
        } else {
            // Strain chamber NBTs carry a normal resin vent: retint the stamp as HiveStructurePlacer does.
            HiveStrainNormalisation.normalise(level, location, template.getBoundingBox(settings, placeAt));
        }
        // The pre-stamp sweep cached the chamber's containers before they existed; rebuild the list from the stamp.
        com.alien.common.gameplay.hive.structure.carve.HiveSalvage.invalidate(location);
    }
}
