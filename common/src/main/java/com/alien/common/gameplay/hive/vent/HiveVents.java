package com.alien.common.gameplay.hive.vent;

import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Duct travel between the hive's resin vents (tracked per location by {@link HiveVentManager}): reach the entry vent,
 * squelch, emerge beside the exit vent, squelch. Riders (a carried egg) come along. Used by any hive job crossing the
 * hive.
 */
public final class HiveVents {

    private HiveVents() {}

    /** The nearest known vent to {@code from} within {@code radiusChunks} chunk columns, or null. */
    @Nullable
    public static BlockPos nearestVent(HiveVentManager vents, BlockPos from, int radiusChunks) {
        return nearestVent(vents, from, radiusChunks, null);
    }

    /** As {@link #nearestVent(HiveVentManager, BlockPos, int)}, considering only vents passing {@code filter}. */
    @Nullable
    public static BlockPos nearestVent(HiveVentManager vents, BlockPos from, int radiusChunks, @Nullable Predicate<BlockPos> filter) {
        var found = ventsNear(vents, from, radiusChunks, filter);
        return found.isEmpty() ? null : found.get(0);
    }

    /**
     * All known vents within {@code radiusChunks} chunk columns of {@code from}, nearest first, optionally filtered.
     */
    public static List<BlockPos> ventsNear(HiveVentManager vents, BlockPos from, int radiusChunks, @Nullable Predicate<BlockPos> filter) {
        var center = new ChunkPos(from);
        var found = new ArrayList<BlockPos>();
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                for (var vent : vents.getVentsWithinChunk(new ChunkPos(center.x + dx, center.z + dz))) {
                    if (filter == null || filter.test(vent)) {
                        found.add(vent);
                    }
                }
            }
        }
        found.sort(Comparator.comparingDouble(v -> v.distSqr(from)));
        return found;
    }

    /** Whether this vent sits in the surface band (at or above terrain height minus {@code band}). */
    public static boolean isNearSurface(Level level, BlockPos vent, int band) {
        // Ceiling dimensions have no sky surface (the heightmap reports the bedrock roof), so measure against the
        // nearest open shelf floor from the dimension profile instead; a tight rock pocket has no shelf and stays
        // FRONTIER. Classification is saved once, so getting this wrong sticks.
        if (level.dimensionType().hasCeiling() && level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(serverLevel);
            int shelfY = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(
                serverLevel,
                profile,
                vent.getX(),
                vent.getZ(),
                vent.getY()
            );
            return shelfY != com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE
                && Math.abs(vent.getY() - shelfY) <= band;
        }
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, vent.getX(), vent.getZ());
        return vent.getY() >= surfaceY - band;
    }

    /**
     * Works out, once, what an untagged vent is for: template-stamped vents carry no NBT, and old worlds' vents predate
     * kinds. Inside a built structure chunk and within the slab it is STRUCTURE; otherwise SURFACE if it is up at the
     * surface, else FRONTIER.
     */
    public static VentKind classifyUntagged(
        Level level,
        com.alien.common.gameplay.hive.location.HiveLocation location,
        BlockPos vent,
        int surfaceBandBlocks
    ) {
        var chunk = new net.minecraft.world.level.ChunkPos(vent);

        // Build-free: no pieces are built, so the slab is the hive. Inside the claim and slab is STRUCTURE, which also
        // covers mapmakers' hand-placed vents; otherwise a prebuilt base's roof would make top-floor vents SURFACE.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return location.claimedChunks().contains(chunk) && location.withinSlab(vent.getY())
                ? VentKind.STRUCTURE
                : isNearSurface(level, vent, surfaceBandBlocks) ? VentKind.SURFACE : VentKind.FRONTIER;
        }

        if (location.structurePieceByChunk().containsKey(chunk) && location.withinSlab(vent.getY())) {
            return VentKind.STRUCTURE;
        }
        if (isNearSurface(level, vent, surfaceBandBlocks)) {
            return VentKind.SURFACE;
        }
        return VentKind.FRONTIER;
    }

    /**
     * Where an alien pops out: 1-2 blocks in front of the vent, "front" being toward its chunk's centre (chamber vents
     * sit on walls facing the room). Webs and veins count as open. Falls back to any standable neighbour, then below
     * the vent.
     */
    @Nullable
    public static BlockPos emergencePosNear(Level level, BlockPos vent) {
        // A vent in an unloaded chunk has no exit: reading around it would load the chunk synchronously. Every caller
        // handles null.
        if (!level.hasChunkAt(vent)) {
            return null;
        }
        var candidates = new ArrayList<BlockPos>();
        var forward = towardChunkCenter(vent);
        if (forward != null) {
            candidates.add(vent.relative(forward));
            candidates.add(vent.relative(forward).below());
            candidates.add(vent.relative(forward, 2));
            candidates.add(vent.relative(forward, 2).below());
        }
        for (var dir : Direction.Plane.HORIZONTAL) {
            candidates.add(vent.relative(dir));
            candidates.add(vent.relative(dir).below());
        }
        // Surface vents sit on the ground at the chunk centre in a resin collar: pop out the top, onto the collar, or
        // just beyond it.
        candidates.add(vent.above());
        for (var dir : Direction.Plane.HORIZONTAL) {
            candidates.add(vent.relative(dir).above());
            candidates.add(vent.relative(dir, 2));
            candidates.add(vent.relative(dir, 2).below());
        }
        for (int down = 1; down <= 3; down++) {
            candidates.add(vent.below(down));
        }
        for (var pos : candidates) {
            // The ring can cross into the next chunk; a cell there is skipped, never loaded.
            if (!level.hasChunkAt(pos) || !level.hasChunkAt(pos.below())) {
                continue;
            }
            if (
                passable(level, pos)
                    && passable(level, pos.above())
                    && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
            ) {
                return pos;
            }
        }
        return null;
    }

    /** Open space for a xenomorph: air, resin web or resin vein (aliens pass through their own resin). */
    private static boolean passable(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.isAir()
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS)
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS);
    }

    /** The vent's "front": the horizontal direction toward its chunk's centre, or null on the centre column. */
    @Nullable
    private static Direction towardChunkCenter(BlockPos vent) {
        var chunk = new ChunkPos(vent);
        int dx = (chunk.getMinBlockX() + 8) - vent.getX();
        int dz = (chunk.getMinBlockZ() + 8) - vent.getZ();
        if (dx == 0 && dz == 0) {
            return null;
        }
        return Math.abs(dx) >= Math.abs(dz)
            ? (dx > 0 ? Direction.EAST : Direction.WEST)
            : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    /** One shortcut through the interior duct network: which vent to enter by, and which to come out of. */
    public record DuctLeg(
        BlockPos entry,
        BlockPos exit
    ) {}

    /**
     * Below this, walking is quicker than using a vent. Callers whose walk already failed can skip the test.
     */
    public static final double LEG_WORTHWHILE_DIST_SQUARED = 32.0 * 32.0;

    private static final int LEG_SEARCH_RADIUS_CHUNKS = 1;

    /**
     * Plans a shortcut through the hive's interior ducts, or empty if walking is better. Structure vents only: surface
     * and frontier vents are the hive's mouths (see {@code PartyVentUtil.findSurfaceVents}), and using them to cross a
     * room would put workers out into open cave.
     *
     * @param ignoreProximity skip the worthwhile-distance test, for a caller whose walk has already failed
     */
    public static Optional<DuctLeg> planInteriorLeg(LivingEntity traveller, BlockPos target, boolean ignoreProximity) {
        if (!(traveller.level() instanceof ServerLevel serverLevel)) {
            return Optional.empty();
        }

        if (!ignoreProximity && traveller.blockPosition().distSqr(target) < LEG_WORTHWHILE_DIST_SQUARED && isShortWalk(traveller, target)) {
            return Optional.empty();
        }

        var location = HiveLocationRegistry.INSTANCE.getByChunk(serverLevel.dimension(), traveller.chunkPosition());
        if (location == null) {
            return Optional.empty();
        }

        var vents = location.ventManager();
        Predicate<BlockPos> interiorOnly = vent -> vents.isKind(vent, VentKind.STRUCTURE);
        var entry = nearestVent(vents, traveller.blockPosition(), LEG_SEARCH_RADIUS_CHUNKS, interiorOnly);
        var exit = nearestVent(vents, target, LEG_SEARCH_RADIUS_CHUNKS, interiorOnly);

        if (entry == null || exit == null || entry.equals(exit)) {
            return Optional.empty();
        }
        // No leg out through a vent in an unloaded chunk or with no standable mouth (ductTravel would refuse the
        // hop); walk instead.
        if (!traveller.level().hasChunkAt(exit) || emergencePosNear(traveller.level(), exit) == null) {
            return Optional.empty();
        }

        // A duct that leaves you no closer is a detour, not a shortcut.
        if (exit.distSqr(target) >= traveller.blockPosition().distSqr(target)) {
            return Optional.empty();
        }

        return Optional.of(new DuctLeg(entry, exit));
    }

    /**
     * Whether the walk is short on foot, not as the crow flies: walking wins only if a path reaches the target within
     * {@link #DETOUR_FACTOR} times the straight line. One path search per plan; callers plan once per job.
     */
    private static boolean isShortWalk(LivingEntity traveller, BlockPos target) {
        if (!(traveller instanceof net.minecraft.world.entity.Mob mob)) {
            return true; // nothing to measure with; treat as short
        }
        var path = mob.getNavigation().createPath(target, 1);
        if (path == null || !path.canReach()) {
            return false;
        }
        var straight = Math.sqrt(traveller.blockPosition().distSqr(target));
        return path.getNodeCount() <= straight * DETOUR_FACTOR + 4;
    }

    /** How much longer than the straight line a walk may be before the duct wins. */
    private static final double DETOUR_FACTOR = 1.6;

    /**
     * Executes the duct hop: squelch at the entry, teleport {@code traveller} (re-seating riders such as a carried egg)
     * beside {@code exitVent}, squelch there. Returns false, moving nothing, when the exit has no standable spot.
     */
    public static boolean ductTravel(LivingEntity traveller, BlockPos entryVent, BlockPos exitVent) {
        var level = traveller.level();
        var emergence = emergencePosNear(level, exitVent);
        if (emergence == null) {
            return false;
        }
        var riders = new ArrayList<>(traveller.getPassengers());
        level.playSound(null, entryVent, SoundEvents.BEEHIVE_ENTER, SoundSource.HOSTILE, 1.0F, 0.8F);
        traveller.teleportTo(emergence.getX() + 0.5, emergence.getY(), emergence.getZ() + 0.5);
        for (var rider : riders) {
            rider.teleportTo(emergence.getX() + 0.5, emergence.getY(), emergence.getZ() + 0.5);
            rider.startRiding(traveller, true);
        }
        level.playSound(null, emergence, SoundEvents.BEEHIVE_EXIT, SoundSource.HOSTILE, 1.0F, 0.8F);
        return true;
    }

    /**
     * Re-marks surface and frontier vents standing in another hive's territory as INVADER doors, for worlds dug before
     * INVADER was assigned at placement ({@code VentPlacement}). Interior and structure vents are left alone: they
     * belong to a hive that lost the ground around them. {@code classifyUntagged} still never returns INVADER.
     */
    public static int remarkInvaderVents(
        net.minecraft.server.level.ServerLevel level,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        var remarked = 0;
        for (var kind : new VentKind[] { VentKind.SURFACE, VentKind.FRONTIER }) {
            for (var vent : new java.util.ArrayList<>(location.ventManager().ventsOfKind(kind))) {
                // No chunk load just to relabel; skipped vents are picked up when the area loads.
                if (!level.hasChunk(vent.getX() >> 4, vent.getZ() >> 4)) {
                    continue;
                }
                if (!VentPlacement.isInsideForeignTerritory(level, vent, location)) {
                    continue;
                }
                location.ventManager().addVent(vent, VentKind.INVADER);
                if (
                    level.getBlockEntity(vent) instanceof com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity blockEntity
                ) {
                    blockEntity.setKind(VentKind.INVADER);
                    blockEntity.markKindCurrent();
                }
                remarked++;
            }
        }
        return remarked;
    }

    /**
     * Promotes FRONTIER vents that are really on the surface to SURFACE, since classification is saved once and older
     * code stamped surface vents FRONTIER. Never touches STRUCTURE or demotes SURFACE, and skips vents retired on
     * purpose (an unreachable surface door that was moved), or they would become host doors again within a second.
     *
     * @return how many vents were promoted
     */
    public static int reclassifyStaleFrontierVents(
        net.minecraft.server.level.ServerLevel level,
        com.alien.common.gameplay.hive.location.HiveLocation location,
        int surfaceBandBlocks
    ) {
        var promoted = 0;

        for (var vent : new java.util.ArrayList<>(location.ventManager().ventsOfKind(VentKind.FRONTIER))) {
            // Skip unloaded chunks; isNearSurface reads the world, and a forced load would pull in half the hive.
            if (!level.hasChunk(vent.getX() >> 4, vent.getZ() >> 4)) {
                continue;
            }

            // Each vent is checked once per load: a FRONTIER vent that really is FRONTIER would otherwise run the
            // surface scan (a full column scan in ceiling dimensions) every second forever. No vent block, nothing to
            // promote.
            var ventEntity = level.getBlockEntity(vent);
            if (
                !(ventEntity instanceof com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity ventBlock)
                    || ventBlock.isRetired()
                    || !ventBlock.claimFrontierCheck()
            ) {
                continue;
            }

            if (classifyUntagged(level, location, vent, surfaceBandBlocks) != VentKind.SURFACE) {
                continue;
            }

            location.ventManager().addVent(vent, VentKind.SURFACE);

            if (level.getBlockEntity(vent) instanceof com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity blockEntity) {
                blockEntity.setKind(VentKind.SURFACE);
                blockEntity.markKindCurrent();
            }

            promoted++;
        }

        return promoted;
    }
}
