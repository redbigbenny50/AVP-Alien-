package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.growth.BiomassIncome;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

/**
 * Resolves {@link HiveParty.SurfaceSpawn} parties on {@code HiveLocationLoadedTickTask}'s 20-tick cadence. At night it
 * re-evaluates the {@link HiveParty.EconomyBias} against current biomass and, while {@code EXPAND}, claims the chunk a
 * member stands in (same gates as every claim path). At day the survivors refund to reserves, a resin patch is left, a
 * vent drop is rolled (35% by default; the hive's first surface vent is guaranteed) and the party is removed.
 */
public final class SurfacePartyLifecycleTask {

    /**
     * Block flags for bulk hive placement: update clients, no neighbour updates. Neighbour updates make vanilla blocks
     * schedule ticks (leaf decay, sand, water), and a spreading hive once queued hundreds of thousands of them. Vanilla
     * structure generation does the same. Trade-off: fluids no longer flow into fresh carving and sand doesn't fall.
     */
    private static final int BULK_HIVE_BLOCK_FLAGS = net.minecraft.world.level.block.Block.UPDATE_CLIENTS;

    private static final long ECONOMY_RECHECK_INTERVAL_TICKS = 200L; // 10s

    private SurfacePartyLifecycleTask() {}

    public static void run(MinecraftServer server, HiveLocation location, HiveConfig config) {
        if (location.parties().isEmpty()) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        var currentTick = serverLevel.getGameTime();
        // Hive-rhythm day (synthetic in fixed-time dimensions like the Nether, or parties would never resolve).
        var isDay = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isHiveDay(serverLevel);

        var iterator = location.parties().iterator();
        while (iterator.hasNext()) {
            var party = iterator.next();
            if (!(party instanceof HiveParty.SurfaceSpawn surfaceSpawn)) {
                continue;
            }

            if (isDay) {
                resolveAtDawn(serverLevel, location, surfaceSpawn, config);
                iterator.remove();
                continue;
            }

            tickActive(serverLevel, location, surfaceSpawn, config, currentTick);
        }
    }

    private static void tickActive(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveParty.SurfaceSpawn party,
        HiveConfig config,
        long currentTick
    ) {
        if (currentTick - party.lastEconomyCheckTick() < ECONOMY_RECHECK_INTERVAL_TICKS) {
            return;
        }
        party.setLastEconomyCheckTick(currentTick);

        var bias = com.alien.common.util.AlienPredicates.isLocationLowOnBiomass(location)
            ? HiveParty.EconomyBias.HARVEST
            : HiveParty.EconomyBias.EXPAND;
        party.setEconomyBias(bias);

        if (bias != HiveParty.EconomyBias.EXPAND) {
            return;
        }

        var representative = firstLiveMember(serverLevel, party);
        if (representative == null) {
            return;
        }

        tryOpportunisticClaim(serverLevel, location, config, new ChunkPos(representative.blockPosition()), currentTick);
    }

    private static Entity firstLiveMember(ServerLevel serverLevel, HiveParty.SurfaceSpawn party) {
        for (var uuid : party.materializedMembers().keySet()) {
            var entity = serverLevel.getEntity(uuid);
            if (entity != null && entity.isAlive()) {
                return entity;
            }
        }
        return null;
    }

    private static void tryOpportunisticClaim(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveConfig config,
        ChunkPos candidate,
        long currentTick
    ) {
        if (location.claimedChunks().contains(candidate)) {
            return;
        }
        if (!isFrontierAdjacent(location, candidate)) {
            return;
        }
        var centerChunk = new ChunkPos(location.centerPos());
        if (chebyshev(candidate, centerChunk) > com.alien.common.gameplay.hive.config.BuildFreeMode.claimRadiusChunks(location, config)) {
            return;
        }
        var owner = HiveLocationRegistry.INSTANCE.getByChunk(location.dimension(), candidate);
        if (owner != null) {
            return;
        }

        var cost = BiomassIncome.claimCost(location, config);
        if (location.biomass() < cost) {
            return;
        }

        if (HiveLocationClaims.claim(serverLevel, location, candidate, currentTick)) {
            location.setBiomass(location.biomass() - cost);
            Alien.LOGGER.info(
                "Hive: surface party opportunistic claim at {} for location {} (cost {})",
                candidate,
                location.id(),
                cost
            );
        }
    }

