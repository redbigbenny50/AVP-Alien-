package com.alien.common.gameplay.hive.dimension;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * Per-dimension hive profiles, so "where is the surface", "how deep is deep" and "is this ground safe" are answered per
 * dimension instead of assuming overworld shape. Known dimensions get hand-tuned profiles; unknown modded ones are
 * derived from their {@code DimensionType} flags (ceiled = nether-like open shelves, ultrawarm = lava safety). Covers
 * surface mode (sky heightmap vs open shelves at any level), the depth band, lava safety for non-fireproof strains, and
 * an optional host-rich biome preference for party sites.
 */
public final class DimensionHiveProfiles {

    private DimensionHiveProfiles() {}

    /** Synthetic day length for fixed-time dimensions: vanilla's 24000-tick cycle, first half "day". */
    private static final long SYNTHETIC_CYCLE_TICKS = 24000L;

    private static final long SYNTHETIC_DAY_TICKS = 12000L;

    /**
     * Day/night for hive rhythms, replacing {@code level.isDay()} in party logic. Fixed-time dimensions (the Nether is
     * stuck at night) get a synthetic cycle from game time: 10 minutes of day, 10 of night.
     */
    public static boolean isHiveDay(ServerLevel level) {
        if (!level.dimensionType().hasFixedTime()) {
            return level.isDay();
        }
        return level.getGameTime() % SYNTHETIC_CYCLE_TICKS < SYNTHETIC_DAY_TICKS;
    }

    /** Sentinel returned by {@link #surfaceY} when a column holds no valid surface at all. */
    public static final int NO_SURFACE = Integer.MIN_VALUE;

    /** Biomes the Nether's party site selection prefers - where the hosts actually live. Datapack-editable tag. */
    public static final TagKey<Biome> NETHER_HOST_RICH = TagKey.create(
        Registries.BIOME,
        ResourceLocation.fromNamespaceAndPath("avp_alien", "nether_host_rich")
    );

    /**
     * Structures that always get a surface vent when a scout party wraps up within reach (the Nether points this at
     * bastion remnants). Datapack-editable.
     */
    public static final TagKey<net.minecraft.world.level.levelgen.structure.Structure> PRIORITY_VENT_STRUCTURES =
        TagKey.create(
            Registries.STRUCTURE,
            ResourceLocation.fromNamespaceAndPath("avp_alien", "priority_vent_structures")
        );

    public enum SurfaceMode {
        SKY_SURFACE,
        OPEN_SHELF
    }

    public record Profile(
        SurfaceMode surfaceMode,
        int minShelfAirHeight,
        boolean lavaSafetyForNonFireproof,
        int depthMinY,
        int depthMaxY,
        @Nullable TagKey<Biome> hostRichBiomes,
        @Nullable TagKey<net.minecraft.world.level.levelgen.structure.Structure> priorityVentStructures
    ) {}

    /** The source envelope the queen's hand-tuned overworld dig bands were authored against (see the phase manager). */
    private static final int OVERWORLD_BAND_MIN = -50;

    private static final int OVERWORLD_BAND_MAX = 45;

    /**
     * The terrain floor the overworld band was tuned against. The band is held relative to the dimension's real terrain
     * floor ({@link HiveWorldHeight#terrainBottom}), so it is unchanged wherever the floor is -64 and shifts with the
     * ground elsewhere (e.g. a flat overworld copy under Higher Heights).
     */
    private static final int VANILLA_OVERWORLD_TERRAIN_BOTTOM = -64;

