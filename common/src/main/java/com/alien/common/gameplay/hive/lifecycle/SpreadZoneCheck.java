package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationSpacing;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;

/**
 * Pure decision function: given a queen and a candidate position, tells {@link HiveLocationFoundingService} to found a
 * new lineage, add a location to one of her lineages, or refuse. Checks the surface rule (Rule 0), existing territory
 * and sleeping legacy queens (Rule 1), and the spread zone and location caps (Rule 2).
 */
public final class SpreadZoneCheck {

    /** How far below ground a hive core must sit: one more than the slab band height, so the two can't drift. */
    private static final int MIN_BURIAL_DEPTH =
        com.alien.common.gameplay.hive.structure.HiveStampEviction.SLAB_BAND_BLOCKS + 1;

    /**
     * Shown to players, not just logged, so someone founding near an unwoken legacy hive knows why their queen moves
     * on.
     */
    public static final String LEGACY_SLEEPER_REASON =
        "Old echoes still linger - the hive returns to its search";

    private SpreadZoneCheck() {}

    public static SpreadZoneResult evaluate(Xenomorph queen, BlockPos position) {
        return evaluate(queen, position, false);
    }

    /**
     * As {@link #evaluate(Xenomorph, BlockPos)}, but {@code operatorOverride} waives Rule 0 (the surface rule) for
     * {@code /avp hive skip settlement}. Rule 1 (other hives' territory) still applies, and the result is a surface
     * hive with no dug chamber.
     */
    public static SpreadZoneResult evaluate(Xenomorph queen, BlockPos position, boolean operatorOverride) {
        return evaluate(queen, position, operatorOverride, false);
    }

    /**
     * @param probe true for the anchor picker's "would this be allowed" question: it records no refusal and never runs
     *              the cover probe, so asking has no side effects
     */
    private static SpreadZoneResult evaluate(
        Xenomorph queen,
        BlockPos position,
        boolean operatorOverride,
        boolean probe
    ) {
        var dimension = queen.level().dimension();
        var candidateChunk = new ChunkPos(position);

        // Rule 0: a hive isn't founded in the open. Blocked makes HiveManager re-pick a weighted-Y anchor and send her
        // digging, so it self-heals. End-style hives are exempt (only void below); ceiling dimensions like the Nether
        // measure "open" as a shelf with clear air above, via DimensionHiveProfiles.
        if (
            queen.level() instanceof net.minecraft.server.level.ServerLevel serverLevel
                && !com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel)
        ) {
            var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
            // Both open-to-world and depth are asked. canSeeSky reads sky light, and an unloaded chunk has none (it
            // reads
            // as full sky), so open-to-world is only asked of a loaded chunk; settlement asks again once she stands in
            // it. The shelf test would load the chunk to read its blocks, which this must never do. Exempt: flat worlds
            // (every position fails both), the found-where-standing config, and build-free
            // found-in-place. Rule 1 still runs in every case.
            // Build-free waives it whichever way she founds: she never carves, so she settles in open space (a
            // cavern, a room, a courtyard) by design, and sending her into rock left her hive unable to start.
            var foundsWhereStanding = com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager
                .foundsWhereStanding()
                || com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();

            if (
                !operatorOverride && !foundsWhereStanding && !isFlatWorld(serverLevel)
                    && (serverLevel.hasChunkAt(position)
                        && com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isOpenToWorld(serverLevel, profile, position)
                        || isTooShallow(serverLevel, profile, position))
            ) {
                // A probe only reads what is already known: the cached cover answer, never a new probe or a refusal.
                if (probe) {
                    var noCoverKnown = Boolean.TRUE.equals(NO_COVER_BY_AREA.get(CoverArea.of(serverLevel, position)));
                    if (!(queen.getSurfaceFoundingAttempts() >= SURFACE_FOUNDING_GRACE_ATTEMPTS && noCoverKnown)) {
                        return new SpreadZoneResult.Blocked("position " + position + " is open to the world");
                    }
                }
                // A world with no cover anywhere must not make her wander forever: after
                // SURFACE_FOUNDING_GRACE_ATTEMPTS refusals AND no cover nearby, allow a surface founding. Both are
                // needed, so bad luck in a normal world doesn't surface-found and a flat world still searches first.
                // Rule 1 still applies.
                if (
                    !(queen.getSurfaceFoundingAttempts() >= SURFACE_FOUNDING_GRACE_ATTEMPTS
                        && worldHasNoCover(serverLevel, position))
                ) {
                    queen.recordSurfaceFoundingRefusal();
                    return new SpreadZoneResult.Blocked(
                        "position " + position
                            + " is open to the world - a hive is founded underground, not on the surface"
                            + " (attempt " + queen.getSurfaceFoundingAttempts()
                            + " of " + SURFACE_FOUNDING_GRACE_ATTEMPTS + ")"
                    );
                }

                // Log once per queen, not per attempt; repeats buried everything else in the log.
                if (SURFACE_FOUNDING_ANNOUNCED.add(queen.getUUID())) {
                    com.alien.Alien.LOGGER.info(
                        "Hive: {} has been refused {} times and this world has no cover - allowing a surface founding at {}",
                        queen.getUUID(),
                        queen.getSurfaceFoundingAttempts(),
                        position
                    );
                }
            }
        }