    private static boolean isFrontierAdjacent(HiveLocation location, ChunkPos candidate) {
        for (var owned : location.claimedChunks()) {
            var dx = Math.abs(owned.x - candidate.x);
            var dz = Math.abs(owned.z - candidate.z);
            if ((dx == 1 && dz == 0) || (dx == 0 && dz == 1)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a chunk within {@code gap} (Manhattan) of this one already holds a surface vent. Reads the location's own
     * vent records, so no block lookups and no disagreement with the cap's count.
     */
    private static boolean hasSurfaceVentWithinGap(HiveLocation location, ChunkPos candidate, int gap) {
        if (gap <= 0) {
            return false;
        }

        for (var pos : location.ventManager().allVents()) {
            if (!location.ventManager().isKind(pos, com.alien.common.gameplay.hive.vent.VentKind.SURFACE)) {
                continue;
            }

            var ventChunk = new ChunkPos(pos);

            if (ventChunk.equals(candidate)) {
                continue; // the per-chunk cap owns this case
            }

            if (Math.abs(ventChunk.x - candidate.x) + Math.abs(ventChunk.z - candidate.z) <= gap) {
                return true;
            }
        }

        return false;
    }

    private static int chebyshev(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }

    private static void resolveAtDawn(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveParty.SurfaceSpawn party,
        HiveConfig config
    ) {
        // One shared return; see PartyReturn. Surface members were never moved home, so no vent.
        var lastKnownPos = PartyReturn.returnHome(serverLevel, location, party, null);
        var lastKnownChunk = lastKnownPos == null ? null : new ChunkPos(lastKnownPos);

        if (lastKnownChunk != null) {
            maybeDropVentAndResin(serverLevel, location, config, lastKnownChunk, lastKnownPos);
            dropSurfaceResinPatch(serverLevel, location, lastKnownChunk);
        }

        Alien.LOGGER.info("Hive: surface spawn party resolved at dawn for location {}", location.id());
    }

    private static void maybeDropVentAndResin(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveConfig config,
        ChunkPos chunk,
        BlockPos anchor
    ) {
        // Count the surface vents recorded in this chunk (a heightmap test also caught high interior and frontier
        // vents).
        var surfaceVentCount = 0;
        for (var pos : location.ventManager().getVentsWithinChunk(chunk)) {
            if (location.ventManager().isKind(pos, com.alien.common.gameplay.hive.vent.VentKind.SURFACE)) {
                surfaceVentCount++;
            }
        }
        // Checkerboard gap: the per-chunk cap limits vents in one chunk; this limits which chunks may hold any.
        // Manhattan, so vented chunks may touch at corners (distance 2) but not edges (distance 1); Chebyshev would
        // forbid diagonals too.
        if (hasSurfaceVentWithinGap(location, chunk, config.surfacePartyVentChunkGap())) {
            Alien.LOGGER.info(
                "Hive: surface party made NO vent at {} for {} - an adjacent chunk already has one (gap {}).",
                chunk,
                location.id(),
                config.surfacePartyVentChunkGap()
            );
            return;
        }

        if (surfaceVentCount >= config.surfacePartyMaxVentsPerClaim()) {
            Alien.LOGGER.info(
                "Hive: surface party made NO vent at {} for {} - already {} surface vents there (cap {}).",
                chunk,
                location.id(),
                surfaceVentCount,
                config.surfacePartyMaxVentsPerClaim()
            );
            return;
        }

        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            Alien.LOGGER.info(
                "Hive: surface party made NO vent at {} for {} - the location has no lineage variant.",
                chunk,
                location.id()
            );
            return;
        }
        // Priority structure vent (100%, no roll): a profile-tagged structure near the party (Nether: bastion remnants)
        // gets a guaranteed vent as a door for host parties. One per structure, and it ignores the per-claim vent cap.
        var dimensionProfile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
        if (
            dimensionProfile.priorityVentStructures() != null
                && tryPlacePriorityStructureVent(serverLevel, location, chunk, anchor, dimensionProfile)
        ) {
            return;
        }

        // The hive's first surface vent is guaranteed. In the overworld only surface parties make surface vents, and
        // host hunts require one, so a hive without it could never hunt hosts. The roll applies from the second vent
        // on.
        var hasAnySurfaceVent = !location.ventManager()
            .ventsOfKind(com.alien.common.gameplay.hive.vent.VentKind.SURFACE)
            .isEmpty();

        // Roll last, so a bad spot doesn't waste the chance.
        if (hasAnySurfaceVent && serverLevel.random.nextDouble() >= config.surfacePartyVentDropChance()) {
            Alien.LOGGER.info(
                "Hive: surface party made NO vent at {} for {} - lost the {}% drop roll.",
                chunk,
                location.id(),
                (int) (config.surfacePartyVentDropChance() * 100)
            );
            return;
        }

        var variantType = AlienVariantTypes.getFor(variant);

        // Search the whole chunk for a placeable surface column: the centre is often a hillside, a tree or water.
        var ventPos = findSurfaceVentSpot(serverLevel, chunk, anchor, location.lineageVariantOrNull());
        if (ventPos == null) {
            Alien.LOGGER.info(
                "Hive: surface party made NO vent at {} for {} - no sturdy, open surface column anywhere in the chunk.",
                chunk,
                location.id()
            );
            return;
        }

        // Same geometry as every other vent: on the ground surface, webbed on every side touching air, resin creeping
        // round.
        com.alien.common.gameplay.hive.vent.VentPlacement.place(
            serverLevel,
            ventPos,
            variantType,
            com.alien.common.gameplay.hive.vent.VentKind.SURFACE,
            location
        );

        Alien.LOGGER.info("Hive: surface party dropped a SURFACE vent at {} for location {}", ventPos, location.id());
    }

    /**
     * How far in Y a vent column may sit from where the party stood. A surface vent is a doorway, so it must be
     * reachable on foot from the anchor; a spire or cliff top would strand every host-carry at its foot.
     */
    private static final int MAX_VENT_Y_DROP = 5;

    /**
     * Player base protection: neither the scout party ({@code SurfacePartyDispatch}) nor a surface vent may appear
     * where block light exceeds this (sky light doesn't count), or within {@link #VENT_PROTECTED_PLAYER_RADIUS} blocks
     * of a player. All later surface parties come out of surface vents, so block light 8+ keeps them away for good.
     */
    static final int MAX_VENT_BLOCK_LIGHT = 7;

    static final double VENT_PROTECTED_PLAYER_RADIUS = 32.0;

    /** How far out (chunks, chebyshev) a wrapping party looks for a priority structure to vent. */
    private static final int PRIORITY_STRUCTURE_SEARCH_RADIUS_CHUNKS = 3;

    /**
     * The 100% structure vent: searches around the wrap-up chunk for a profile-tagged structure (probing several Y
     * levels; bastions are tall), skips it if a surface vent already sits inside its bounds, and otherwise plants a
     * vent there under the normal vent rules. Returns true only when a vent was placed.
     */
    private static boolean tryPlacePriorityStructureVent(
        ServerLevel serverLevel,
        com.alien.common.gameplay.hive.location.HiveLocation location,
        ChunkPos partyChunk,
        @org.jetbrains.annotations.Nullable BlockPos anchor,
        com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.Profile profile
    ) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return false;
        }
        var nearY = anchor != null ? anchor.getY() : location.centerPos().getY();
        var midY = (profile.depthMinY() + profile.depthMaxY()) / 2;
        int[] probeYs = { nearY, midY, profile.depthMaxY() - 12, profile.depthMinY() + 12 };

        for (var radius = 0; radius <= PRIORITY_STRUCTURE_SEARCH_RADIUS_CHUNKS; radius++) {
            for (var dx = -radius; dx <= radius; dx++) {
                for (var dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }
                    var probeChunk = new ChunkPos(partyChunk.x + dx, partyChunk.z + dz);
                    if (!serverLevel.hasChunk(probeChunk.x, probeChunk.z)) {
                        continue;
                    }

                    net.minecraft.world.level.levelgen.structure.StructureStart hit = null;
                    for (var probeY : probeYs) {
                        var probe = probeChunk.getMiddleBlockPosition(probeY);
                        var start = serverLevel.structureManager()
                            .getStructureWithPieceAt(probe, profile.priorityVentStructures());
                        if (start.isValid()) {
                            hit = start;
                            break;
                        }
                    }
                    if (hit == null) {
                        continue;
                    }

                    // One door per larder: an existing surface vent inside the bounds means it is served; fall through
                    // to the normal roll.
                    var bounds = hit.getBoundingBox();
                    for (var vent : location.ventManager().ventsOfKind(com.alien.common.gameplay.hive.vent.VentKind.SURFACE)) {
                        if (bounds.isInside(vent)) {
                            return false;
                        }
                    }

                    var anchorY = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(
                        serverLevel,
                        profile,
                        probeChunk.getMiddleBlockPosition(0).getX(),
                        probeChunk.getMiddleBlockPosition(0).getZ(),
                        nearY
                    );
                    if (anchorY == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                        continue;
                    }
                    var structureAnchor = new BlockPos(
                        probeChunk.getMiddleBlockPosition(0).getX(),
                        anchorY,
                        probeChunk.getMiddleBlockPosition(0).getZ()
                    );
                    var ventPos = findSurfaceVentSpot(serverLevel, probeChunk, structureAnchor, variant);
                    if (ventPos == null) {
                        continue;
                    }

                    com.alien.common.gameplay.hive.vent.VentPlacement.place(
                        serverLevel,
                        ventPos,
                        AlienVariantTypes.getFor(variant),
                        com.alien.common.gameplay.hive.vent.VentKind.SURFACE,
                        location
                    );
                    Alien.LOGGER.info(
                        "Hive: surface party planted a GUARANTEED structure vent at {} for {} (priority structure at {})",
                        ventPos,
                        location.id(),
                        probeChunk
                    );
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A sturdy, open surface column near where the party stood: rings out from the anchor (a live member's position)
     * and rejects columns more than {@link #MAX_VENT_Y_DROP} off its Y.
     */
    static @org.jetbrains.annotations.Nullable BlockPos findSurfaceVentSpot(
        // package-private: the host-hunt self-vent reuses this
        ServerLevel serverLevel,
        ChunkPos chunk,
        @org.jetbrains.annotations.Nullable BlockPos anchor,
        @org.jetbrains.annotations.Nullable com.alien.common.model.alien.variant.AlienVariant variant
    ) {
        var centre = anchor != null ? anchor : chunk.getMiddleBlockPosition(0);
        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
        var lavaSafety = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.needsLavaSafety(profile, variant);
        for (int radius = 0; radius <= 7; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (radius > 0 && Math.abs(dx) != radius && Math.abs(dz) != radius) {
                        continue;
                    }
                    int x = centre.getX() + dx;
                    int z = centre.getZ() + dz;
                    int y = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(
                        serverLevel,
                        profile,
                        x,
                        z,
                        centre.getY()
                    );
                    if (y == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                        continue;
                    }
                    // Reject a column far off the anchor's Y. Skipped when there is no anchor (legacy callers).
                    if (anchor != null && Math.abs(y - anchor.getY()) > MAX_VENT_Y_DROP) {
                        continue;
                    }
                    var candidate = new BlockPos(x, y, z);
                    // Base protection: block light 8+ or within 32 blocks of a player never gets a vent; see
                    // MAX_VENT_BLOCK_LIGHT.
                    if (serverLevel.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, candidate) > MAX_VENT_BLOCK_LIGHT) {
                        continue;
                    }
                    // Creative-aware: vanilla's hasNearbyAlivePlayer counts creative players, so an admin nearby
                    // blocked the vent.
                    if (
                        com.alien.common.util.AlienPredicates
                            .hasNearbyRealPlayer(serverLevel, x + 0.5, y, z + 0.5, VENT_PROTECTED_PLAYER_RADIUS)
                    ) {
                        continue;
                    }
                    // Lava safety: a non-fireproof strain's doorway never opens beside lava.
                    if (
                        lavaSafety && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(serverLevel, candidate, 2)
                    ) {
                        continue;
                    }
                    var ground = candidate.below();
                    if (!serverLevel.getBlockState(ground).isFaceSturdy(serverLevel, ground, Direction.UP)) {
                        continue;
                    }
                    var state = serverLevel.getBlockState(candidate);
                    // Our own resin is not an obstruction: parties resin the ground they visit, so treating it as one
                    // would block every later vent there.
                    if (
                        !state.isAir()
                            && !state.canBeReplaced()
                            && !state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
                            && !state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS)
                    ) {
                        continue;
                    }
                    return candidate;
                }
            }
        }
        return null;
    }

    private static final int RESIN_PATCH_RADIUS = 5; // blocks around the party's chunk centre

    private static final int RESIN_PATCH_ATTEMPTS = 28; // scatter attempts (~half land on valid ground)

    /**
     * Every surface party leaves a scattered patch of its strain's resin around where it roamed, with a resin node at
     * the centre that keeps spreading (sculk-style) after the party is gone. Runs on every wrap-up; repeat parties
     * thicken it.
     */
    private static void dropSurfaceResinPatch(ServerLevel serverLevel, HiveLocation location, ChunkPos chunk) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }
        var variantType = AlienVariantTypes.getFor(variant);
        var centerBlock = chunk.getMiddleBlockPosition(0);
        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
        var lavaSafety = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.needsLavaSafety(profile, variant);

