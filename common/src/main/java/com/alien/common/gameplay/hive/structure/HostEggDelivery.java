package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.alien.Host;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Finds the host-chamber cell the next egg should go to: the {@code eggDropFor} cell in front of an embedded host that
 * is ready. The egg then opens and the facehugger attaches through the normal ovomorph and facehugger systems. The
 * settle delay runs from the host's persisted embed time ({@link Host#getEmbedGameTime()}, set by
 * {@link HostParking#embed}).
 */
public final class HostEggDelivery {

    private HostEggDelivery() {}

    /** Wait this long after a host is embedded before an egg is routed to it (host may still be arriving). */
    private static final long SETTLE_TICKS = 20L * 20L;

    private static final double HOST_SCAN_RADIUS = 0.5;

    private static final double EGG_DROP_SCAN_RADIUS = 0.5;

    /**
     * Search box for the egg stamped for a host's drop cell; only an egg whose {@link Ovomorph#getHostDropTarget()
     * stamp} names that exact cell counts. Sized for a full cross-hive haul (~72 blocks measured); a stamped egg beyond
     * it is just missed, and the ferry cooldown plus the occupied-cell check correct any duplicate.
     */
    private static final double INBOUND_EGG_RADIUS = 96.0;

    /**
     * Ferry query: does any host need a new egg released? A free host settled at least {@link #SETTLE_TICKS} with no
     * egg in its drop cell and none inbound. Don't use this to route a carrier already holding an egg (its own egg
     * counts as inbound); use {@link #findHostDropForCarrier}.
     */
    public static Optional<BlockPos> findAwaitingHostEggDrop(ServerLevel level, HiveLocation location) {
        return findHostDrop(level, location, null);
    }

    /**
     * Routing query: where does this carrier take the egg it holds? Same as the ferry query, but ignores the carrier's
     * own egg in the inbound test.
     */
    public static Optional<BlockPos> findHostDropForCarrier(ServerLevel level, HiveLocation location, Ovomorph carriedEgg) {
        return findHostDrop(level, location, carriedEgg);
    }

    /** Shared core. {@code ignoreEgg}, when non-null, is excluded from the inbound test. */
    private static Optional<BlockPos> findHostDrop(ServerLevel level, HiveLocation location, @Nullable Ovomorph ignoreEgg) {
        long now = level.getGameTime();
        // allHostSpots, not hostChamberGroups: the chamber walk is empty in build-free mode. Same spots and order
        // otherwise.
        for (var spot : HostChamberSlots.allHostSpots(level, location)) {
            var host = freeHostAt(level, spot.pos());
            if (host == null) {
                continue;
            }
            var eggDrop = HostChamberSlots.eggDropFor(spot);
            if (hasOvomorphAt(level, eggDrop) || hasInboundEgg(level, eggDrop, ignoreEgg)) {
                continue; // already has its egg, or its stamped egg is on the way
            }
            long embedTime = ((Host) host).getEmbedGameTime();
            if (embedTime != Long.MIN_VALUE && now - embedTime >= SETTLE_TICKS) {
                return Optional.of(eggDrop);
            }
        }
        return Optional.empty();
    }

    private static @Nullable LivingEntity freeHostAt(ServerLevel level, BlockPos spot) {
        var box = new AABB(spot).inflate(HOST_SCAN_RADIUS);
        for (var entity : level.getEntitiesOfClass(LivingEntity.class, box)) {
            if (entity.getType().is(AlienEntityTypeTags.ALIENS)) {
                continue;
            }
            if (
                AlienPredicates.isHost(entity)
                    && entity.isAlive()
                    && !AlienPredicates.hasEmbryo(entity)
                    && !hasParasitePassenger(entity)
            ) {
                return entity;
            }
        }
        return null;
    }

    private static boolean hasParasitePassenger(LivingEntity host) {
        for (var passenger : host.getPassengers()) {
            if (passenger.getType().is(AlienEntityTypeTags.PARASITES)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOvomorphAt(ServerLevel level, BlockPos pos) {
        return !level.getEntitiesOfClass(Ovomorph.class, new AABB(pos).inflate(EGG_DROP_SCAN_RADIUS)).isEmpty();
    }

    /**
     * Whether the egg stamped for this drop cell (other than {@code ignoreEgg}) is still in flight. Identity, not
     * proximity: unrelated eggs nearby (a fresh clutch, nursery hauls) must not count as inbound.
     */
    private static boolean hasInboundEgg(ServerLevel level, BlockPos eggDrop, @Nullable Ovomorph ignoreEgg) {
        var box = new AABB(eggDrop).inflate(INBOUND_EGG_RADIUS);
        return !level.getEntitiesOfClass(
            Ovomorph.class,
            box,
            egg -> egg != ignoreEgg && egg.isHostBoundInTransit(eggDrop)
        ).isEmpty();
    }

    /**
     * Whether {@code dropCell} still wants its stamped egg: a real host egg-drop cell whose spot holds a live,
     * un-implanted, parasite-free host, with no ovomorph already in the cell. Carriers re-check this each search and
     * fall back to nursery routing when it fails.
     */
    public static boolean isHostDropStillValid(ServerLevel level, HiveLocation location, BlockPos dropCell) {
        for (var spot : HostChamberSlots.allHostSpots(level, location)) {
            if (!HostChamberSlots.eggDropFor(spot).equals(dropCell)) {
                continue;
            }
            return freeHostAt(level, spot.pos()) != null && !hasOvomorphAt(level, dropCell);
        }
        return false;
    }
}
