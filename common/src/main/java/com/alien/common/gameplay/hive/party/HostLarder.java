package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.structure.HostChamberSlots;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * How much room a hive has left for hosts: free host-chamber spots minus hosts already being carried in. Every "is
 * there room" check asks here (capture sensor, grab, corridor sweep, dispatches, vent delivery, hunt end) so they can't
 * disagree, and it is checked while a hunt is out too, or drones end up stuck at the vent holding hosts. Counting reads
 * every block of each host chamber, so the count is cached for {@link #FREE_COUNT_TTL_TICKS} per hive and dropped when
 * a host is webbed in. Server thread only, like {@link HostClaims}.
 */
public final class HostLarder {

    private HostLarder() {}

    /** How long a hive's free-spot count is reused: one second. A delivery throws it away at once. */
    private static final long FREE_COUNT_TTL_TICKS = 20L;

    /** Per hive: the game time of the count, and the count. */
    private static final Map<HiveLocationId, long[]> FREE_COUNT = new HashMap<>();

    /**
     * Carriers with a host on their back, and the hive each is bringing it to. Weak, and checked on every read: a
     * carrier that died, unloaded or lost its host stops counting by itself.
     */
    private static final Map<Alien, HiveLocationId> IN_TRANSIT = new WeakHashMap<>();

    /**
     * {@return the hive this drone hands a host to} {@code DeliverHostAction} delivers here and every room check asks
     * it, so the room checked is the room used. A party member delivers to the hive that sent the party (not a nearer
     * rival or empty daughter site); anyone else goes to the nearest hive.
     *
     * @param carrier the drone
     */
    public static @Nullable HiveLocation deliveryLocation(Alien carrier) {
        if (!(carrier.level() instanceof ServerLevel serverLevel)) {
            return null;
        }

        var membership = carrier.partyMembership();

        if (membership != null) {
            var home = HiveLocationRegistry.INSTANCE.get(membership.sourceLocationId());

            if (home != null && home.isAlive() && home.dimension().equals(serverLevel.dimension())) {
                return home;
            }
        }

        return HiveLocationRegistry.INSTANCE.findNearestInDim(serverLevel.dimension(), carrier.blockPosition());
    }

    /**
     * {@return how many host spots this hive has free} Zero when its host chambers are full, not built, or not loaded.
     * At most one second old.
     *
     * @param level    the hive's level
     * @param location the hive
     */
    public static int freeSpots(ServerLevel level, HiveLocation location) {
        var now = level.getGameTime();
        var cached = FREE_COUNT.get(location.id());

        if (cached != null && now >= cached[0] && now - cached[0] < FREE_COUNT_TTL_TICKS) {
            return (int) cached[1];
        }

        var free = HostChamberSlots.freeSpotCount(level, location);
        FREE_COUNT.put(location.id(), new long[] { now, free });
        // Drop hives that are gone (or from a world that was left) so the map can't grow forever.
        FREE_COUNT.entrySet().removeIf(entry -> now < entry.getValue()[0] || now - entry.getValue()[0] >= FREE_COUNT_TTL_TICKS * 30);

        return free;
    }

    /**
     * {@return how many host spots this hive has free, counted now} For a carrier deciding to wait elsewhere, which
     * shouldn't rest on a cached count. Costs a full count, so not for anything that asks every tick.
     *
     * @param level    the hive's level
     * @param location the hive
     */
    public static int recountFreeSpots(ServerLevel level, HiveLocation location) {
        FREE_COUNT.remove(location.id());

        return freeSpots(level, location);
    }

    /**
     * {@return how many carriers are bringing a host to this hive right now}
     *
     * @param location the hive
     * @param except   a carrier not to count (the one asking), or null
     */
    public static int carriersInTransit(HiveLocation location, @Nullable Alien except) {
        var count = 0;
        var entries = IN_TRANSIT.entrySet().iterator();

        while (entries.hasNext()) {
            var entry = entries.next();
            var carrier = entry.getKey();

            if (carrier == null || carrier.isRemoved() || !carrier.isAlive() || !HostCaptureTask.isCarryingHost(carrier)) {
                entries.remove();
                continue;
            }

            if (carrier != except && location.id().equals(entry.getValue())) {
                count++;
            }
        }

        return count;
    }

    /**
     * {@return whether this hive can take one more host} A free spot not already spoken for by a carrier on its way in.
     *
     * @param level    the hive's level
     * @param location the hive
     * @param captor   the drone that would take the host (never counted against itself), or null for the hive itself
     */
    public static boolean hasRoomFor(ServerLevel level, HiveLocation location, @Nullable Alien captor) {
        var free = freeSpots(level, location);

        return free > 0 && free > carriersInTransit(location, captor);
    }

    /**
     * Records that this drone has a host on its back for this hive. Called on the grab and every delivery tick, so a
     * carrier loaded from disk mid-haul is counted too.
     *
     * @param carrier  the drone
     * @param location the hive the host is going to
     */
    public static void noteCarrying(Alien carrier, HiveLocation location) {
        IN_TRANSIT.put(carrier, location.id());
    }

    /**
     * Records that a host was webbed into this hive: the carrier stops counting, and the free count is taken afresh.
     *
     * @param carrier  the drone that delivered it
     * @param location the hive
     */
    public static void noteDelivered(Alien carrier, HiveLocation location) {
        IN_TRANSIT.remove(carrier);
        FREE_COUNT.remove(location.id());
    }
}