        // The node at the centre (skipped if the spot is taken; repeat parties thicken the resin around the existing
        // node).
        var centerY = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(
            serverLevel,
            profile,
            centerBlock.getX(),
            centerBlock.getZ(),
            location.centerPos().getY()
        );
        if (centerY == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
            return;
        }
        var nodePos = new BlockPos(centerBlock.getX(), centerY, centerBlock.getZ());
        // Base protection, as for vents and party spawns: no patch at all near a player, and no cell in block light 8+
        // (a lit roof or yard).
        if (
            com.alien.common.util.AlienPredicates.hasNearbyRealPlayer(
                serverLevel,
                nodePos.getX() + 0.5,
                nodePos.getY(),
                nodePos.getZ() + 0.5,
                VENT_PROTECTED_PLAYER_RADIUS
            )
        ) {
            return;
        }
        var nodeGround = nodePos.below();
        if (
            serverLevel.getBlockState(nodePos).isAir()
                && serverLevel.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, nodePos) <= MAX_VENT_BLOCK_LIGHT
                && serverLevel.getBlockState(nodeGround).isFaceSturdy(serverLevel, nodeGround, Direction.UP)
                && !(lavaSafety && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(serverLevel, nodePos, 2))
        ) {
            serverLevel.setBlock(nodePos, variantType.resinNode().get().defaultBlockState(), BULK_HIVE_BLOCK_FLAGS);
        }

        int placed = 0;
        for (int i = 0; i < RESIN_PATCH_ATTEMPTS; i++) {
            int x = centerBlock.getX() + serverLevel.random.nextInt(RESIN_PATCH_RADIUS * 2 + 1) - RESIN_PATCH_RADIUS;
            int z = centerBlock.getZ() + serverLevel.random.nextInt(RESIN_PATCH_RADIUS * 2 + 1) - RESIN_PATCH_RADIUS;
            int y = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(serverLevel, profile, x, z, centerY);
            if (y == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                continue;
            }
            var pos = new BlockPos(x, y, z);
            if (lavaSafety && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(serverLevel, pos, 1)) {
                continue;
            }
            if (serverLevel.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos) > MAX_VENT_BLOCK_LIGHT) {
                continue;
            }
            var ground = pos.below();
            if (
                !serverLevel.getBlockState(pos).isAir()
                    || !serverLevel.getBlockState(ground).isFaceSturdy(serverLevel, ground, Direction.UP)
            ) {
                continue;
            }
            serverLevel.setBlock(pos, variantType.resin().get().defaultBlockState(), BULK_HIVE_BLOCK_FLAGS);
            placed++;
        }
        if (placed > 0) {
            Alien.LOGGER.info(
                "Hive: surface party spread {} resin across the surface at {} for location {}",
                placed,
                chunk,
                location.id()
            );
        }
    }
}
