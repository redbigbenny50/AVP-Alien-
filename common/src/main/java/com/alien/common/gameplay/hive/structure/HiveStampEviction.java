package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

/**
 * When a hive piece stamps its footprint, removes hostile non-alien mobs in the slab band; construction changes only
 * blocks, so cave mobs would otherwise survive inside the dark halls. The spawn-suppression mixin handles new spawns.
 */
public final class HiveStampEviction {

    /** Height of a hive's structure band. Public: SpreadZoneCheck derives its minimum burial depth from it. */
    public static final int SLAB_BAND_BLOCKS = 16;

    private HiveStampEviction() {}

    /**
     * Only ordinary vanilla hostiles that would despawn anyway: never another mod's mobs (a yautja and its gear),
     * bosses, or anything named, leashed, kept or riding. Those were deleted with no drops.
     */
    private static boolean isCaveVermin(Monster monster) {
        var key = EntityType.getKey(monster.getType());

        return "minecraft".equals(key.getNamespace())
            && !monster.requiresCustomPersistence()
            && !monster.isPersistenceRequired()
            && !monster.hasCustomName()
            && !monster.isLeashed()
            && !monster.isPassenger()
            && !monster.isVehicle()
            && !(monster instanceof net.minecraft.world.entity.monster.warden.Warden)
            && !(monster instanceof net.minecraft.world.entity.boss.wither.WitherBoss)
            && !(monster instanceof net.minecraft.world.entity.monster.ElderGuardian);
    }

    public static void evict(ServerLevel level, HiveLocation location, Iterable<ChunkPos> footprint) {
        int floorY = location.hiveFloorY();
        int evicted = 0;
        for (var chunkPos : footprint) {
            if (!level.isLoaded(chunkPos.getWorldPosition())) {
                continue;
            }
            var box = new AABB(
                chunkPos.getMinBlockX(),
                floorY - 1,
                chunkPos.getMinBlockZ(),
                chunkPos.getMaxBlockX() + 1,
                floorY + SLAB_BAND_BLOCKS + 1,
                chunkPos.getMaxBlockZ() + 1
            );
            for (
                var monster : level.getEntitiesOfClass(
                    Monster.class,
                    box,
                    m -> m.isAlive() && isCaveVermin(m)
                )
            ) {
                monster.discard();
                evicted++;
            }
        }
        if (evicted > 0) {
            Alien.LOGGER.info(
                "Hive at {}: evicted {} hostile mob(s) from a stamped footprint.",
                location.centerPos(),
                evicted
            );
        }
    }
}
