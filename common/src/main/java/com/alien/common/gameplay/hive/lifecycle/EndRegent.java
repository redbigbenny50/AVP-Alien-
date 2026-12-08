package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;

/**
 * End-style royal succession. When a queen or empress of an end-style hive dies, a regent praetorian rises at the death
 * spot: from the bank if one is stocked, otherwise spawned fresh. She is persistent and holds the hive until the player
 * force-evolves her or summons a new queen. The hive dies only when the bank runs dry and the cull clock
 * (EndHiveTickTask) runs out.
 */
public final class EndRegent {

    private EndRegent() {}

    /** Called from the entity base's die() for QUEENS-tag deaths in end-style dimensions. */
    public static void onRoyalDied(ServerLevel level, com.alien.common.gameplay.entity.living.alien.Alien royal) {
        var location = locationOf(level, royal);
        if (location == null || !location.isEndStyleHive() || !location.isAlive()) {
            return;
        }

        var praetorianType = praetorianTypeFor(location);
        if (praetorianType == null) {
            return;
        }

        var pos = royal.blockPosition();

        // Bank first: the exact praetorian the player supplied walks out to take the throne room.
        var regent = HiveLoadedSpawner.trySpawnFromReserves(level, location, praetorianType, pos);
        if (regent == null) {
            // None stocked, so spawn one. MOB_SUMMONED runs finalizeSpawn, which auto-joins her to the location like
            // every other arrival.
            var fresh = praetorianType.create(level);
            if (fresh == null) {
                return;
            }
            fresh.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, royal.getYRot(), 0.0F);
            if (fresh instanceof net.minecraft.world.entity.Mob mob) {
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.MOB_SUMMONED, null);
            }
            level.addFreshEntity(fresh);
            regent = fresh;
        }

        if (regent instanceof com.alien.common.gameplay.entity.living.alien.Alien alienRegent) {
            alienRegent.setPersistenceRequired();
        }

        Alien.LOGGER.info(
            "End hive at {}: the {} has fallen - a regent praetorian rises at {}. The fortress holds on its bank.",
            location.centerPos(),
            royal.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.EMPRESSES) ? "empress" : "queen",
            pos
        );
    }

    private static HiveLocation locationOf(ServerLevel level, com.alien.common.gameplay.entity.living.alien.Alien royal) {
        // Membership first; the chunk she died in is the fallback (a royal fighting at the territory edge is still
        // ours).
        for (var factionId : Alien.MOD.factions().getFactionIds(royal.getUUID())) {
            if (HiveLocationIds.isHiveLocationId(factionId)) {
                var location = HiveLocationRegistry.INSTANCE.get(
                    com.alien.common.gameplay.hive.id.HiveLocationId.of(factionId)
                );
                if (location != null) {
                    return location;
                }
            }
        }
        return HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(royal.blockPosition()));
    }

    private static EntityType<?> praetorianTypeFor(HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        return switch (variant) {
            case NORMAL -> com.alien.common.registry.init.AlienEntityTypes.PRAETORIAN.get();
            case NETHER -> com.alien.common.registry.init.AlienEntityTypes.NETHER_PRAETORIAN.get();
            case ABERRANT -> com.alien.common.registry.init.AlienEntityTypes.ABERRANT_PRAETORIAN.get();
            case IRRADIATED -> com.alien.common.registry.init.AlienEntityTypes.IRRADIATED_PRAETORIAN.get();
        };
    }
}
