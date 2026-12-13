package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager;
import com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.structure.HiveStructureRole;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.jetbrains.annotations.Nullable;

/**
 * Gives a convoy-delivered daughter the same founding a queen on foot gets. Spread attempts mint the daughter location
 * on paper at the world generator's ground height (y 64 in dimensions with a ceiling), and the founder convoy makes her
 * established, so she skips the dig and site rules (over an ocean that is the water surface) and never gets a queen
 * chamber. This moves an unfit centre to a legal site in the centre chunk ({@link SpreadZoneCheck#isUnfitFoundingSite},
 * no liquid, lava-safe where needed) and, outside build-free mode, commissions the queen chamber. End hives are
 * skipped; flat worlds and found-where-standing waive the site rules.
 */
public final class DaughterHiveSiting {

    /** How often a candidate daughter is checked. The first check does the work; later ones are a few lookups. */
    private static final int CHECK_INTERVAL_TICKS = 40;

    /** Wait between failed searches, in ticks, so a chunk with no usable site doesn't cost a search every check. */
    private static final long RETRY_BACKOFF_TICKS = 1200L;

    /**
     * Failed searches logged as "retrying" before the log switches to "still looking". She never founds on the surface;
     * she keeps searching every {@link #RETRY_BACKOFF_TICKS}.
     */
    private static final int MAX_FAILED_SEARCHES = 3;

    /** Column offsets sampled in the centre chunk: the middle first, then a 5x5 grid. */
    private static final int[] COLUMN_OFFSETS = { 8, 2, 5, 11, 14 };

    /** How far above the rolled depth the search may climb when everything below is unusable. */
    private static final int MAX_CLIMB_BLOCKS = 24;

    /** Cap on full pocket checks per search, to avoid tick spikes. */
    private static final int MAX_POCKET_CHECKS = 300;

    /** Lava clearance for strains that need it, as elsewhere in the mod. */
    private static final int LAVA_SAFE_RADIUS = 2;

    private DaughterHiveSiting() {}

    /**
     * Per-tick entry point, owned by the queen.
     *
     * @param queen the queen
     */
    public static void tick(Queen queen) {
        if (queen.tickCount % CHECK_INTERVAL_TICKS != 0 || queen.isDaughterSitingDone()) {
            return;
        }
        // Not gated on the lifecycle being enabled: convoy daughters skip the lifecycle and would stay stranded.
        if (!(queen.level() instanceof ServerLevel level)) {
            return;
        }
        if (level.getGameTime() < queen.getDaughterSitingRetryAt()) {
            return;
        }

        var location = locationNeedingAttention(level, queen);
        if (location == null) {
            return;
        }
        if (!level.hasChunkAt(location.centerPos())) {
            return; // column not loaded yet, look again later
        }

        // Build-free: she never carves, so her centre must be an open space she can stand in with room for her sack. A
        // centre in rock is moved to the open space BuildFreeSiteFinder picks in that chunk (or the ground above it).
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            && !location.isEndStyleHive()
            && !location.isFoundInPlace();
        if (buildFree && !com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced()) {
            var centre = location.centerPos();
            if (
                !isOpenCell(
                    level,
                    centre,
                    (int) Math.ceil(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(queen))
                )
            ) {
                var chunk = new ChunkPos(centre);
                var open = BuildFreeSiteFinder.find(level, chunk, centre.getY());
                var site = open != null
                    ? open
                    : new BlockPos(
                        centre.getX(),
                        HiveGroundRule.groundStandY(level, centre.getX(), centre.getZ()),
                        centre.getZ()
                    );
                moveCentreTo(level, queen, location, site);
            }
        } else if (!buildFree && !exemptFromSiteRules(level) && centreBreaksRules(level, location)) {
            var site = findSite(level, queen, location);
            if (site == null) {
                queen.recordDaughterSitingFailure(level.getGameTime() + RETRY_BACKOFF_TICKS);
                if (queen.getDaughterSitingFailures() < MAX_FAILED_SEARCHES) {
                    Alien.LOGGER.warn(
                        "Daughter siting: no usable site in the centre chunk of {} yet (attempt {}/{}) - retrying",
                        location.id(),
                        queen.getDaughterSitingFailures(),
                        MAX_FAILED_SEARCHES
                    );
                    return;
                }
                // Never found on the surface: keep looking (every RETRY_BACKOFF_TICKS) instead of founding where she
                // stands.
                Alien.LOGGER.warn(
                    "Daughter siting: no usable site in the centre chunk of {} after {} searches - still looking (she will "
                        + "not found on the surface)",
                    location.id(),
                    queen.getDaughterSitingFailures()
                );
                return;
            } else {
                moveCentreTo(level, queen, location, site);
            }
        }

        // Repairs worlds where a queen was re-sited while her unbuilt founding core waited at the old depth: drop it
        // and commission it where she is.
        if (hasStaleFoundingCore(location)) {
            Alien.LOGGER.info(
                "Daughter siting: the unbuilt queen chamber of {} was waiting at floor y={} while its centre is at {} - "
                    + "commissioning it again at the centre",
                location.id(),
                location.activeCarveSite().floorY(),
                location.centerPos()
            );
            location.setActiveCarveSite(null);
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.establishQueenChamber(
                level.getServer(),
                location,
                new ChunkPos(location.centerPos())
            );
        }

        // Commission the queen chamber normal founding would have; build-free hives never get one.
        if (needsChamber(location)) {
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.establishQueenChamber(
                level.getServer(),
                location,
                new ChunkPos(location.centerPos())
            );
        }
        markLineageDirty(location);
        queen.setDaughterSitingDone(true);
        queen.setPendingDaughterLocationId(null);
        Alien.LOGGER.info(
            "Daughter siting: queen {} is founding location {} at {}{}",
            queen.getUUID(),
            location.id(),
            location.centerPos(),
            com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
                ? " (build-free: no chamber)"
                : hasQueenChamber(location) ? " - queen chamber commissioned" : " - queen chamber could not be commissioned"
        );
    }

