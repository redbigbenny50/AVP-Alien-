package com.alien.common.gameplay.hive.economy;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.EggCarrier;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;

/**
 * Relays a hive's egg backlog to its workers. An egg's pickup request is a game event heard only within 16 blocks
 * ({@code EggPickupRequestListener}), so in a large hive eggs far from the workers were never collected. This lets the
 * hive notice waiting eggs and assign a worker; {@code PickUpEggAction} and {@code DropOffEggAction} already handle
 * travel, ducts included.
 */
public final class EggHaulDispatch {

    /** Assignments per run. A backlog drains over a few passes rather than every idle worker leaving at once. */
    private static final int MAX_ASSIGNMENTS_PER_RUN = 3;

    /** Vertical reach around the hive floor - enough for the chamber band without scanning the whole column. */
    private static final int VERTICAL_REACH = 24;

    /** Path probes per egg before giving up on it this pass. Bounds the only real cost in here. */
    private static final int MAX_PATH_PROBES_PER_EGG = 3;

    private EggHaulDispatch() {
        throw new UnsupportedOperationException();
    }

    /**
     * Where waiting eggs are looked for: the built structure, or in build-free (which has none) the queen's chunk and
     * its neighbours plus the outlying clusters. Only claimed chunks are kept.
     */
    private static java.util.Set<ChunkPos> haulSourceChunks(HiveLocation location) {
        if (!com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) || location.isEndStyleHive()) {
            return location.structurePieceByChunk().keySet();
        }
        var center = new ChunkPos(location.centerPos());
        var chunks = new java.util.HashSet<ChunkPos>();
        for (var dx = -1; dx <= 1; dx++) {
            for (var dz = -1; dz <= 1; dz++) {
                chunks.add(new ChunkPos(center.x + dx, center.z + dz));
            }
        }
        chunks.addAll(com.alien.common.gameplay.hive.config.BuildFreeClusters.eggClusterChunks(location, center));
        chunks.retainAll(location.claimedChunks());
        return chunks;
    }

    /**
     * No hauling while the hive is fighting: a worker drops its egg when it picks a target, so every pass would re-hand
     * the same eggs. Hauling resumes 10 seconds after the last blow.
     */
    private static final long COMBAT_QUIET_TICKS = 200L;

    /**
     * An egg this relay handed out is not handed out again for this long, so an undone hand-off doesn't loop every
     * second. The egg's own 16-block pickup call is unaffected.
     */
    private static final long RELAY_BACKOFF_TICKS = 200L;

    /** When this relay last handed each egg out. Weak, so an egg that dies or unloads takes its entry with it. */
    private static final java.util.Map<Ovomorph, Long> RELAYED = new java.util.WeakHashMap<>();

    private static boolean recentlyRelayed(ServerLevel level, Ovomorph egg) {
        var at = RELAYED.get(egg);
        return at != null && level.getGameTime() - at < RELAY_BACKOFF_TICKS && level.getGameTime() >= at;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        var lastCombat = location.lastCombatDamageTick();

        if (lastCombat > 0L && level.getGameTime() - lastCombat < COMBAT_QUIET_TICKS) {
            return;
        }

        var structureChunks = haulSourceChunks(location);

        if (structureChunks.isEmpty()) {
            return;
        }

        var minChunkX = Integer.MAX_VALUE;
        var minChunkZ = Integer.MAX_VALUE;
        var maxChunkX = Integer.MIN_VALUE;
        var maxChunkZ = Integer.MIN_VALUE;

        for (var chunk : structureChunks) {
            minChunkX = Math.min(minChunkX, chunk.x);
            minChunkZ = Math.min(minChunkZ, chunk.z);
            maxChunkX = Math.max(maxChunkX, chunk.x);
            maxChunkZ = Math.max(maxChunkZ, chunk.z);
        }

        // Bounded by the structure, not the claim, which is mostly open terrain. Build-free centres the band on the
        // queen.
        var floorY = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()
            ? location.centerPos().getY()
            : location.hiveFloorY();
        var box = new AABB(
            minChunkX << 4,
            floorY - VERTICAL_REACH,
            minChunkZ << 4,
            (maxChunkX << 4) + 16,
            floorY + VERTICAL_REACH,
            (maxChunkZ << 4) + 16
        );

        // Unrooted, unclaimed eggs only. A shelved egg roots itself on purpose. pickupRequestAcknowledged stops every
        // pass handing the same egg to another carrier; a claim lapses after PICKUP_CLAIM_TIMEOUT_TICKS, so no egg is
        // stranded.
        var waiting = level.getEntitiesOfClass(
            Ovomorph.class,
            box,
            ovomorph -> ovomorph.isAlive()
                && !ovomorph.isPassenger()
                && !ovomorph.isRooted.get()
                && !ovomorph.pickupRequestAcknowledged
                && ovomorph.canBePickedUp()
                && !recentlyRelayed(level, ovomorph)
        );

        // The box is a hull, so filter back down to the structure chunks; otherwise eggs far out in open terrain get
        // chased.
        waiting.removeIf(ovomorph -> !structureChunks.contains(new ChunkPos(ovomorph.blockPosition())));

        if (waiting.isEmpty()) {
            return;
        }

        // Live workers only, never a spawn from reserves: the hive produces carriers on its own.
        var free = new ArrayList<Xenomorph>();

        for (var candidate : level.getEntitiesOfClass(Xenomorph.class, box, Xenomorph::isAlive)) {
            // A burster is an EggCarrier by type but its AI has no egg-hauling package, so an egg handed to it sat
            // claimed and unmoved until the claim lapsed, then went to it again.
            if (
                !(candidate instanceof EggCarrier carrier)
                    || candidate instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.burster.Burster
            ) {
                continue;
            }
            // Busy: already reserved an egg, carrying something, or fighting (a target drops the reservation next
            // tick). A held captive (chained, corded, netted, frozen, AI off) can't fetch one either.
            if (
                carrier.getEggPickupManager().getTargetOvomorphOrNull() != null
                    || !candidate.getPassengers().isEmpty()
                    || candidate.getTarget() != null
                    || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(candidate)
            ) {
                continue;
            }
            free.add(candidate);
        }

        if (free.isEmpty()) {
            return;
        }

        var assigned = 0;

        for (var egg : waiting) {
            if (assigned >= MAX_ASSIGNMENTS_PER_RUN || free.isEmpty()) {
                break;
            }

            // Nearest free worker that can actually reach this egg, in distance order. The path test is required: an
            // unreachable egg would otherwise be handed to every carrier in turn. Bounded by MAX_PATH_PROBES_PER_EGG.
            Xenomorph best = null;
            var probes = 0;
            var candidates = new ArrayList<>(free);
            candidates.sort(java.util.Comparator.comparingDouble(worker -> worker.distanceToSqr(egg)));

            for (var worker : candidates) {
                if (probes >= MAX_PATH_PROBES_PER_EGG) {
                    break;
                }

                // Not a worker that just failed to reach this egg (marked for 10 seconds). Checked before the path
                // probe.
                if (((EggCarrier) worker).getEggPickupManager().isRecentlyUnreachable(egg)) {
                    continue;
                }

                probes++;
                // Through a duct or on foot.
                if (com.alien.common.gameplay.hive.vent.DuctRouting.canReach(worker, egg.blockPosition(), false)) {
                    best = worker;
                    break;
                }
            }

            if (best == null) {
                continue; // nobody near can reach it - leave the egg for a worker that ends up closer
            }

            // setTargetOvomorph marks the egg acknowledged, so it stops broadcasting and no second worker claims it.
            ((EggCarrier) best).getEggPickupManager().setTargetOvomorph(egg);
            RELAYED.put(egg, level.getGameTime());
            free.remove(best);
            assigned++;
        }

        if (assigned > 0) {
            Alien.LOGGER.info(
                "Hive at {}: dispatched {} hauler(s) to {} waiting egg(s) out of earshot.",
                location.centerPos(),
                assigned,
                waiting.size()
            );
        }
    }
}