        // Rule 1: never settle on top of an existing location's territory (any lineage, any variant).
        var occupant = HiveLocationRegistry.INSTANCE.getByChunk(dimension, candidateChunk);
        if (occupant != null) {
            return new SpreadZoneResult.Blocked(
                "chunk " + candidateChunk + " is already claimed by location " + occupant.id()
            );
        }

        var queenVariant = queen.getVariant();
        var config = HiveLocationRegistry.INSTANCE.config();
        if (
            !HiveLocationSpacing.isFarEnoughFromExistingLocations(
                dimension,
                candidateChunk,
                config.minimumHiveLocationDistanceChunks()
            )
        ) {
            return new SpreadZoneResult.Blocked(
                "chunk " + candidateChunk + " is too close to an existing hive location"
            );
        }

        // A sleeping legacy queen reserves her ground although she owns no location yet, so a new hive can't found on
        // it. Only in a world converted from the old mod, and skipped once its legacy data has been purged, which
        // covers sleepers in unloaded chunks too.
        var legacyLive = queen.level().getServer() != null
            && com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData
                .getOrCreate(queen.level().getServer())
                .isSomeAnd(data -> data.legacyDetected() && !data.legacyPurged());

        if (legacyLive && queen.level() instanceof net.minecraft.server.level.ServerLevel sleeperLevel) {
            var reserveRadius = config.minimumHiveLocationDistanceChunks() * 16.0;
            var sleeperProbe = candidateChunk.getMiddleBlockPosition(queen.blockPosition().getY());
            for (var sleeper : sleepers(sleeperLevel)) {
                if (
                    Math.abs(sleeper.getX() - sleeperProbe.getX()) <= reserveRadius
                        && Math.abs(sleeper.getY() - sleeperProbe.getY()) <= reserveRadius
                        && Math.abs(sleeper.getZ() - sleeperProbe.getZ()) <= reserveRadius
                ) {
                    return new SpreadZoneResult.Blocked(LEGACY_SLEEPER_REASON);
                }
            }
        }

        var maxSpread = config.maxLineageSpreadChunks();

        // Rule 2: this queen's lineage memberships (same variant and dimension).
        ResourceLocation ownLineageInRange = null;
        for (var factionId : Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            if (lineage.variant() != queenVariant || !lineage.dimension().equals(dimension)) {
                continue;
            }
            if (isWithinSpreadZone(lineage, candidateChunk, maxSpread)) {
                // Location cap: maxLocationsPerLineage, or the tighter of that and the empress cap. A full lineage
                // makes her found a new lineage right here instead of being blocked (which would push her out of the
                // spread zone by accident); under the cap she founds a daughter location as normal.
                var cap = lineage.empressId() != null
                    ? Math.min(config.maxLocationsUnderEmpress(), config.maxLocationsPerLineage())
                    : config.maxLocationsPerLineage();
                if (lineage.activeLocationCount() >= cap) {
                    return newLineageOrBlocked(queen, position);
                }
                ownLineageInRange = factionId;
                break;
            }
        }

