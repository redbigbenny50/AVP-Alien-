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
 * GOAP state for host capture. A xenomorph only wants a host if it was sent on a host hunt ({@link HostHuntDuty}) or is
 * a chore drone and a host is loose inside the hive ({@link InteriorSweepDuty}); otherwise workers would wander the
 * claim grabbing livestock.
 */
public final class HostSensors {

    private HostSensors() {}

    /** How far a host-hunt drone looks for something to carry home, in blocks. */
    public static final double HOST_SEARCH_RADIUS = 32.0;

    public static final Sensor.Mono<Xenomorph, Boolean> HAS_TARGET_HOST = Sensors.map(
        StateKey.sensed("has_target_host"),
        HostSensors::hasTargetHost
    );

    /**
     * The entity scan is memoised for 10 ticks; the guards are not. The carry check runs every tick (a stale "has
     * target" while carrying causes capture/deliver flicker), and a remembered target is re-checked (alive, not
     * carried, not claimed by another drone). {@code CaptureHostAction} resolves its own target live.
     */
    private static boolean hasTargetHost(Xenomorph xenomorph) {
        return cachedCaptureTarget(xenomorph) != null;
    }

    /**
     * The capture target from the 10-tick memo, re-checked live (alive, not carried, not claimed by another drone), or
     * null. Use this from per-tick sensor paths instead of {@link #findCaptureTarget}, which runs the full entity scan.
     */
    public static LivingEntity cachedCaptureTarget(Xenomorph xenomorph) {
        if (isCarryingHost(xenomorph)) {
            return null;
        }
        var remembered = TARGET_SCAN.get(
            xenomorph,
            xenomorph.level(),
            () -> new java.lang.ref.WeakReference<>(findCaptureTarget(xenomorph))
        ).get();
        return remembered != null
            && remembered.isAlive()
            && !remembered.isPassenger()
            && !HostClaims.isClaimedByOther(remembered, xenomorph)
                ? remembered
                : null;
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
     * The best host for this xenomorph to capture, or null. Hunt members may take one anywhere; sweeping drones only
     * one loose inside the hive. Hosts claimed by another drone ({@link HostClaims}) are skipped so a party spreads out
     * instead of piling onto one.
     */
    public static LivingEntity findCaptureTarget(Xenomorph xenomorph) {
        // Carrying one already: deliver it. Otherwise the drone sees its own captive as quarry and the planner
        // flickers between capture and deliver.
        if (isCarryingHost(xenomorph)) {
            return null;
        }

        var onHostHunt = HostHuntDuty.isOnHostHunt(xenomorph);
        var sweeping = !onHostHunt && InteriorSweepDuty.isSweeper(xenomorph);

        if (!onHostHunt && !sweeping) {
            return null;
        }

        // A sweeper only sees what is loose inside the hive.
        var hive = sweeping ? InteriorSweepDuty.hiveOf(xenomorph) : null;
        if (sweeping && hive == null) {
            return null;
        }

        // No room in the delivery hive's host chamber (counting hosts already being carried in): don't take one.
        // Checked before every quarry, before the entity scan; CaptureHostAction asks again on the grab tick, so two
        // drones can't both take the last spot.
        if (xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            // The hive the host would be delivered to.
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