    public static Profile get(ServerLevel level) {
        // Overworld rules, not the overworld by name: overworld-type dimensions play by them too
        // (see HiveWorldHeight.isOverworldLike).
        if (HiveWorldHeight.isOverworldLike(level)) {
            var shift = HiveWorldHeight.terrainBottom(level) - VANILLA_OVERWORLD_TERRAIN_BOTTOM;
            return new Profile(
                SurfaceMode.SKY_SURFACE,
                8,
                false,
                OVERWORLD_BAND_MIN + shift,
                OVERWORLD_BAND_MAX + shift,
                null,
                null
            );
        }
        if (level.dimension() == Level.NETHER) {
            return new Profile(
                SurfaceMode.OPEN_SHELF,
                8,
                true,
                HiveWorldHeight.terrainBottom(level) + 5,
                roofSafeFloorMax(level),
                NETHER_HOST_RICH,
                PRIORITY_VENT_STRUCTURES
            );
        }
        // Derived default for modded dimensions (and the End for now): shape follows the dimension's own flags.
        // Measured over
        // the terrain, not the build limits, since height mods stretch the End's build range far past its islands.
        var type = level.dimensionType();
        var ceiled = type.hasCeiling();
        var min = HiveWorldHeight.terrainBottom(level);
        var top = ceiled
            ? Math.min(level.getMinBuildHeight() + type.logicalHeight(), HiveWorldHeight.terrainTop(level))
            : HiveWorldHeight.terrainTop(level);
        var range = top - min;
        return new Profile(
            ceiled ? SurfaceMode.OPEN_SHELF : SurfaceMode.SKY_SURFACE,
            8,
            type.ultraWarm(),
            ceiled ? min + 5 : min + Math.round(range * 0.04F),
            ceiled ? Math.min(top - 8, roofSafeFloorMax(level)) : min + Math.round(range * 0.28F),
            null,
            null
        );
    }

    /**
     * The Y of the walkable surface at (x, z), or {@link #NO_SURFACE}. SKY mode uses the heightmap; SHELF mode searches
     * from {@code nearY} for the nearest sturdy floor with enough open air above, so parties work on the cavern level
     * they are on rather than the bedrock roof.
     */
    public static int surfaceY(ServerLevel level, Profile profile, int x, int z, int nearY) {
        if (profile.surfaceMode() == SurfaceMode.SKY_SURFACE) {
            return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        }
        var minY = HiveWorldHeight.terrainBottom(level) + 1;
        var maxY = Math.min(level.getMinBuildHeight() + level.dimensionType().logicalHeight(), HiveWorldHeight.terrainTop(level))
            - profile.minShelfAirHeight();
        var start = Math.max(minY, Math.min(maxY, nearY));
        for (var d = 0; d <= maxY - minY; d++) {
            var below = start - d;
            if (below >= minY && isShelfFloor(level, profile, x, below, z)) {
                return below;
            }
            var above = start + d;
            if (d > 0 && above <= maxY && isShelfFloor(level, profile, x, above, z)) {
                return above;
            }
        }
        return NO_SURFACE;
    }