        if (ownLineageInRange != null) {
            return new SpreadZoneResult.NewLocation(ownLineageInRange);
        }

        // Rule 3: outside all her own lineages' spread zones. Inside another same-variant lineage's zone that is under
        // its cap, she is adopted into the nearest such lineage and founds a daughter location of it; if every covering
        // lineage is full she founds a rival lineage here as an invader (spacing still applies); otherwise a fresh
        // lineage.
        ResourceLocation nearestAdopter = null;
        var nearestAdopterDistance = Integer.MAX_VALUE;
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            if (lineage.variant() != queenVariant || !lineage.dimension().equals(dimension)) {
                continue;
            }
            if (!isWithinSpreadZone(lineage, candidateChunk, maxSpread)) {
                continue;
            }
            var cap = lineage.empressId() != null
                ? Math.min(config.maxLocationsUnderEmpress(), config.maxLocationsPerLineage())
                : config.maxLocationsPerLineage();
            if (lineage.activeLocationCount() >= cap) {
                continue; // this lineage is full, so it can't adopt her
            }
            var distance = nearestLocationDistance(lineage, candidateChunk);
            if (distance < nearestAdopterDistance) {
                nearestAdopterDistance = distance;
                nearestAdopter = factionId;
            }
        }

        if (nearestAdopter != null) {
            return new SpreadZoneResult.NewLocation(nearestAdopter); // adopted as a daughter location
        }

        // Covered only by full lineages (an invader) or by none (fresh ground): found a new lineage here. The spacing
        // gate above already ran, so an invader still can't overlap a hive.
        return newLineageOrBlocked(queen, position);
    }

    /**
     * A new lineage keeps its distance from other networks (minLineageSpacingChunks). Asked here rather than only at
     * founding, so a refusal sends her to re-pick an anchor instead of retrying the same spot forever.
     */
    private static SpreadZoneResult newLineageOrBlocked(Xenomorph queen, BlockPos position) {
        if (HiveLocationFoundingService.isTooCloseToAnotherLineage(queen.level(), position)) {
            return new SpreadZoneResult.Blocked("position " + position + " is too close to another lineage");
        }
        return new SpreadZoneResult.NewLineage();
    }

    /** As {@link #wouldAllow(Xenomorph, ChunkPos)}, but probes an explicit position rather than the queen's own Y. */
    public static boolean wouldAllow(Xenomorph queen, BlockPos probe) {
        return !(evaluate(queen, probe, false, true) instanceof SpreadZoneResult.Blocked);
    }

    /**
     * Whether {@link #evaluate} would allow founding in {@code chunk} (chunk centre at the queen's Y). The anchor
     * picker uses it to skip spots founding is known to refuse. It can't see everything settlement checks (the open sky
     * of an unloaded chunk, the depth she settles at), so settlement still has the final say. No side effects.
     */
    public static boolean wouldAllow(Xenomorph queen, ChunkPos chunk) {
        var probe = chunk.getMiddleBlockPosition(queen.blockPosition().getY());
        return !(evaluate(queen, probe, false, true) instanceof SpreadZoneResult.Blocked);
    }

    /** Chebyshev chunk distance from {@code candidate} to the NEAREST location centre in {@code lineage}. */
    private static int nearestLocationDistance(LineageFactionData lineage, ChunkPos candidate) {
        var best = Integer.MAX_VALUE;
        for (var location : lineage.locationsById().values()) {
            best = Math.min(best, chunkDistance(location, candidate));
        }
        return best;
    }

    private static boolean isWithinSpreadZone(LineageFactionData lineage, ChunkPos candidate, int maxSpread) {
        for (var location : lineage.locationsById().values()) {
            if (chunkDistance(location, candidate) <= maxSpread) {
                return true;
            }
        }
        return false;
    }

    private static int chunkDistance(HiveLocation location, ChunkPos other) {
        var locationChunk = new ChunkPos(location.centerPos());
        var dx = Math.abs(locationChunk.x - other.x);
        var dz = Math.abs(locationChunk.z - other.z);
        // Chebyshev distance: the spread zone is a square.
        return Math.max(dx, dz);
    }

    /**
     * Surface refusals tolerated before a coverless world may have a surface hive. Low on purpose: in a world with
     * cover she finds it long before that.
     */
    private static final int SURFACE_FOUNDING_GRACE_ATTEMPTS = 2;

    /** Queens that have already logged a surface founding. Not saved: one line per queen per run. */
    private static final java.util.Set<java.util.UUID> SURFACE_FOUNDING_ANNOUNCED =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** How far up from each sampled column to look for anything solid, in blocks. */
    private static final int COVER_PROBE_HEIGHT = 48;

    /** How far out to sample, so one open clearing in a normal world can't pass for a flat world. */
    private static final int COVER_PROBE_RADIUS = 32;

    /**
     * Cached cover answers (true: no cover) per area of 4 x 4 chunks, about the probe's own reach: the probe is
     * expensive, and its answer is about the land around a site, not the whole dimension. Cached per dimension, one
     * island over a void (or one deep cave) settled the answer for every queen in it. Not saved; cleared when the
     * server stops.
     */
    private static final java.util.Map<CoverArea, Boolean> NO_COVER_BY_AREA = new java.util.concurrent.ConcurrentHashMap<>();

    private record CoverArea(
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,
        int x,
        int z
    ) {

        static CoverArea of(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
            return new CoverArea(level.dimension(), pos.getX() >> 6, pos.getZ() >> 6);
        }
    }

    /**
     * Whether this position is too near the top of the world for a hive, measured from sea level rather than the
     * ground: the ceiling is sea level minus {@link #MIN_BURIAL_DEPTH} (y 46 at vanilla's 63), above the y 40 the
     * anchor band targets. Ground-relative depth would accept a hive dug into a mountainside.
     */
    private static boolean isTooShallow(
        net.minecraft.server.level.ServerLevel level,
        com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.Profile profile,
        BlockPos position
    ) {
        if (profile.surfaceMode() != com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.SurfaceMode.SKY_SURFACE) {
            return false; // a ceiling dimension has no meaningful sea level; the shelf test covers it
        }

        return position.getY() > level.getSeaLevel() - MIN_BURIAL_DEPTH;
    }

    /**
     * Rule 0 asked of a position alone (not open to the world, below the sea-level depth line), so convoy daughters
     * ({@code DaughterHiveSiting}) get the same test as queens on foot. Flat worlds always pass.
     *
     * @param level    the level
     * @param position the candidate hive centre
     * @return true if a hive must not be founded here
     */
    public static boolean isUnfitFoundingSite(net.minecraft.server.level.ServerLevel level, BlockPos position) {
        // Flat worlds pass here, once, so no caller has to remember to skip it.
        if (isFlatWorld(level)) {
            return false;
        }

        // Below the terrain floor (a height mod's void under bedrock) is never a site.
        if (position.getY() <= com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level)) {
            return true;
        }

        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(level);
        return com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isOpenToWorld(level, profile, position)
            || isTooShallow(level, profile, position);
    }

    /** Whether this dimension is generated flat. Not cached; see the body. */
    public static boolean isFlatWorld(net.minecraft.server.level.ServerLevel level) {
        // Not cached: a per-dimension-id cache outlived its world, so a superflat opened after a normal world in the
        // same session was treated as normal. The instanceof is cheap.
        return level.getChunkSource().getGenerator() instanceof net.minecraft.world.level.levelgen.FlatLevelSource;
    }

    /**
     * Whether this world has no cover anywhere near her: samples a wide spread of columns, so a meadow in a normal
     * world still finds a hill or a cave roof while a superflat finds nothing. Only reached after the refusal grace.
     */
    private static boolean worldHasNoCover(net.minecraft.server.level.ServerLevel level, BlockPos around) {
        // A dimension with a roof always has cover; probing from on top of the Nether roof would wrongly say none and
        // cache it for that area.
        if (level.dimensionType().hasCeiling()) {
            return false;
        }
        // No room to dig counts as no cover too: Rule 0 also refuses for depth. That is about this position, not the
        // world, so it is not cached.
        if (around.getY() - com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) < MIN_BURIAL_DEPTH) {
            return true;
        }
        var area = CoverArea.of(level, around);
        var cached = NO_COVER_BY_AREA.get(area);
        if (cached != null) {
            return cached;
        }
        var answer = probeForCover(level, around);
        if (answer == null) {
            return false; // nothing around her is loaded: unknown, so keep the rule and ask again later
        }
        // Both answers are kept for this area only (see NO_COVER_BY_AREA), so the probe path's "no cover known" can be
        // true again: open spots in a coverless area are accepted after the grace, as before.
        NO_COVER_BY_AREA.put(area, answer);
        return answer;
    }

    /** Clears the per-world caches when the server stops, so the next world starts fresh. */
    public static void clear() {
        NO_COVER_BY_AREA.clear();
        SURFACE_FOUNDING_ANNOUNCED.clear();
        sleeperDimension = null;
        sleeperTick = Long.MIN_VALUE;
        sleeperPositions = java.util.List.of();
    }

    private static @org.jetbrains.annotations.Nullable net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> sleeperDimension;

    private static long sleeperTick = Long.MIN_VALUE;

    private static java.util.List<BlockPos> sleeperPositions = java.util.List.of();

    /**
     * Where the loaded sleeping legacy queens are, found once per tick per dimension. The anchor search asks this for
     * thousands of candidates in one go, and an entity search per candidate was the cost of it.
     */
    private static java.util.List<BlockPos> sleepers(net.minecraft.server.level.ServerLevel level) {
        var now = level.getGameTime();
        if (now != sleeperTick || !level.dimension().equals(sleeperDimension)) {
            var found = new java.util.ArrayList<BlockPos>();
            for (var entity : level.getAllEntities()) {
                if (
                    entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen sleeper
                        && sleeper.isLegacyDormant()
                ) {
                    found.add(sleeper.blockPosition());
                }
            }
            sleeperPositions = found;
            sleeperTick = now;
            sleeperDimension = level.dimension();
        }
        return sleeperPositions;
    }

    /**
     * True for no cover, false for cover, null when no sampled column was loaded. Cover is anything solid above her, or
     * solid ground deep enough to dig a hive into below her (a normal world's stone; a void or sky world has none).
     * Leaves don't render solid, so an open forest or plain reads as covered only through what lies underneath.
     */
    private static @org.jetbrains.annotations.Nullable Boolean probeForCover(
        net.minecraft.server.level.ServerLevel level,
        BlockPos around
    ) {
        var sampled = 0;
        var step = 8;
        for (var dx = -COVER_PROBE_RADIUS; dx <= COVER_PROBE_RADIUS; dx += step) {
            for (var dz = -COVER_PROBE_RADIUS; dz <= COVER_PROBE_RADIUS; dz += step) {
                var probe = new BlockPos.MutableBlockPos();
                if (level.getChunkSource().hasChunk((around.getX() + dx) >> 4, (around.getZ() + dz) >> 4)) {
                    for (var dy = MIN_BURIAL_DEPTH; dy < MIN_BURIAL_DEPTH + 8; dy++) {
                        probe.set(around.getX() + dx, around.getY() - dy, around.getZ() + dz);
                        if (level.isOutsideBuildHeight(probe.getY())) {
                            break;
                        }
                        sampled++;
                        if (level.getBlockState(probe).isSolidRender(level, probe)) {
                            return false; // diggable ground under her: this world has cover
                        }
                    }
                }
                for (var dy = 1; dy <= COVER_PROBE_HEIGHT; dy++) {
                    probe.set(around.getX() + dx, around.getY() + dy, around.getZ() + dz);
                    if (level.isOutsideBuildHeight(probe.getY())) {
                        break;
                    }
                    if (!level.getChunkSource().hasChunk(probe.getX() >> 4, probe.getZ() >> 4)) {
                        break; // never force-load a chunk for this
                    }
                    sampled++;
                    if (level.getBlockState(probe).isSolidRender(level, probe)) {
                        return false; // something up there: this world has cover
                    }
                }
            }
        }
        return sampled > 0 ? Boolean.TRUE : null;
    }
}
