package com.alien.common.gameplay.entity.living.alien.ovomorph;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.alien.common.model.alien.HatchState;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.util.AlienPredicates;
import com.alien.compatibility.avp_human.GeneManagerProxy;
import com.blib.api.common.data_sync.v1.DataAccessor;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

public class HatchManager {

    // How far from the egg to look for the triggering host. An egg delivered to a host chamber sits right in front of
    // its webbed host, so the hugger should take that host at once.
    private static final double TRIGGERING_HOST_RADIUS = 3.0;

    private final HatchDesireManager hatchDesireManager;

    private final Ovomorph ovomorph;

    private final DataAccessor<Integer> remainingHatchDurationInTicks;

    private final DataAccessor<Integer> remainingSpawnDelayInTicks;

    private final DataAccessor<Integer> spawnCount;

    /**
     * The configured times, set back explicitly: reset() restores the sync key's own default (-1), not these, so every
     * hugger after the first came one tick after the last instead of 3 s apart.
     */
    private final int hatchDurationInTicks;

    private final int spawnDelayInTicks;

    public HatchManager(Ovomorph ovomorph, int hatchDurationInTicks, int spawnDelayInTicks) {
        this.hatchDesireManager = new HatchDesireManager(ovomorph);
        this.ovomorph = ovomorph;
        this.hatchDurationInTicks = hatchDurationInTicks;
        this.spawnDelayInTicks = spawnDelayInTicks;

        this.remainingHatchDurationInTicks = new DataAccessor<>(ovomorph, AlienDataSyncKeys.OVOMORPH_HATCH_DURATION_IN_TICKS.get());
        remainingHatchDurationInTicks.set(hatchDurationInTicks);

        this.remainingSpawnDelayInTicks = new DataAccessor<>(ovomorph, AlienDataSyncKeys.OVOMORPH_REMAINING_SPAWN_DELAY_IN_TICKS.get());
        remainingSpawnDelayInTicks.set(spawnDelayInTicks);

        this.spawnCount = new DataAccessor<>(ovomorph, AlienDataSyncKeys.OVOMORPH_SPAWN_COUNT.get());
    }

    public void tick() {
        var level = ovomorph.level();

        // Server only: the desire is synced to clients, and working it out on every client (entity searches and a
        // sight ray per nearby mob, for every egg) cost a lot and made the client's value drift from the server's.
        if (!level.isClientSide) {
            hatchDesireManager.tick();
        }

        if (
            // Don't hatch client-side,
            level.isClientSide
                // or when the ovomorph is not alive,
                || !ovomorph.isAlive()
                // or dead or dying.
                || ovomorph.isDeadOrDying()
        ) {
            // None of these may hatch.
            return;
        }

        // Frozen or tied shut, an egg does not open; one already opening pauses where it is.
        if (ovomorph.isHeldShut()) {
            return;
        }

        if (isHatching()) {
            remainingHatchDurationInTicks.set(Math.max(remainingHatchDurationInTicks.get() - 1, 0));
        }

        if (!isReadyToSpawnFacehuggers()) {
            return;
        }

        // The ovomorph has fully opened visually at this point, so set its state to hatched.
        ovomorph.setHatchState(HatchState.HATCHED);

        var canSpawnMoreFacehuggers = spawnCount.get() < ovomorph.maxSpawnCount.get();

        if (!canSpawnMoreFacehuggers) {
            return;
        }

        remainingSpawnDelayInTicks.set(Math.max(remainingSpawnDelayInTicks.get() - 1, 0));

        if (remainingSpawnDelayInTicks.get() == 0) {
            spawnFacehugger(level);
            remainingSpawnDelayInTicks.set(spawnDelayInTicks);
            spawnCount.set(spawnCount.get() + 1);
        }
    }

    public boolean isReadyToSpawnFacehuggers() {
        return remainingHatchDurationInTicks.get() <= 0;
    }

    public boolean isHatching() {
        return ovomorph.getHatchState().contains(HatchState.HATCHING);
    }

    public boolean isHatched() {
        return ovomorph.getHatchState().contains(HatchState.HATCHED);
    }

    public void hatch() {
        if (isHatching() || isHatched()) {
            // Already hatching or hatched.
            return;
        }

        // Frozen or tied shut, it cannot open.
        if (ovomorph.isHeldShut()) {
            return;
        }

        ovomorph.setHatchState(HatchState.HATCHING);
        ovomorph.level().playSound(null, ovomorph, AlienSoundEvents.ENTITY_OVOMORPH_HATCH.get(), SoundSource.HOSTILE, 1.0F, 1.0F);
    }

    public void restore() {
        spawnCount.reset();
        remainingHatchDurationInTicks.set(hatchDurationInTicks);
        remainingSpawnDelayInTicks.set(spawnDelayInTicks);
        ovomorph.setHatchState(Ovomorph.DEFAULT_HATCH_STATE);
    }

