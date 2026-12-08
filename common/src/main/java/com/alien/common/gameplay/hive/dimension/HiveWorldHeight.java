package com.alien.common.gameplay.hive.dimension;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/**
 * Where a dimension's ground actually is, as opposed to its build limits, and which dimensions play by overworld rules.
 * <p>
 * Height mods (e.g. Higher Heights widening the overworld to -2032..2032) leave terrain where it was, so anything that
 * read the build limit as "the bottom of the world" pointed into the void. Read live from the dimension's generator,
 * never cached (an id can mean a different world after quit-to-title). Noise terrain: its noise range clamped to the
 * build limits. Flat: the build limits (its getMinY() is always 0). Anything else: the build limits.
 */
public final class HiveWorldHeight {

    /**
     * How far below its start a downward column search may run when the start is itself below the terrain (a base in a
     * height mod's void): enough to search there, never the whole void.
     */
    public static final int VOID_SEARCH_SLACK = 64;

    private HiveWorldHeight() {}

    /** The lowest Y real terrain can occupy in this dimension (its bedrock floor in vanilla shapes). */
    public static int terrainBottom(ServerLevel level) {
        var buildMin = level.getMinBuildHeight();
        var buildMax = level.getMaxBuildHeight();

        if (level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise) {
            var genMin = noise.getMinY();
            var genTop = genMin + noise.getGenDepth();

            // Trusted only when the noise range actually overlaps the world - a nonsensical generator falls back.
            if (genTop > buildMin && genMin < buildMax) {
                return Math.max(buildMin, genMin);
            }
        }

        return buildMin;
    }

    /** One past the highest Y terrain generation reaches (exclusive), clamped to the build limits. */
    public static int terrainTop(ServerLevel level) {
        var buildMin = level.getMinBuildHeight();
        var buildMax = level.getMaxBuildHeight();

        if (level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise) {
            var genMin = noise.getMinY();
            var genTop = genMin + noise.getGenDepth();

            if (genTop > buildMin && genMin < buildMax) {
                return Math.min(buildMax, genTop);
            }
        }

        return buildMax;
    }

    /**
     * The lowest Y a downward column search starting at {@code originY} should reach: the terrain floor - or, when the
     * origin is itself out in the void below it, {@link #VOID_SEARCH_SLACK} under the origin. Never below the build
     * floor. In a world without a height mod this is exactly {@code getMinBuildHeight() + 1}, as it always was.
     */
    public static int searchFloor(ServerLevel level, int originY) {
        var buildFloor = level.getMinBuildHeight() + 1;
        var terrainFloor = terrainBottom(level) + 1;
        return Math.max(buildFloor, Math.min(terrainFloor, originY - VOID_SEARCH_SLACK));
    }

    /**
     * Whether this dimension plays by the overworld's hive rules: the overworld itself, any dimension with the
     * overworld's dimension type, or a flat copy of it (e.g. the Superflat Dimension mod's
     * {@code superflatdimension:overworld}). The copy test is kept to flat generators: many modded dimensions borrow
     * overworld sky effects and keep their own rules.
     */
    public static boolean isOverworldLike(ServerLevel level) {
        if (level.dimension() == Level.OVERWORLD) {
            return true;
        }

        var type = level.dimensionTypeRegistration();

        if (type.is(BuiltinDimensionTypes.OVERWORLD) || type.is(BuiltinDimensionTypes.OVERWORLD_CAVES)) {
            return true;
        }

        return level.getChunkSource().getGenerator() instanceof FlatLevelSource
            && BuiltinDimensionTypes.OVERWORLD_EFFECTS.equals(type.value().effectsLocation());
    }
}
