package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.EggDutyGuard;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Lets any drone near a loose host inside the hive pick it up, like workers react to a loose egg; no party needed.
 * Guardrails: built structure only, not the whole claim (or drones would abandon chores for surface animals); only if
 * {@code HostLarder} has room; drones only (only they can carry a host); never while hauling an egg.
 */
public final class InteriorSweepDuty {

    private InteriorSweepDuty() {}

    /**
     * TPS guard: {@code isSweeper} backs a GOAP sensor and runs for every drone, so "is anything loose in here" is
     * cached per hive for this long. The free-spot answer is cached by {@code HostLarder}.
     */
    private static final long FREE_SPOT_TTL_TICKS = 40L; // 2 seconds

    /**
     * Per-hive cache of "is any loose host inside the built structure", refreshed at most every
     * {@link #FREE_SPOT_TTL_TICKS}, so idle drones skip the per-drone 32-radius scan in
     * {@code HostSensors.findCaptureTarget} when nothing is there. Parked and carried hosts are excluded, or a full
     * larder would hold the flag true forever.
     */
    private static final Map<com.alien.common.gameplay.hive.id.HiveLocationId, long[]> LOOSE_HOST_CACHE = new HashMap<>();

    /** Can this xenomorph take a host it finds lying around inside the hive? */
    public static boolean isSweeper(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return false;
        }

        // Only a drone can physically carry a host home.
        if (!xenomorph.getType().is(AlienEntityTypeTags.DRONES)) {
            return false;
        }

        // Egg first. A hauler mid-run does not drop its cargo for a cow.
        if (EggDutyGuard.isOnEggDuty(xenomorph)) {
            return false;
        }

        var location = HiveMemberLocationResolver.reserveReturnLocation(xenomorph);
        if (location == null || !location.isAlive()) {
            return false;
        }

        // Must be inside the hive ourselves; a cheap map lookup, so checked before the scans.
        if (!isInsideHive(location, xenomorph)) {
            return false;
        }

        // Nothing loose means nothing to do. Cached per hive.
        if (!hasLooseHostCached(serverLevel, location)) {
            return false;
        }

        // Nowhere to put it means don't pick it up. HostLarder caches this per hive and counts hosts already being
        // carried in, so two sweepers don't take two cows for one spot.
        return com.alien.common.gameplay.hive.party.HostLarder.hasRoomFor(serverLevel, location, xenomorph);
    }

    /** One entity query over the hive's footprint: any live, un-parked, un-carried non-alien inside? */
    private static boolean hasLooseHostCached(ServerLevel serverLevel, HiveLocation location) {
        long now = serverLevel.getGameTime();
        var entry = LOOSE_HOST_CACHE.get(location.id());
        if (entry != null && now - entry[0] < FREE_SPOT_TTL_TICKS) {
            return entry[1] != 0L;
        }
        boolean found = false;
        // Build-free has no pieces, so the footprint is the claim (see isInsideHive).
        var chunks = isBuildFree(location) ? location.claimedChunks() : location.structurePieceByChunk().keySet();
        if (!chunks.isEmpty()) {
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (var chunk : chunks) {
                minX = Math.min(minX, chunk.getMinBlockX());
                minZ = Math.min(minZ, chunk.getMinBlockZ());
                maxX = Math.max(maxX, chunk.getMaxBlockX());
                maxZ = Math.max(maxZ, chunk.getMaxBlockZ());
            }
            var box = new net.minecraft.world.phys.AABB(
                minX,
                location.hiveFloorY(),
                minZ,
                maxX + 1,
                location.hiveCeilingY() + 1,
                maxZ + 1
            );
            found = !serverLevel.getEntitiesOfClass(
                LivingEntity.class,
                box,
                candidate -> !(candidate instanceof com.alien.common.gameplay.entity.living.alien.Alien)
                    && candidate.isAlive()
                    && !candidate.isPassenger()
                    && !HostParking.isParked(candidate)
                    && isInsideHive(location, candidate)
            ).isEmpty();
        }
        LOOSE_HOST_CACHE.put(location.id(), new long[] { now, found ? 1L : 0L });
        LOOSE_HOST_CACHE.entrySet().removeIf(e -> now - e.getValue()[0] >= FREE_SPOT_TTL_TICKS * 10);
        return found;
    }

    /** The hive this xenomorph belongs to, or null. */
    public static @Nullable HiveLocation hiveOf(Xenomorph xenomorph) {
        var location = HiveMemberLocationResolver.reserveReturnLocation(xenomorph);
        return location != null && location.isAlive() ? location : null;
    }

    /**
     * Whether this entity is inside the hive's built interior ({@code structurePieceByChunk} + {@code withinSlab}), not
     * just the claim. Asked of a host (is it loose in the corridors?) and of a carrier (can it walk its captive
     * straight to the chamber?).
     */
    public static boolean isInsideHive(HiveLocation location, LivingEntity entity) {
        var pos = entity.blockPosition();
        // Build-free has no built structure, so the hive is its claim within its band (the same rule HiveVents uses).
        if (isBuildFree(location)) {
            return location.claimedChunks().contains(new ChunkPos(pos)) && location.withinSlab(pos.getY());
        }
        return location.structurePieceByChunk().containsKey(new ChunkPos(pos))
            && location.withinSlab(pos.getY());
    }

    private static boolean isBuildFree(HiveLocation location) {
        return com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive();
    }
}