    /** Copies the hatch timer, hugger delay and huggers spawned so far onto another egg's manager (egg conversion). */
    public void copyProgressTo(HatchManager other) {
        other.remainingHatchDurationInTicks.set(remainingHatchDurationInTicks.get());
        other.remainingSpawnDelayInTicks.set(remainingSpawnDelayInTicks.get());
        other.spawnCount.set(spawnCount.get());
    }

    public HatchDesireManager getHatchDesireManager() {
        return hatchDesireManager;
    }

    /**
     * An egg carried in someone's arms that opens: it fully hatches at once (its one hugger spent) and the hugger goes
     * straight onto {@code host} through its normal attach, so every host rule still applies.
     */
    public void hatchOnto(LivingEntity host) {
        var level = ovomorph.level();

        if (level.isClientSide || isHatching() || isHatched()) {
            return;
        }

        ovomorph.setHatchState(HatchState.HATCHED);
        remainingHatchDurationInTicks.set(0);
        spawnCount.set((int) ovomorph.maxSpawnCount.get());
        level.playSound(null, ovomorph, AlienSoundEvents.ENTITY_OVOMORPH_HATCH.get(), SoundSource.HOSTILE, 1.0F, 1.0F);

        var hugger = spawnFacehugger(level);

        if (hugger != null) {
            hugger.doHurtTarget(host);
        }
    }

    private @org.jetbrains.annotations.Nullable net.minecraft.world.entity.Mob spawnFacehugger(Level level) {
        var facehuggerType = Facehugger.getType(ovomorph.getVariant(), ovomorph.isRoyal());

        if (facehuggerType == null) {
            Alien.LOGGER.warn(
                "Failed to get a facehugger type for an ovomorph entity Ovomorph Variant: {}, IsRoyal: {}.",
                ovomorph.getVariant(),
                ovomorph.isRoyal()
            );
            return null;
        }

        var facehugger = facehuggerType.create(level);

        if (facehugger == null) {
            Alien.LOGGER.warn("Failed to create facehugger entity.");
            return null;
        }

        switch (ovomorph.getGeneManager()) {
            case GeneManagerProxy.EMPTY ignored -> {/* NO-OP */}
            case GeneManagerProxy.Wrapper wrapper -> wrapper.transfer(facehugger.getGeneManager(), false);
        }

        var ovomorphAbovePos = ovomorph.blockPosition().above();
        var ovomorphSuffocatingAboveCheck = ovomorph.level()
            .getBlockState(ovomorphAbovePos)
            .isSuffocating(ovomorph.level(), ovomorphAbovePos);
        // Spawn on top of the ovomorph unless the block above suffocates; otherwise at its base.
        var ovomorphYPos = ovomorphSuffocatingAboveCheck ? ovomorph.position().y : ovomorph.position().y + ovomorph.getBbHeight();
        facehugger.setPos(ovomorph.position().x, ovomorphYPos, ovomorph.position().z);

        facehugger.setYRot(ovomorph.getYRot());
        facehugger.setXRot(ovomorph.getXRot());

        facehugger.yBodyRot = ovomorph.yBodyRot; // Body rotation
        facehugger.yHeadRot = ovomorph.yHeadRot; // Head rotation

        // Persist after release.
        facehugger.setPersistenceRequired();

        // If a viable host is right here (e.g. the webbed host this egg was delivered to), target it and leap toward
        // it.
        var triggeringHost = findTriggeringHost(facehugger);

        // Jump out if the block above is not suffocating.
        if (!ovomorphSuffocatingAboveCheck) {
            if (triggeringHost != null) {
                var toHost = triggeringHost.position().subtract(ovomorph.position());
                var horizontal = new Vec3(toHost.x, 0.0, toHost.z);
                var lunge = horizontal.lengthSqr() > 1.0E-4 ? horizontal.normalize().scale(0.35) : Vec3.ZERO;
                facehugger.setDeltaMovement(lunge.x, 0.7, lunge.z);
            } else {
                facehugger.setDeltaMovement(
                    Mth.nextFloat(facehugger.getRandom(), -0.5f, 0.5f),
                    0.7,
                    Mth.nextFloat(facehugger.getRandom(), -0.5f, 0.5f)
                );
            }
        }

        level.addFreshEntity(facehugger);

        if (triggeringHost != null) {
            facehugger.setTarget(triggeringHost);
        }

        return facehugger;
    }

    /** The nearest viable host beside the hatching egg (the one that triggered it), or null if none. */
    private LivingEntity findTriggeringHost(com.alien.common.gameplay.entity.living.alien.Alien facehugger) {
        var box = ovomorph.getBoundingBox().inflate(TRIGGERING_HOST_RADIUS);
        LivingEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (var candidate : ovomorph.level().getEntitiesOfClass(LivingEntity.class, box)) {
            if (!AlienPredicates.isFreeHost(facehugger, candidate)) {
                continue;
            }
            double distance = candidate.distanceToSqr(ovomorph);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }
}
