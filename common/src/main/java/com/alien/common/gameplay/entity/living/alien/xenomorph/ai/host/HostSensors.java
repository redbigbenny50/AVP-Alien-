package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.party.HostCaptureRules;
import com.alien.common.gameplay.hive.party.HostClaims;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.world.entity.LivingEntity;

/**
 * GOAP state for the host-capture arc: is there a host worth taking, and are we already carrying one.
 * <p>
 * There are exactly TWO ways a xenomorph is allowed to want a host:
 * <ol>
 * <li>It was <b>dispatched on a host hunt</b> ({@link HostHuntDuty}) - an expedition out into the world.</li>
 * <li>It is a drone doing chores and there is a host <b>loose inside the hive</b> ({@link InteriorSweepDuty}) - a cow
 * that wandered in through a vent, or a captive someone cut out of the webbing.</li>
 * </ol>
 * Everything else ignores hosts entirely, so a worker never wanders off across the claim to grab a sheep out of a
 * field.
 */
public final class HostSensors {

    private HostSensors() {}

    /** How far a host-hunt drone will look for something to carry home. */
    public static final double HOST_SEARCH_RADIUS = 32.0;

    public static final Sensor.Mono<Xenomorph, Boolean> HAS_TARGET_HOST = Sensors.map(
        StateKey.sensed("has_target_host"),
        HostSensors::hasTargetHost
    );

    /**
     * ⭐ Oct 1 - THE SCAN IS MEMOISED, THE GUARDS ARE NOT. {@code findCaptureTarget} is an entity query over a 32-block
     * box with claim and reachability filters, and this sensor ran it for every hunting or sweeping drone every tick.
     * <p>
     * ⚠ Deliberately NOT {@code Sensors.every} on the whole sensor: "already carrying a host" must stay live - holding
     * a stale "has a target" while the drone carries one is exactly the capture/deliver flicker documented below. So
     * the carry check runs every tick, and a remembered target is re-validated (alive, not being carried, not claimed
     * by another drone) before it is believed. {@code CaptureHostAction} resolves its own target live, so the path
     * always goes to the real host - this only decides whether to plan a capture, up to half a second later.
     * </p>
     */
    private static boolean hasTargetHost(Xenomorph xenomorph) {
        if (isCarryingHost(xenomorph)) {
            return false;
        }
        var remembered = TARGET_SCAN.get(
            xenomorph,
            xenomorph.level(),
            () -> new java.lang.ref.WeakReference<>(findCaptureTarget(xenomorph))
        ).get();
        return remembered != null
            && remembered.isAlive()
            && !remembered.isPassenger()
            && !HostClaims.isClaimedByOther(remembered, xenomorph);
    }

    private static final com.alien.common.gameplay.entity.living.alien.xenomorph.ai.SensorMemo<Xenomorph, java.lang.ref.WeakReference<LivingEntity>> TARGET_SCAN =
        new com.alien.common.gameplay.entity.living.alien.xenomorph.ai.SensorMemo<>(10);

    public static final Sensor.Mono<Xenomorph, Boolean> IS_CARRYING_HOST = Sensors.map(
        StateKey.sensed("is_carrying_host"),
        HostSensors::isCarryingHost
    );

    /** True if this xenomorph already has a captured host riding it. */
    public static boolean isCarryingHost(Xenomorph xenomorph) {
        return xenomorph.getPassengers()
            .stream()
            .anyMatch(passenger -> passenger.getType().is(AlienEntityTypeTags.HOSTS));
    }

    /**
     * The best host for this xenomorph to capture, or null.
     * <p>
     * A dispatched host-hunt member may take a host anywhere. A drone doing chores may ONLY take one that is loose
     * inside the hive's built interior - never one out in the claim, or the whole workforce downs tools and goes
     * cow-fetching.
     * <p>
     * Hosts already claimed by another drone are invisible here (see {@link HostClaims}). Every candidate is scored
     * identically, so without that filter the whole party walks past two viable hosts to pile onto one.
     */
    public static LivingEntity findCaptureTarget(Xenomorph xenomorph) {
        // Already got one? Then there is nothing to hunt - go and DELIVER it. Without this the drone still sees the
        // host on its own back as a valid quarry: HAS_TARGET_HOST and IS_CARRYING_HOST are both true at once, the
        // planner flickers between CAPTURE and DELIVER, and the drone "chases" the captive it is already holding -
        // which is the wandering, and the speeding-up-and-slowing-down (chaseSpeedFor recomputing against a target
        // that moves with it).
        if (isCarryingHost(xenomorph)) {
            return null;
        }

        var onHostHunt = HostHuntDuty.isOnHostHunt(xenomorph);
        var sweeping = !onHostHunt && InteriorSweepDuty.isSweeper(xenomorph);

        if (!onHostHunt && !sweeping) {
            return null;
        }

        // A sweeper only sees what is loose INSIDE the hive.
        var hive = sweeping ? InteriorSweepDuty.hiveOf(xenomorph) : null;
        if (sweeping && hive == null) {
            return null;
        }

        // 🚨 Nov 13 - NOWHERE TO PUT IT = DO NOT TAKE IT, AND THAT GOES FOR A HUNT THAT IS ALREADY OUT. [tester log
        // latest-54] a party of four filled the host chamber's eight spots in forty seconds and went on grabbing
        // villagers; every carrier after the eighth stood at the surface vent holding its host. The hunt was only
        // checked for room when it was SENT. Now each drone asks before every quarry, and the answer counts the hosts
        // other carriers are already bringing in (HostLarder). Checked before the entity scan below: with the larder
        // full the scan is not run at all. CaptureHostAction asks this method again on the tick it grabs, so two
        // drones cannot both take a host for the last spot.
        if (xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            // The hive the host would be DELIVERED to - the one whose room matters.
            var larder = com.alien.common.gameplay.hive.party.HostLarder.deliveryLocation(xenomorph);

            if (larder != null && !com.alien.common.gameplay.hive.party.HostLarder.hasRoomFor(serverLevel, larder, xenomorph)) {
                return null;
            }
        }

        var box = xenomorph.getBoundingBox().inflate(HOST_SEARCH_RADIUS);
        var candidates = xenomorph.level()
            .getEntitiesOfClass(LivingEntity.class, box)
            .stream()
            .filter(candidate -> !sweeping || InteriorSweepDuty.isInsideHive(hive, candidate))
            .filter(candidate -> !HostClaims.isClaimedByOther(candidate, xenomorph))
            .filter(candidate -> !HostClaims.isUnreachableFor(candidate, xenomorph))
            .toList();
        return HostCaptureRules.pickTarget(xenomorph, candidates);
    }
}
