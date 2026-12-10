package com.alien.common.gameplay.entity.living.alien.parasite;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.FreeMob;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.BLibEntityPredicates;
import net.minecraft.network.protocol.game.ClientboundSetPassengersPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

public abstract class Parasite extends Alien {

    public final DataAccessor<Boolean> isFertile;

    /**
     * Consent flag for {@link #stopRiding()}. Rideable hosts (untamed horses, llamas, Naturalist's animals) buck
     * unknown riders off every tick; an attached hugger refuses that unless the dismount came through {@link #detach()}
     * or removal. All of the mod's own detach paths go through {@link #detach()}.
     */
    private boolean detachConsented;

    protected final ParasiteAttachmentManager attachmentManager;

    protected Parasite(EntityType<? extends Parasite> entityType, Level level) {
        super(entityType, level);

        this.isFertile = new DataAccessor<>(this, AlienDataSyncKeys.PARASITE_IS_FERTILE.get());

        this.attachmentManager = new ParasiteAttachmentManager(this);

        isFertile.onChange(this::handleFertilityChange);
        isFertile.onLoad(this::handleFertilityChange);
    }

    public void restoreAllGoals() {
        removeAllGoals(BLibEntityPredicates.alwaysTrue());
        registerGoals();
    }

    /** Point-blank pounce range, in blocks: a last step, not a replacement for hunting. */
    private static final double POUNCE_RANGE = 2.0;

    /** Pounce scan interval: every quarter second. */
    private static final int POUNCE_INTERVAL_TICKS = 5;

    /** Client-side: consecutive ticks our vehicle has disagreed with the synced server truth. */
    private int clientAttachmentMismatchTicks;

    /**
     * Client-side: true once this client has received a positive synced host id. Sync is change-based, so a client that
     * started tracking an already-attached hugger may still read the default -1; only a client that saw the attach can
     * trust -1, so late arrivals never wrongly dismount it.
     */
    private boolean clientSawSyncedAttachment;

    /** Ticks of truth/vehicle disagreement (attach sync latency) tolerated before the client self-heals. */
    private static final int CLIENT_ATTACHMENT_MISMATCH_GRACE_TICKS = 60;

    @Override
    public void tick() {
        super.tick();

        // Profiler laps; free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();
        attachmentManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "parasite.attachment", perfLap);

        // Client self-heal: a stale passenger list can leave a ghost hugger on a host the server no longer rides. If
        // the client's vehicle disagrees with the synced host id past the grace period, dismount through detach().
        if (level().isClientSide) {
            var clientVehicleId = getVehicle() != null ? getVehicle().getId() : -1;
            var truthfulHostId = attachmentManager.attachedHostId();
            if (truthfulHostId > -1) {
                clientSawSyncedAttachment = true;
            }
            // -1 is only trusted by a client that saw the attach; a positive id for another entity is always trusted.
            var truthIsActionable = truthfulHostId > -1 || clientSawSyncedAttachment;
            if (clientVehicleId != -1 && clientVehicleId != truthfulHostId && truthIsActionable) {
                clientAttachmentMismatchTicks++;
                if (clientAttachmentMismatchTicks > CLIENT_ATTACHMENT_MISMATCH_GRACE_TICKS) {
                    clientAttachmentMismatchTicks = 0;
                    com.alien.Alien.LOGGER.info(
                        "Parasite client self-heal: dismounting ghost hugger {} (synced truth={}, client vehicle={})",
                        getId(),
                        truthfulHostId,
                        clientVehicleId
                    );
                    detach();
                }
            } else {
                clientAttachmentMismatchTicks = 0;
            }
        }

