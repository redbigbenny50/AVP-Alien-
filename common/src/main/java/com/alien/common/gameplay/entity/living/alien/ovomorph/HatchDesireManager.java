package com.alien.common.gameplay.entity.living.alien.ovomorph;

import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.data_sync.v1.DataAccessor;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.gameevent.vibrations.VibrationInfo;

import java.util.Objects;

public class HatchDesireManager {

    private static final int MAXIMUM_DESIRE_TO_HATCH = 100;

    private static final int HOST_VIBRATION_DESIRE_MULTIPLIER = 4;

    // A host parked in a host chamber is frozen and emits no vibrations, so desire also builds on proximity.
    private static final double ADJACENT_HOST_RADIUS = 2.5;

    /** Desire per 20-tick cycle from an adjacent free host: maximum after ~5s beside one. */
    private static final int ADJACENT_HOST_DESIRE = 20;

    /**
     * Once a second, the nearest visible free host within vibration range adds (range - distance) x this, with the same
     * brightness bonus. Covers setups where game-event vibrations never arrive (Lithium + C2ME).
     */
    private static final int HOST_SIGHT_DESIRE_MULTIPLIER = 2;

    private final Ovomorph ovomorph;

    private final DataAccessor<Integer> desireToHatch;

    private VibrationInfo lastVibrationInfo;

    public HatchDesireManager(Ovomorph ovomorph) {
        this.ovomorph = ovomorph;
        this.desireToHatch = new DataAccessor<>(ovomorph, AlienDataSyncKeys.OVOMORPH_DESIRE_TO_HATCH.get());
    }

    public void tick() {
        handleVibration();

        if (ovomorph.tickCount % 20 == 0) {
            if (hasAdjacentFreeHost()) {
                addDesire(ADJACENT_HOST_DESIRE);
            } else {
                addDesire(-1);
            }

            addDesire(sightDesire());
        }

        if (ovomorph.getHatchManager().isHatched()) {
            desireToHatch.reset();
        }
    }

    private void handleVibration() {
        var vibrationSystemManager = ovomorph.getVibrationSystemManager();
        var vibrationInfo = vibrationSystemManager.getVibrationData()
            .getCurrentVibration();

        if (vibrationInfo != null && !Objects.equals(vibrationInfo, lastVibrationInfo)) {
            var radius = vibrationSystemManager.getVibrationUser()
                .getListenerRadius();
            var sourceEntity = vibrationInfo.entity();

            if (
                sourceEntity != null && AlienPredicates.isFreeHost(ovomorph, sourceEntity) && ovomorph.getSensing()
                    .hasLineOfSight(sourceEntity)
            ) {
                var baseDesire = (int) Math.abs(radius - vibrationInfo.distance()) * HOST_VIBRATION_DESIRE_MULTIPLIER;

                var level = ovomorph.level();
                var blockPos = ovomorph.blockPosition();
                var brightness = level.getRawBrightness(blockPos, 0);
                var bonusFactor = 5.0;
                var clampedBrightness = Math.clamp(brightness, bonusFactor, 15);
                // At full brightness, the bonus is 3x for the egg being more likely to hatch.
                var brightnessBonus = (int) (clampedBrightness / bonusFactor);

                addDesire(baseDesire * brightnessBonus);
            }

            this.lastVibrationInfo = vibrationInfo;
        }
    }

    /** Desire from the nearest free host the egg can see; 0 when none is in view (see HOST_SIGHT_DESIRE_MULTIPLIER). */
    private int sightDesire() {
        var radius = ovomorph.getVibrationSystemManager().getVibrationUser().getListenerRadius();
        var nearest = Double.MAX_VALUE;

        for (var candidate : ovomorph.level().getEntitiesOfClass(LivingEntity.class, ovomorph.getBoundingBox().inflate(radius))) {
            if (isBeingCarriedHome(candidate) || isHiddenFromSight(candidate) || !AlienPredicates.isFreeHost(ovomorph, candidate)) {
                continue;
            }

            var distance = Math.sqrt(ovomorph.distanceToSqr(candidate));

            if (distance < nearest && distance <= radius && ovomorph.getSensing().hasLineOfSight(candidate)) {
                nearest = distance;
            }
        }

        if (nearest == Double.MAX_VALUE) {
            return 0;
        }

        var brightness = ovomorph.level().getRawBrightness(ovomorph.blockPosition(), 0);
        var brightnessBonus = (int) (Math.clamp(brightness, 5.0, 15) / 5.0);
        return Math.max(1, (int) Math.round((radius - nearest) * HOST_SIGHT_DESIRE_MULTIPLIER)) * brightnessBonus;
    }

    /**
     * Sneaking (vanilla's stepping carefully) and stealth ({@code dampensVibrations()}, e.g. avp_human's stealth gene)
     * hide a host from an egg's sight. Invisibility does not.
     */
    private static boolean isHiddenFromSight(LivingEntity candidate) {
        return candidate.isSteppingCarefully() || candidate.dampensVibrations();
    }

    /**
     * A free host within reach, e.g. one webbed in front of the egg. Hosts being carried home are skipped, or a capture
     * party would hatch every egg it passes. Line of sight is required, or a host in the next room primes eggs through
     * the wall; desire rises 20 per cycle but decays only 1.
     */
    private boolean hasAdjacentFreeHost() {
        var box = ovomorph.getBoundingBox().inflate(ADJACENT_HOST_RADIUS);
        for (var candidate : ovomorph.level().getEntitiesOfClass(LivingEntity.class, box)) {
            if (isBeingCarriedHome(candidate)) {
                continue;
            }
            // Cheap host test first, sight ray last: in a packed nursery most neighbours are other eggs.
            if (AlienPredicates.isFreeHost(ovomorph, candidate) && ovomorph.getSensing().hasLineOfSight(candidate)) {
                return true;
            }
        }
        return false;
    }

    /** Riding the captor that caught it. Mirrors the carried-host half of {@code AlienPredicates.isCapturedHost}. */
    private static boolean isBeingCarriedHome(LivingEntity candidate) {
        return candidate.getVehicle() instanceof com.alien.common.gameplay.entity.living.alien.Alien captor
            && com.alien.common.gameplay.hive.party.HostCaptureTask.carriedHost(captor) == candidate;
    }

    public boolean wantsToHatch() {
        return desireToHatch.get() == MAXIMUM_DESIRE_TO_HATCH;
    }

    private void addDesire(int desireAmount) {
        desireToHatch.set(Math.clamp(desireToHatch.get() + desireAmount, 0, MAXIMUM_DESIRE_TO_HATCH));
    }
}
