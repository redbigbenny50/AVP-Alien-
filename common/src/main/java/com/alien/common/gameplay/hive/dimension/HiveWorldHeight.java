package com.alien.common.gameplay.hive.dimension;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;

/**
 * Where a dimension's GROUND actually is, as opposed to where its build limits are - and which dimensions play by the
 * overworld's rules.
 * <p>
 * ⚠⚠ Oct 23 - [stated] "this first mod changes the world height substantially. we want the alien mod to detect this and
 * adjust hive height accordingly ... right now a queen or daughter at the bottom of the world has to dig up 1000s of
 * blocks." Higher Heights (a datapack) widens the overworld and End to -2032..2032 and the Nether to 0..2032, but it
 * does NOT touch terrain generation: the ground, the caves and the bedrock floor are exactly where they were, with two
 * thousand blocks of void underneath. Everything that said "the bottom of the world" by reading the BUILD LIMIT was
 * therefore pointing into that void - the daughter-hive site search clamped its ceiling to y -1676 and sited hives
 * under the bedrock, the queen's floor and the support pillars reached for y -2031, and the column searches scanned two
 * thousand empty blocks per column.
 * </p>
 * <p>
 * ⭐ READ LIVE FROM THE DIMENSION'S OWN WORLD GENERATOR, so it follows ANY height mod and ANY height value with no
 * configuration. Never cached: the same id can mean a different world after a quit-to-title (see the note on
 * {@code SpreadZoneCheck.isFlatWorld}, where a cache keyed by dimension id was exactly that bug), and the answer is two
 * field reads.
 * </p>
 * <ul>
 * <li><b>Noise terrain</b> (every vanilla dimension and almost every modded one): the generator's own noise range,
 * clamped to the build limits. Vanilla overworld: -64..320, identical to its build limits - so a world without a height
 * mod gets exactly the numbers it always had.</li>
 * <li><b>Flat</b>: the layers start at the build bottom (vanilla fills them from the world's minimum), so the build
 * limits ARE the terrain range. ⚠ The flat generator reports {@code getMinY() == 0} whatever the world's real floor is,
 * which is why it is never trusted here.</li>
 * <li><b>Anything else</b>: the build limits - exactly the behaviour before this class existed.</li>
 * </ul>
 */
public final class HiveWorldHeight {

    /**
     * How far below its starting point a downward column search may still run when that start is itself below the
     * terrain - a base built out in a height mod's void. Without it such a base could never be searched at all; with
     * it, a search never walks the whole void either.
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
     * Whether this dimension plays by the OVERWORLD's hive rules: the overworld itself, any dimension built on the
     * overworld's dimension TYPE, and a flat copy of it.
     * <p>
     * ⚠ Oct 23 - [stated] "this mod makes a super flat dimension when this is installed all of the superflat rules
     * should apply to it there instead of breaking hives or being seeing as another dimension type." Superflat
     * Dimension adds {@code superflatdimension:overworld}, an overworld-type dimension on a flat generator. The flat
     * rules already applied (they read the generator), but everything that asked "is this THE overworld" by its NAME
     * answered no - so it got no normal strain, no natural queens, no first-queen guarantee and the modded-dimension
     * depth profile.
     * </p>
     * <p>
     * ⚠ The third test covers dimension-copy mods (Superflat Dimension depends on Dimension Fixer) that clone the
     * overworld's type under their own id. It is kept to FLAT generators on purpose: plenty of ordinary modded
     * dimensions borrow the overworld's sky effects, and those keep their own derived rules.
     * </p>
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
