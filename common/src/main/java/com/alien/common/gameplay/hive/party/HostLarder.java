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
 * How much room a hive has left for hosts: its free host-chamber spots, less the hosts already on a carrier's back and
 * on their way in.
 * <p>
 * 🚨 Nov 13 - A HUNT TOOK MORE HOSTS THAN THE HIVE COULD HOLD. [tester log latest-54 + screenshot] "Drones with
 * captured villagers were stuck near the surface vent." A host chamber has {@link HostChamberSlots#HOSTS_PER_CHAMBER}
 * spots. The log shows a party of four deliver eight hosts in forty seconds - six donkeys and two villagers, to eight
 * different spots - and then nothing more, while the drones went on grabbing villagers from the village beside the
 * vent. A carrier that reaches the vent with no free spot keeps hold of its host and stands there ({@code
 * HostCaptureTask.deliverToHostChamber} returns without doing anything), with no log line to say why.
 * </p>
 * <p>
 * The rule was already written down - "Only if a chamber spot is free. Otherwise a drone grabs a cow and stands holding
 * it forever" ({@code InteriorSweepDuty}) - and was checked when a hunt is SENT and when a drone sweeps the hive's
 * corridors, but never while a hunt is OUT. A hunt runs for five minutes and each member takes host after host, so "one
 * spot was free when we left" says nothing about the ninth host.
 * </p>
 * <p>
 * Every place that asks "is there room" now asks here, so they cannot disagree: the capture sensor and the grab itself,
 * the corridor sweep, both dispatches, the delivery at the vent, and the hunt's own end. Room is counted per host, not
 * as yes or no: a free spot another carrier is already walking a host toward is not free.
 * </p>
 * <p>
 * ⭐ PERF. Counting free spots reads 1024 blocks per host chamber and asks for the entities at each spot, so the count
 * is kept for {@link #FREE_COUNT_TTL_TICKS} per hive and thrown away the moment a host is webbed in. Nothing asks
 * unless a host is being hunted, carried or swept up. Server thread only, like {@link HostClaims}.
 * </p>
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
     * {@return the hive this drone hands a host to} {@code DeliverHostAction} delivers by this answer and every "is
     * there room" check asks it, so the room that is checked is the room that is used.
     * <p>
     * A member of a party brings its host to the hive that SENT the party. Anyone else (a drone sweeping its own
     * corridors, a carrier whose hunt has ended) goes by the nearest hive, as delivery always did.
     * </p>
     * <p>
     * ⚠ Nov 13 - delivery used to be "the nearest hive" for everyone. Next to its own surface vent that is the same
     * hive; but a hunter that followed a villager toward another hive's ground would have carried it to THAT hive's
     * vent and webbed it into that hive's chamber - a rival's, in a border war - or, if the nearer location was a
     * daughter site with nothing built, stood holding it with no chamber to count.
     * </p>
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
        // Hives that are gone (or belong to a world that was left) drop out, so the map cannot grow for ever.
        FREE_COUNT.entrySet().removeIf(entry -> now < entry.getValue()[0] || now - entry.getValue()[0] >= FREE_COUNT_TTL_TICKS * 30);

        return free;
    }

    /**
     * {@return how many host spots this hive has free, counted now} For the one decision that should not rest on a
     * count up to a second old: a carrier about to go and wait somewhere else for a spot. Costs a full count - not for
     * anything that asks every tick.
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
     * {@return whether this hive can take one more host} A free spot that is not already spoken for by a carrier on its
     * way in.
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
     * Records that this drone has a host on its back for this hive. Called when it grabs one and again on every tick of
     * the delivery, so a carrier loaded from disk mid-haul is counted too.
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
