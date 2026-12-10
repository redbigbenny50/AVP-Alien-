package com.alien.common.gameplay.hive.spawning;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

/**
 * Spawn gating for hive locations: a position must be inside one of a location's claimed chunks, and the location must
 * hold the requested type in its local reserves. No caste-distance limits. Returns the matching {@link HiveLocation} so
 * the caller can debit reserves on the actual spawn.
 */
public final class HiveLocationSpawnGate {

    private HiveLocationSpawnGate() {}

    /** How far below the terrain surface a hive spawn must be, so the brood stays underground. */
    private static final int SURFACE_CLEARANCE = 2;

    public static @Nullable HiveLocation findSpawnableLocation(
        LevelAccessor level,
        EntityType<?> entityType,
        BlockPos pos
    ) {
        var location = locationContaining(level, pos);
        if (location == null) {
            return null;
        }

        // Slab clamp for the natural/resin spawn path only; locationContaining is shared with egg laying, resin spread
        // and despawn routing, which must work through the whole claimed column.
        if (!location.withinSlab(pos.getY())) {
            return null;
        }
        // ...and never at or near the terrain surface: the slab is a fixed 16 blocks, so a shallow hive's band can poke
        // above ground. Uses the terrain height rather than canSeeSky, which misses spots under trees or overhangs.
        // Build-free hives skip this: their band is bounded on both sides by the config, and a hive founded in a
        // courtyard, on a rooftop or in an open hangar has every floor at the surface, so it would never spawn at all.
        var buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive();
        if (!buildFree) {
            var surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ());
            if (pos.getY() >= surfaceY - SURFACE_CLEARANCE) {
                return null;
            }
        }

        if (!location.localReserves().canSpawn(entityType)) {
            return null;
        }

        return location;
    }

    /**
     * Lightweight containment check for "is in a hive" predicates (egg laying, resin spread, despawn routing): no
     * reserves check, just which location owns the chunk.
     */
    public static @Nullable HiveLocation locationContaining(LevelAccessor level, BlockPos pos) {
        if (!(level instanceof Level concreteLevel)) {
            return null;
        }
        var chunk = new net.minecraft.world.level.ChunkPos(pos);
        var hit = HiveLocationRegistry.INSTANCE.getByChunk(concreteLevel.dimension(), chunk);
        if (hit == null || !hit.isAlive()) {
            return null;
        }
        return hit;
    }
}