        if (!level().isClientSide) {
            var currentTarget = getTarget();

            if (currentTarget != null && !isValidHost(currentTarget)) {
                setTarget(null);
            }

            if (tickCount % POUNCE_INTERVAL_TICKS == 0) {
                tryPounce();
            }

            com.blib.api.common.perf.v1.BLibPerf.lap(this, "parasite.targetCheck+pounce", perfLap);
        }
    }

    /**
     * Attach to a host within {@link #POUNCE_RANGE}. The lunge needs at least 10 blocks and a webbed host is not a
     * pathable position, so without this a hugger can sit next to its victim forever. Needs line of sight.
     */
    private void tryPounce() {
        if (!isFertile.get() || isPassenger() || isVehicle()) {
            return;
        }

        LivingEntity best = null;
        var bestDistance = Double.MAX_VALUE;

        for (var candidate : level().getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(POUNCE_RANGE))) {
            if (!canAttachToHost(candidate) || !getSensing().hasLineOfSight(candidate)) {
                continue;
            }
            var distance = distanceToSqr(candidate);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }

        if (best != null) {
            startRiding(best, true);
        }
    }

    @Override
    public boolean doHurtTarget(@NotNull Entity entity) {
        if (canAttachToHost(entity)) {
            startRiding(entity, true);
        }

        return true;
    }

    public boolean isValidHost(LivingEntity target) {
        return isFertile.get() && AlienPredicates.isFreeHost(this, target);
    }

    @Override
    public boolean startRiding(@NotNull Entity entity, boolean bl) {
        var isRiding = super.startRiding(entity, bl);

        if (isRiding) {
            // Resync the player's passengers.
            tryUpdatePlayerRiding(entity);
        }

        return isRiding;
    }

    /** The mod's own detach entry point: consents to the dismount, then performs it. */
    public void detach() {
        detachConsented = true;

        try {
            stopRiding();
        } finally {
            detachConsented = false;
        }
    }

    /**
     * True while legitimately latched onto a non-alien host, so host-side ejection is refused. Alien vehicles (carrier
     * spines) and dead, dying or removed entities always allow the dismount.
     */
    private boolean shouldClingToHost() {
        if (detachConsented || isDeadOrDying() || isRemoved()) {
            return false;
        }

        if (!(getVehicle() instanceof LivingEntity host)) {
            return false;
        }

        if (host.getType().is(AlienEntityTypeTags.ALIENS)) {
            return false;
        }

        return host.isAlive() && !host.isRemoved() && AlienPredicates.isHost(host);
    }

    @Override
    public void stopRiding() {
        if (shouldClingToHost()) {
            // A host-side buck: refuse it, on both sides so face placement survives. Stale client passenger lists are
            // healed by the synced check in tick(), not by weakening this.
            return;
        }

        var host = attachmentManager.getHost();

        if (host instanceof Mob mob) {
            ((FreeMob) mob).restoreFreedom();
        }

        super.stopRiding();

        // Resync the player's passengers.
        tryUpdatePlayerRiding(host);
    }

    @Override
    public void remove(@NotNull Entity.RemovalReason removalReason) {
        // Removal always wins over clinging, or the host keeps a ghost passenger.
        detachConsented = true;

        try {
            super.remove(removalReason);
        } finally {
            detachConsented = false;
        }
    }

    @Override
    public boolean isPushable() {
        return isFertile.get();
    }

    @Override
    protected void doPush(@NotNull Entity entity) {
        super.doPush(entity);

        // Server only: the client does not know which players are immune after tearing one off, so it mounted a ghost
        // hugger on their face. The server's passenger packet mounts it on clients.
        if (!level().isClientSide && canAttachToHost(entity)) {
            startRiding(entity);
        }
    }

    @Override
    protected boolean canHeal() {
        return isFertile.get() && super.canHeal();
    }

    @Override
    protected boolean canBleedAcid() {
        return isFertile.get() || attachmentManager.isAttachedToHost();
    }

    protected boolean canAttachToHost(Entity entity) {
        return entity instanceof LivingEntity livingEntity &&
            isValidHost(livingEntity) &&
            !BLibEntityPredicates.hasShield(entity) && !(this.isPassenger() || this.isVehicle());
    }

    private void tryUpdatePlayerRiding(Entity entity) {
        if (!level().isClientSide && entity instanceof ServerPlayer player) {
            player.connection.send(new ClientboundSetPassengersPacket(entity));
        }
    }

    public ParasiteAttachmentManager getAttachmentManager() {
        return attachmentManager;
    }

    private void handleFertilityChange(Boolean isFertile) {
        if (!isFertile) {
            ((FreeMob) this).removeFreedom();
            this.removeAllGoals(BLibEntityPredicates.alwaysTrue());
        } else {
            ((FreeMob) this).restoreFreedom();
            this.restoreAllGoals();
        }
    }
}
