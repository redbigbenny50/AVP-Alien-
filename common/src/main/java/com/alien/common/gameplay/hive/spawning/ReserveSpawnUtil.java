package com.alien.common.gameplay.hive.spawning;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier;
import net.minecraft.world.entity.Entity;

public final class ReserveSpawnUtil {

    private ReserveSpawnUtil() {}

    /**
     * True while {@code HiveLoadedSpawner.trySpawnFromReserves} materialises a member from the fungible bank, which
     * applies the seated royal's genes itself; {@code Alien.finalizeSpawn} then skips its own leader-gene copy so they
     * are not applied twice. Summoned and spawn-egged xenos keep the leader copy.
     */
    private static final ThreadLocal<Boolean> SEATED_ROYAL_GENES_PENDING = ThreadLocal.withInitial(() -> false);

    public static boolean isSeatedRoyalGenesPending() {
        return SEATED_ROYAL_GENES_PENDING.get();
    }

    public static void setSeatedRoyalGenesPending(boolean pending) {
        SEATED_ROYAL_GENES_PENDING.set(pending);
    }

    public static void markSpawnedFromReserves(Entity entity) {
        if (entity instanceof Alien alien) {
            alien.getMoltingManager().skipToFullMaturity();
        }
        if (entity instanceof Carrier carrier) {
            carrier.queueReserveFacehuggerPayload();
        }
    }

    /**
     * Finalizes a member the hive has already paid for; use this instead of {@code mob.finalizeSpawn(...)} wherever a
     * composition was drained first. Spawning at a vent inside the claim makes {@code Alien.finalizeSpawn} debit the
     * bank a second time and mark the spawn again (doubling carrier hugger payloads). The bank is read before and
     * after, any extra debit refunded, and the spawn marked exactly once.
     */
    public static void finalizePrepaidSpawn(
        net.minecraft.server.level.ServerLevel level,
        net.minecraft.world.entity.Mob mob,
        net.minecraft.core.BlockPos spawnPos
    ) {
        var locationAtPos = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.getByChunk(
            level.dimension(),
            new net.minecraft.world.level.ChunkPos(spawnPos)
        );
        var bankBefore = locationAtPos == null ? -1 : locationAtPos.localReserves().getCount();

        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(spawnPos), net.minecraft.world.entity.MobSpawnType.MOB_SUMMONED, null);

        if (locationAtPos != null && locationAtPos.localReserves().getCount() < bankBefore) {
            // Charged again for a member the composition already withdrew: refund it, and don't mark (finalizeSpawn
            // already did).
            locationAtPos.localReserves().addReturningMember(mob.getType(), 1);
            return;
        }

        markSpawnedFromReserves(mob);
    }
}
