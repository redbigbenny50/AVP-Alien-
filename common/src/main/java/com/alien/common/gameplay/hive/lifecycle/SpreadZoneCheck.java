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
            // Both open-to-world and depth are asked: canSeeSky uses MOTION_BLOCKING, so leaves and water hide the sky.
            // Exempt: flat worlds (every position fails both), the found-where-standing config, and build-free
            // found-in-place. Rule 1 still runs in every case.
            var foundsWhereStanding = com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager
                .foundsWhereStanding()
                || com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced();

            if (
                !operatorOverride && !foundsWhereStanding && !isFlatWorld(serverLevel)
                    && (com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isOpenToWorld(serverLevel, profile, position)
                        || isTooShallow(serverLevel, profile, position))
            ) {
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
        // it. Skipped once the world's legacy data has been purged, which covers sleepers in unloaded chunks too.
        var legacyRetired = queen.level().getServer() != null
            && com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData
                .getOrCreate(queen.level().getServer())
                .isSomeAnd(com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData::legacyPurged);

        if (!legacyRetired && queen.level() instanceof net.minecraft.server.level.ServerLevel sleeperLevel) {
            var reserveRadius = config.minimumHiveLocationDistanceChunks() * 16.0;
            var sleeper = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.dormantLegacyQueensIn(
                sleeperLevel,
                new net.minecraft.world.phys.AABB(candidateChunk.getMiddleBlockPosition(queen.blockPosition().getY()))
                    .inflate(reserveRadius)
            );
            if (!sleeper.isEmpty()) {
                return new SpreadZoneResult.Blocked(LEGACY_SLEEPER_REASON);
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
                    return new SpreadZoneResult.NewLineage();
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
        return new SpreadZoneResult.NewLineage();
    }

    /** As {@link #wouldAllow(Xenomorph, ChunkPos)}, but probes an explicit position rather than the queen's own Y. */
    public static boolean wouldAllow(Xenomorph queen, BlockPos probe) {
        return !(evaluate(queen, probe) instanceof SpreadZoneResult.Blocked);
    }

    /**
     * Whether {@link #evaluate} would allow founding in {@code chunk} (chunk centre at the queen's Y). The anchor
     * picker uses it so she never picks a spot founding will refuse and then loops back to the same spot forever.
     */
    public static boolean wouldAllow(Xenomorph queen, ChunkPos chunk) {
        var probe = chunk.getMiddleBlockPosition(queen.blockPosition().getY());
        return !(evaluate(queen, probe) instanceof SpreadZoneResult.Blocked);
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
     * Cached "no cover" answer per dimension: it is a property of the world, not the position, and the probe is
     * expensive. Not saved, so it is re-derived once per dimension per server run.
     */
    private static final java.util.Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, Boolean> NO_COVER_BY_DIMENSION =
        new java.util.concurrent.ConcurrentHashMap<>();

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
        // cache it for the whole dimension.
        if (level.dimensionType().hasCeiling()) {
            return false;
        }
        var cached = NO_COVER_BY_DIMENSION.get(level.dimension());
        if (cached != null) {
            return cached;
        }
        var answer = probeForCover(level, around);
        NO_COVER_BY_DIMENSION.put(level.dimension(), answer);
        return answer;
    }

    private static boolean probeForCover(net.minecraft.server.level.ServerLevel level, BlockPos around) {
        // No room to dig counts as no cover too: Rule 0 also refuses for depth, and a default flat world has no column
        // MIN_BURIAL_DEPTH deep above its terrain floor (HiveWorldHeight, not the build floor).
        if (around.getY() - com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) < MIN_BURIAL_DEPTH) {
            return true;
        }

        var step = 8;
        for (var dx = -COVER_PROBE_RADIUS; dx <= COVER_PROBE_RADIUS; dx += step) {
            for (var dz = -COVER_PROBE_RADIUS; dz <= COVER_PROBE_RADIUS; dz += step) {
                var probe = new BlockPos.MutableBlockPos();
                for (var dy = 1; dy <= COVER_PROBE_HEIGHT; dy++) {
                    probe.set(around.getX() + dx, around.getY() + dy, around.getZ() + dz);
                    if (level.isOutsideBuildHeight(probe.getY())) {
                        break;
                    }
                    if (!level.getChunkSource().hasChunk(probe.getX() >> 4, probe.getZ() >> 4)) {
                        break; // never force-load a chunk for this
                    }
                    if (level.getBlockState(probe).isSolidRender(level, probe)) {
                        return false; // something up there: this world has cover
                    }
                }
            }
        }
        return true;
    }
}
