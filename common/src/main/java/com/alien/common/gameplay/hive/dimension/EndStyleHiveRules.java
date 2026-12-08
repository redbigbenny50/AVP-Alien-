package com.alien.common.gameplay.hive.dimension;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;

/**
 * Behaviour rules for End-style hives (geometry lives in {@link DimensionHiveProfiles}). In the End, and any dimension
 * type in {@code avp_alien:end_style_hive_dimensions}, a hive is a player-built fortress: no building except vents, no
 * natural queens, expansion, convoys, decay or accumulating economy. Banking is vent-only into one capless store, and a
 * hive reduced to pure bank is culled after {@link #CULL_GRACE_MILLIS} of real time. Every rule here means "today's
 * behaviour" outside end-style dimensions.
 */
public final class EndStyleHiveRules {

    private EndStyleHiveRules() {}

    /**
     * Modded dimensions opt into End-style hives by adding their dimension type to this tag. The End itself is always
     * end-style.
     */
    public static final TagKey<DimensionType> END_STYLE_DIMENSIONS = TagKey.create(
        Registries.DIMENSION_TYPE,
        ResourceLocation.fromNamespaceAndPath("avp_alien", "end_style_hive_dimensions")
    );

    /** Active worker ceiling per End hive - the hive's entire visible labor force. */
    public static final int ACTIVE_WORKER_CAP = 10;

    /** Half-height of the vertical slab band around the queen. */
    public static final int VERTICAL_SLAB_HALF_HEIGHT = 32;

    /** Physical standing-egg ceiling around the queen. */
    public static final int STANDING_EGG_CAP = 20;

    /**
     * A hive reduced to pure bank (no vents, no surface members) survives this long in real time; reconnecting it
     * clears the clock. Seven real days.
     */
    public static final long CULL_GRACE_MILLIS = 7L * 24L * 60L * 60L * 1000L;

    /**
     * Location-based form of {@link #isEndStyle} for the scan tasks. A location in an unloaded/unknown dimension
     * answers {@code false}, the safe direction.
     */
    public static boolean isEndStyle(
        net.minecraft.server.MinecraftServer server,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        var level = server.getLevel(location.dimension());
        return level != null && isEndStyle(level);
    }

    /** The single switch. Every rule below is phrased so that a {@code false} here means today's behavior. */
    public static boolean isEndStyle(ServerLevel level) {
        return level.dimension() == Level.END
            || level.dimensionTypeRegistration().is(END_STYLE_DIMENSIONS);
    }

    // ---- What an end-style hive may NOT do. Each gate reads as "true means blocked", so call sites stay honest ----

    /** Construction, carving, chambers, structure founding, catch-up building - all of it. */
    public static boolean forbidsConstruction(ServerLevel level) {
        return isEndStyle(level);
    }

    /** Surface parties, territory growth, daughter-hive founding, spread attempts - the player IS the expansion. */
    public static boolean forbidsExpansion(ServerLevel level) {
        return isEndStyle(level);
    }

    /** All four convoy types: raid, reinforcement, migration, rescue. Convoys path overland; the End is void. */
    public static boolean forbidsConvoys(ServerLevel level) {
        return isEndStyle(level);
    }

    /** Wild queens never take root here - hives are brought, not born. */
    public static boolean forbidsNaturalQueenSpawns(ServerLevel level) {
        return isEndStyle(level);
    }

    /**
     * The whole accumulator family: jelly production (royal and scourge), biomass generation, firewall stability,
     * reserve purchasing, queenless maturation.
     */
    public static boolean forbidsEconomy(ServerLevel level) {
        return isEndStyle(level);
    }

    /** Population-pressure decay and siege attrition - a fixed footprint needs neither; claims are permanent. */
    public static boolean forbidsDecay(ServerLevel level) {
        return isEndStyle(level);
    }

    /**
     * The empress apex economy: rescues, the network budget, the self-reveal and the dig-in levy (which would move the
     * player's hand-fed banked members). Hard-gated here so no future change reopens it.
     */
    public static boolean forbidsApexEconomy(ServerLevel level) {
        return isEndStyle(level);
    }

    /**
     * The nuked biome and irradiated conversion apply here too, but not its weather: no precipitation, ash snow or
     * fallout mob spawning.
     */
    public static boolean forbidsFalloutWeather(ServerLevel level) {
        return isEndStyle(level);
    }
}