    /**
     * The location this daughter founds that still needs attention, or null. Found by the convoy's tag first (she may
     * have drifted while swimming), then by the chunk she stands in (daughters stranded before the tag existed).
     */
    private static @Nullable HiveLocation locationNeedingAttention(ServerLevel level, Queen queen) {
        HiveLocation tagged = null;
        var tag = queen.getPendingDaughterLocationId();
        if (tag != null) {
            var id = ResourceLocation.tryParse(tag);
            tagged = id == null ? null : HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(id));
            if (tagged == null) {
                queen.setPendingDaughterLocationId(null); // the location is gone; nothing to site
            }
        }
        var location = tagged != null
            ? tagged
            : HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(queen.blockPosition()));

        if (location == null || !queen.getUUID().equals(location.founderId())) {
            // A tag pointing at a live hive someone else founds is stale: drop it, or her own eggsack waits forever.
            if (tagged != null && tagged.founderId() != null && !queen.getUUID().equals(tagged.founderId())) {
                queen.setPendingDaughterLocationId(null);
            }
            return null; // not hers (yet)
        }
        if (
            !location.isAlive()
                || location.reproductiveEstablished()
                || location.isEndStyleHive()
                || com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level)
                || !location.dimension().equals(level.dimension())
        ) {
            queen.setDaughterSitingDone(true); // established, End, or elsewhere: never needs checking again
            return null;
        }
        if (QueenCaptivity.isCaptive(queen)) {
            return null; // a captive founds nothing; check again once free
        }
        // A hive with a built queen chamber is never moved; only an unbuilt or uncommissioned core is re-sited.
        if (hasBuiltQueenChamber(location)) {
            queen.setDaughterSitingDone(true);
            return null;
        }

        // Untagged: only an unfit centre, or (outside build-free) no chamber and no dig, marks a stranded daughter.
        // A carve site loaded from disk is hydrated on the hive's first tick; wait until its depth can be read.
        if (location.hasActiveCarveSite() && location.activeCarveSite() == null) {
            return null;
        }
        if (
            tagged == null
                && !centreBreaksRules(level, location)
                && !needsChamber(location)
                && !hasStaleFoundingCore(location)
        ) {
            queen.setDaughterSitingDone(true);
            return null;
        }
        return location;
    }

    /** Solid, dry floor under {@code feet} and {@code height} open, dry cells from the feet up. */
    private static boolean isOpenCell(ServerLevel level, BlockPos feet, int height) {
        var below = feet.below();
        if (level.getBlockState(below).getCollisionShape(level, below).isEmpty() || !level.getFluidState(below).isEmpty()) {
            return false;
        }
        for (var dy = 0; dy < Math.max(2, height); dy++) {
            var cell = feet.above(dy);
            if (!level.getBlockState(cell).getCollisionShape(level, cell).isEmpty() || !level.getFluidState(cell).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** Flat worlds and found-where-standing modes waive the site rules for every queen, and here too. */
    private static boolean exemptFromSiteRules(ServerLevel level) {
        return SpreadZoneCheck.isFlatWorld(level)
            || QueenLifecyclePhaseManager.foundsWhereStanding()
            || com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced();
    }

    /** The founding rules a queen on foot is held to, asked of the hive's current centre. */
    private static boolean centreBreaksRules(ServerLevel level, HiveLocation location) {
        // A hive the poison jelly block founded where its queen stood keeps its site.
        if (exemptFromSiteRules(level) || location.isFoundInPlace()) {
            return false;
        }
        var centre = location.centerPos();
        if (!level.getFluidState(centre).isEmpty() || !level.getFluidState(centre.above()).isEmpty()) {
            return true;
        }
        if (SpreadZoneCheck.isUnfitFoundingSite(level, centre)) {
            return true;
        }
        // A dry centre can still sit under a seabed or in an aquifer: the whole chamber band must be dry, as findSite
        // asks of a new site. Build-free hives carve no chamber.
        if (
            !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
                && !ChamberBand.scan(level, new ChunkPos(centre), centre.getY(), centre.getY()).isDry(centre.getY())
        ) {
            return true;
        }
        return needsLavaSafety(level, location) && !DimensionHiveProfiles.isLavaSafe(level, centre, LAVA_SAFE_RADIUS);
    }

    /** Outside build-free, a hive with no queen chamber and no dig in progress was never given one. */
    private static boolean needsChamber(HiveLocation location) {
        return !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            && !hasQueenChamber(location)
            && !location.hasActiveCarveSite();
    }

    private static boolean hasQueenChamber(HiveLocation location) {
        return location.structureRoleByChunk().containsValue(HiveStructureRole.QUEEN_CHAMBER_CENTER);
    }

    private static boolean needsLavaSafety(ServerLevel level, HiveLocation location) {
        return DimensionHiveProfiles.needsLavaSafety(DimensionHiveProfiles.get(level), location.lineageVariantOrNull());
    }

    /**
     * Searches the centre chunk for a site a queen on foot may found at: from her rolled founding depth down (deeper is
     * always legal), then a little up if nothing below works.
     */
    private static @Nullable BlockPos findSite(ServerLevel level, Queen queen, HiveLocation location) {
        var chunk = new ChunkPos(location.centerPos());
        var targetY = queen.getLifecyclePhaseManager().rollFoundingTargetY();
        // Both ends are measured from the terrain (HiveWorldHeight / roofSafeFloorMax), not build limits, so height
        // mods don't site daughters in the void.
        var minY = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 6;
        var maxY = DimensionHiveProfiles.roofSafeFloorMax(level);
        targetY = Math.max(minY, Math.min(targetY, maxY));

        var halfWidth = Math.max(1, (int) Math.ceil(queen.getBbWidth() / 2.0));
        // Full standing height: her box is shrunk while she swims or crawls.
        var height = Math.max(
            2,
            (int) Math.ceil(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(queen))
        );
        var lavaSafety = needsLavaSafety(level, location);
        var budget = new int[] { MAX_POCKET_CHECKS };
        // Whether the chamber band at a floor Y is dry. Every candidate is in the centre chunk, so it depends on Y
        // alone: one sweep per search, then a lookup per candidate.
        var chamberBand = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            ? null
            : ChamberBand.scan(level, chunk, minY, Math.min(maxY, targetY + MAX_CLIMB_BLOCKS));

        // Depth first, then columns: every column is tried at each dry depth before going deeper, and wet depths are
        // skipped without spending the pocket-check budget.
        var upperY = Math.min(maxY, targetY + MAX_CLIMB_BLOCKS);

        for (var step = 0;; step++) {
            // targetY, targetY-1, ... minY, then targetY+1 ... upperY
            int y;

            if (targetY - step >= minY) {
                y = targetY - step;
            } else {
                var up = step - (targetY - minY);

                if (targetY + up > upperY) {
                    break;
                }

                y = targetY + up;
            }

            if (chamberBand != null && !chamberBand.isDry(y)) {
                continue;
            }

            for (var ox : COLUMN_OFFSETS) {
                for (var oz : COLUMN_OFFSETS) {
                    var feet = new BlockPos(chunk.getMinBlockX() + ox, y, chunk.getMinBlockZ() + oz);

                    if (fits(level, feet, halfWidth, height, lavaSafety, budget)) {
                        return feet;
                    }

                    if (budget[0] <= 0) {
                        return null;
                    }
                }
            }
        }

        return null;
    }

    /**
     * A queen can stand here and found: the founding rules pass, there is a solid floor, and her pocket can be cleared
     * without touching anything protected or letting liquid in. Cheap tests first.
     */
    private static boolean fits(
        ServerLevel level,
        BlockPos feet,
        int halfWidth,
        int height,
        boolean lavaSafety,
        int[] budget
    ) {
        var floor = feet.below();
        if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) {
            return false;
        }
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) {
            return false;
        }
        if (SpreadZoneCheck.isUnfitFoundingSite(level, feet)) {
            return false;
        }

        budget[0]--;
        if (lavaSafety && !DimensionHiveProfiles.isLavaSafe(level, feet, LAVA_SAFE_RADIUS)) {
            return false;
        }
        // The pocket (cleared) and a one-block shell (left standing) must be free of liquid, and the pocket must be
        // diggable (no block entities or unbreakable blocks).
        for (var dx = -halfWidth - 1; dx <= halfWidth + 1; dx++) {
            for (var dz = -halfWidth - 1; dz <= halfWidth + 1; dz++) {
                for (var dy = -1; dy <= height; dy++) {
                    var pos = feet.offset(dx, dy, dz);
                    if (!level.getFluidState(pos).isEmpty()) {
                        return false;
                    }
                    var inPocket = Math.abs(dx) <= halfWidth && Math.abs(dz) <= halfWidth && dy >= 0 && dy < height;
                    if (inPocket && !QueenLifecyclePhaseManager.isDiggable(level, pos)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /** Sample spacing across the chamber footprint, in blocks (48 across, so 16 samples a side). */
    private static final int BAND_SAMPLE_XZ = 3;

    /**
     * Liquid check for the whole queen chamber band (its 3x3-chunk footprint, one below the floor to one above the
     * slab), since a dry pocket can still sit under an ocean. Sampled every {@value #BAND_SAMPLE_XZ}th column in one
     * sweep per search, folded into prefix counts; unloaded samples are skipped, never loaded.
     */
    private static final class ChamberBand {

        private final int baseY;

        /** wetPrefix[i] = wet samples at Y < baseY + i. */
        private final int[] wetPrefix;

        private ChamberBand(int baseY, int[] wetPrefix) {
            this.baseY = baseY;
            this.wetPrefix = wetPrefix;
        }

        static ChamberBand scan(ServerLevel level, ChunkPos centreChunk, int minFloorY, int maxFloorY) {
            var baseY = minFloorY - 1;
            var topY = maxFloorY + HiveLocation.SLAB_HEIGHT;
            var wetAtY = new int[topY - baseY + 1];
            var minX = (centreChunk.x - 1) << 4;
            var minZ = (centreChunk.z - 1) << 4;
            var pos = new BlockPos.MutableBlockPos();

            for (var x = minX; x < minX + 48; x += BAND_SAMPLE_XZ) {
                for (var z = minZ; z < minZ + 48; z += BAND_SAMPLE_XZ) {
                    if (!level.hasChunk(x >> 4, z >> 4)) {
                        continue;
                    }

                    for (var y = baseY; y <= topY; y++) {
                        if (!level.getFluidState(pos.set(x, y, z)).isEmpty()) {
                            wetAtY[y - baseY]++;
                        }
                    }
                }
            }

            var prefix = new int[wetAtY.length + 1];

            for (var i = 0; i < wetAtY.length; i++) {
                prefix[i + 1] = prefix[i] + wetAtY[i];
            }

            return new ChamberBand(baseY, prefix);
        }

        /** {@return whether a chamber floored at {@code floorY} would have no liquid in its band} */
        boolean isDry(int floorY) {
            var from = Math.max(0, floorY - 1 - baseY);
            var to = Math.min(wetPrefix.length - 1, floorY + HiveLocation.SLAB_HEIGHT - baseY + 1);

            return from >= to || wetPrefix[to] - wetPrefix[from] == 0;
        }
    }

    /**
     * {@return whether this location's queen chamber is still unbuilt and commissioned at a floor other than the
     * location's own}
     */
    private static boolean hasStaleFoundingCore(HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) || hasBuiltQueenChamber(location)) {
            return false;
        }

        var site = location.activeCarveSite();

        return site != null
            && com.alien.common.gameplay.hive.structure.HivePieceCatalog.isQueenChamber(site.match().piece().id())
            && site.floorY() != location.hiveFloorY();
    }

    /** {@return whether this location's founding queen chamber has been built} */
    private static boolean hasBuiltQueenChamber(HiveLocation location) {
        for (var placement : location.builtPlacements().values()) {
            var id = ResourceLocation.tryParse(placement.pieceId());

            if (id != null && com.alien.common.gameplay.hive.structure.HivePieceCatalog.isQueenChamber(id)) {
                return true;
            }
        }

        return false;
    }

    /** Moves the hive's centre to the site, clears her pocket and puts her in it. */
    private static void moveCentreTo(ServerLevel level, Queen queen, HiveLocation location, BlockPos site) {
        var previous = location.centerPos();

        // A carve site keeps the floor Y it was commissioned at, so an unbuilt core is dropped and recommissioned at
        // the new depth (same chamber chunks, since the site is in the centre chunk).
        var recommission = !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            && hasQueenChamber(location)
            && !hasBuiltQueenChamber(location)
            && location.hasActiveCarveSite();

        if (recommission) {
            location.setActiveCarveSite(null);
        }

        location.setCenterPos(site);

        var halfWidth = Math.max(1, (int) Math.ceil(queen.getBbWidth() / 2.0));
        // Full standing height: her box is shrunk while she swims or crawls.
        var height = Math.max(
            2,
            (int) Math.ceil(com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim.SwimSensors.standingHeight(queen))
        );
        // A build-free hive never carves: its site is already open space, so nothing is cleared.
        var carve = !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
        for (var dx = -halfWidth; carve && dx <= halfWidth; dx++) {
            for (var dz = -halfWidth; dz <= halfWidth; dz++) {
                for (var dy = 0; dy < height; dy++) {
                    var pos = site.offset(dx, dy, dz);
                    var state = level.getBlockState(pos);
                    // A map maker's #blib:should_not_be_destroyed blocks stay.
                    if (!state.isAir() && !com.alien.common.gameplay.hive.structure.HiveBlockProtection.isProtected(level, pos, state)) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    }
                }
            }
        }

        queen.teleportTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5);
        queen.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        queen.resetFallDistance();
        Alien.LOGGER.info(
            "Daughter siting: location {} moved from {} to {} (founding rules met)",
            location.id(),
            previous,
            site
        );

        if (recommission) {
            Alien.LOGGER.info(
                "Daughter siting: the unbuilt queen chamber of {} was commissioned at the old depth - commissioning it again at {}",
                location.id(),
                site
            );
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.establishQueenChamber(
                level.getServer(),
                location,
                new ChunkPos(location.centerPos())
            );
        }
    }

    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }
}