    /**
     * Every distinct shelf tier in this column, bottom-up, so surface parties can spawn on several Nether levels. A
     * tier is the first shelf-floor Y of a run (its standing room is skipped). SKY dimensions return just the heightmap
     * surface. Capped.
     */
    public static java.util.List<Integer> shelfTiers(net.minecraft.server.level.ServerLevel level, Profile profile, int x, int z) {
        var tiers = new java.util.ArrayList<Integer>();
        if (profile.surfaceMode() == SurfaceMode.SKY_SURFACE) {
            tiers.add(level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
            return tiers;
        }
        var minY = HiveWorldHeight.terrainBottom(level) + 1;
        var maxY = Math.min(level.getMinBuildHeight() + level.dimensionType().logicalHeight(), HiveWorldHeight.terrainTop(level))
            - profile.minShelfAirHeight();
        for (var y = minY; y <= maxY && tiers.size() < 6; y++) {
            if (isShelfFloor(level, profile, x, y, z)) {
                tiers.add(y);
                y += profile.minShelfAirHeight(); // skip this shelf's own standing room
            }
        }
        return tiers;
    }

    private static boolean isShelfFloor(ServerLevel level, Profile profile, int x, int y, int z) {
        var ground = new BlockPos(x, y - 1, z);
        if (!level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)) {
            return false;
        }
        for (var i = 0; i < profile.minShelfAirHeight(); i++) {
            if (!level.getBlockState(new BlockPos(x, y + i, z)).isAir()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether {@code pos} is "open to the world" - the party-system replacement for {@code canSeeSky}. SKY mode:
     * literal sky. SHELF mode: standing room of the profile's shelf height above the position.
     */
    public static boolean isOpenToWorld(ServerLevel level, Profile profile, BlockPos pos) {
        if (profile.surfaceMode() == SurfaceMode.SKY_SURFACE) {
            return level.canSeeSky(pos);
        }
        for (var i = 0; i < profile.minShelfAirHeight(); i++) {
            if (!level.getBlockState(pos.above(i)).isAir()) {
                return false;
            }
        }
        return true;
    }

    /** True when this lineage variant must avoid lava in this dimension (lava-rich world, non-fireproof strain). */
    public static boolean needsLavaSafety(Profile profile, @Nullable AlienVariant variant) {
        if (!profile.lavaSafetyForNonFireproof()) {
            return false;
        }
        return AlienVariantTypes.getFor(variant) != AlienVariantTypes.NETHER;
    }

    /**
     * True when no lava exists within a cubic {@code radius} of {@code pos} - "safe to stand, dig, or vent here". A box
     * that reaches into an unloaded chunk counts as unsafe: reading it would load that chunk on the server thread.
     */
    public static boolean isLavaSafe(ServerLevel level, BlockPos pos, int radius) {
        if (!level.hasChunksAt(pos.getX() - radius, pos.getZ() - radius, pos.getX() + radius, pos.getZ() + radius)) {
            return false;
        }
        for (var probe : BlockPos.betweenClosed(pos.offset(-radius, -radius, -radius), pos.offset(radius, radius, radius))) {
            if (level.getFluidState(probe).is(FluidTags.LAVA)) {
                return false;
            }
        }
        return true;
    }

    /** Site-selection preference: true when the profile has no biome preference, or the biome here is host-rich. */
    public static boolean isHostRichPreferred(ServerLevel level, Profile profile, BlockPos pos) {
        var tag = profile.hostRichBiomes();
        return tag == null || level.getBiome(pos).is(tag);
    }

    /**
     * Remaps a Y rolled against the overworld dig band ({@value #OVERWORLD_BAND_MIN}..{@value #OVERWORLD_BAND_MAX})
     * into this profile's depth band, keeping the weighting. Identity in the overworld.
     */
    public static int remapFromOverworldBand(int y, Profile profile) {
        if (profile.depthMinY() == OVERWORLD_BAND_MIN && profile.depthMaxY() == OVERWORLD_BAND_MAX) {
            return y;
        }
        var srcSpan = (float) (OVERWORLD_BAND_MAX - OVERWORLD_BAND_MIN);
        var fraction = (y - OVERWORLD_BAND_MIN) / srcSpan;
        return profile.depthMinY() + Math.round(fraction * (profile.depthMaxY() - profile.depthMinY()));
    }

    /**
     * Headroom kept between the top of the tallest hive piece and the dimension's roof. In the vanilla Nether
     * structures top out at Y 115 (128 - 12 - 1), clear of the bedrock roof at 123-127.
     */
    private static final int STRUCTURE_ROOF_CLEARANCE = 12;

    /**
     * The highest hive-floor Y that keeps a full slab under the roof, since template stamping replaces bedrock. Vanilla
     * Nether: 128 - 12 - 16 = floor 100, so the tallest piece tops out at Y 115.
     */
    public static int roofSafeFloorMax(net.minecraft.server.level.ServerLevel level) {
        // A ceiled dimension's roof is its logical height, capped by its terrain; a sky dimension's top is where its
        // terrain
        // stops. Using build bottom + logical height everywhere broke under height mods (daughters were sited at y
        // -1676).
        // Vanilla: overworld 320 - 28 = 292, Nether 128 - 28 = 100.
        var top = level.dimensionType().hasCeiling()
            ? Math.min(level.getMinBuildHeight() + level.dimensionType().logicalHeight(), HiveWorldHeight.terrainTop(level))
            : HiveWorldHeight.terrainTop(level);
        return top
            - STRUCTURE_ROOF_CLEARANCE
            - com.alien.common.gameplay.hive.location.HiveLocation.SLAB_HEIGHT;
    }

    /** Clamps a founding anchor so the whole slab fits under the roof. No-op in sky dimensions. */
    public static net.minecraft.core.BlockPos roofSafeAnchor(
        net.minecraft.server.level.ServerLevel level,
        net.minecraft.core.BlockPos anchor
    ) {
        if (!level.dimensionType().hasCeiling()) {
            return anchor;
        }
        int maxFloorY = roofSafeFloorMax(level);
        return anchor.getY() <= maxFloorY
            ? anchor
            : new net.minecraft.core.BlockPos(anchor.getX(), maxFloorY, anchor.getZ());
    }
}
