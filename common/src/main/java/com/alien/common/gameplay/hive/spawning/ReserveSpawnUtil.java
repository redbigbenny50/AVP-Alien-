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

    /**
     * True while {@link #finalizeFreeSpawn} runs: {@code Alien.finalizeSpawn} then neither draws on, marks for, nor
     * joins the hive whose claim the spawn lands in.
     */
    private static final ThreadLocal<Boolean> FREE_SPAWN = ThreadLocal.withInitial(() -> false);

    public static boolean isFreeSpawn() {
        return FREE_SPAWN.get();
    }

    /**
     * Finalizes a mob conjured for free (a penalty raid, not a hive member): landing in any hive's claim must not debit
     * that hive's bank, mark the spawn as reserve-born or join the mob to that hive.
     */
    public static void finalizeFreeSpawn(
        net.minecraft.server.level.ServerLevel level,
        net.minecraft.world.entity.Mob mob,
        net.minecraft.core.BlockPos difficultyPos
    ) {
        FREE_SPAWN.set(true);
        try {
            mob.finalizeSpawn(
                level,
                level.getCurrentDifficultyAt(difficultyPos),
                net.minecraft.world.entity.MobSpawnType.MOB_SUMMONED,
                null
            );
        } finally {
            FREE_SPAWN.set(false);
        }
    }

    /**
     * The hive paying for the spawn under way (set by the payer-aware {@link #finalizePrepaidSpawn} overload and
     * {@link #paidByLineageOf}). While set, {@code Alien.finalizeSpawn} leaves any other hive whose claim the spawn
     * lands in alone: no bank draw, no leader genes, no joining. Null means no payer is known (old behaviour).
     */
    private static final ThreadLocal<com.alien.common.gameplay.hive.location.HiveLocation> PAYER = new ThreadLocal<>();

    /** Whether the payer's whole lineage counts as home (convoys moving to a sister location), not just the payer. */
    private static final ThreadLocal<Boolean> PAYER_LINEAGE_WIDE = ThreadLocal.withInitial(() -> false);

    /** Whether a spawn landing in {@code locationAtPos} belongs to another hive than the one paying for it. */
    public static boolean isForeignToPayer(com.alien.common.gameplay.hive.location.HiveLocation locationAtPos) {
        var payer = PAYER.get();
        if (payer == null || locationAtPos == null || locationAtPos == payer) {
            return false;
        }
        if (PAYER_LINEAGE_WIDE.get()) {
            return !java.util.Objects.equals(payer.lineageFactionId(), locationAtPos.lineageFactionId());
        }
        return !payer.id().equals(locationAtPos.id());
    }

    /**
     * Runs {@code body} with every prepaid spawn in it paid for by {@code payer}'s lineage: members landing in a claim
     * of that lineage join it as usual, members landing in another lineage's claim stay out of it (convoys and raids).
     */
    public static <T> T paidByLineageOf(
        @org.jetbrains.annotations.Nullable com.alien.common.gameplay.hive.location.HiveLocation payer,
        java.util.function.Supplier<T> body
    ) {
        var previousPayer = PAYER.get();
        var previousWide = PAYER_LINEAGE_WIDE.get();
        PAYER.set(payer);
        PAYER_LINEAGE_WIDE.set(true);
        try {
            return body.get();
        } finally {
            PAYER.set(previousPayer);
            PAYER_LINEAGE_WIDE.set(previousWide);
        }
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
        if (locationAtPos != null && isForeignToPayer(locationAtPos)) {
            locationAtPos = null; // another hive's claim: finalizeSpawn leaves it alone, so there is nothing to refund
        }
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

    /**
     * As
     * {@link #finalizePrepaidSpawn(net.minecraft.server.level.ServerLevel, net.minecraft.world.entity.Mob, net.minecraft.core.BlockPos)},
     * for a member {@code payer} sent out (a party): if it lands in another hive's claim it does not join that hive,
     * draw on its bank or copy its leader's genes. Wherever it lands it ends up a member of {@code payer}:
     * Alien.finalizeSpawn only joins a hive whose claim the spawn stands in, and a party member that belonged to no
     * hive was neither banked when its chunk unloaded nor adopted again, so the hive lost it for good.
     */
    public static void finalizePrepaidSpawn(
        net.minecraft.server.level.ServerLevel level,
        net.minecraft.world.entity.Mob mob,
        net.minecraft.core.BlockPos spawnPos,
        @org.jetbrains.annotations.Nullable com.alien.common.gameplay.hive.location.HiveLocation payer
    ) {
        var previousPayer = PAYER.get();
        var previousWide = PAYER_LINEAGE_WIDE.get();
        PAYER.set(payer);
        PAYER_LINEAGE_WIDE.set(false);
        try {
            finalizePrepaidSpawn(level, mob, spawnPos);
        } finally {
            PAYER.set(previousPayer);
            PAYER_LINEAGE_WIDE.set(previousWide);
        }
        // Landed outside the payer's claim (open ground, or a rival's claim): join the payer, as a spawn at its vent
        // would. Idempotent when finalizeSpawn already joined it.
        if (
            payer != null
                && payer.isAlive()
                && !mob.isRemoved()
                && mob.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.XENOMORPHS)
        ) {
            com.alien.common.gameplay.hive.faction.LocationMembership.join(payer, mob);
        }
    }
}
