package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gameevent.GameEventListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.BiConsumer;

public class EggPickupManager implements GameEventListener.Provider<EggPickupRequestListener> {

    private final DynamicGameEventListener<EggPickupRequestListener> dynamicEggPickupRequestListener;

    private final EggPickupRequestListener eggPickupRequestListener;

    private final Xenomorph xenomorph;

    private Ovomorph targetOvomorph;

    /**
     * An egg this xeno failed to reach, ignored by it for 10 seconds so it doesn't answer the egg's once-a-second call
     * and fail again. Other xenos and eggs are unaffected.
     */
    private @Nullable java.util.UUID unreachableEgg;

    private long unreachableEggUntil;

    private static final long UNREACHABLE_EGG_COOLDOWN_TICKS = 200L;

    /** Called when a pickup ends without the egg: remembers it so this xeno does not answer its next call at once. */
    public void noteUnreachable(Ovomorph ovomorph) {
        this.unreachableEgg = ovomorph.getUUID();
        this.unreachableEggUntil = xenomorph.level().getGameTime() + UNREACHABLE_EGG_COOLDOWN_TICKS;
    }

    /** Public so the hive relay (EggHaulDispatch) also skips a worker that just failed to reach this egg. */
    public boolean isRecentlyUnreachable(Ovomorph ovomorph) {
        return unreachableEgg != null
            && xenomorph.level().getGameTime() < unreachableEggUntil
            && unreachableEgg.equals(ovomorph.getUUID());
    }

    public EggPickupManager(Xenomorph xenomorph) {
        this.eggPickupRequestListener = new EggPickupRequestListener(xenomorph, this::acknowledgePickupRequest);
        this.dynamicEggPickupRequestListener = new DynamicGameEventListener<>(eggPickupRequestListener);
        this.xenomorph = xenomorph;
    }

    @Override
    public @NotNull EggPickupRequestListener getListener() {
        return eggPickupRequestListener;
    }

    public void updateDynamicGameEventListener(@NotNull BiConsumer<DynamicGameEventListener<?>, ServerLevel> biConsumer) {
        if (xenomorph.level() instanceof ServerLevel serverLevel) {
            biConsumer.accept(dynamicEggPickupRequestListener, serverLevel);
        }
    }

    public void tick() {
        if (xenomorph.level().isClientSide) {
            return;
        }

        // Drop all ovomorphs if they can't be held or if the xenomorph has an attack target.
        getPassengerOvomorphs()
            .stream()
            .filter(ovomorph -> xenomorph.getTarget() != null || !ovomorph.canBeHeld())
            .forEach(Entity::stopRiding);

        if (xenomorph.getTarget() != null || (targetOvomorph != null && !targetOvomorph.canBeHeld())) {
            setTargetOvomorph(null);
        }

        // Release a claim once this worker takes on a host. Host haulers have no attack target, so the check above
        // misses them, and an acknowledged egg stops broadcasting, so no other worker could pick it up.
        if (targetOvomorph != null && isCarryingHost()) {
            setTargetOvomorph(null);
        }

        // Our claim lapsed and another carrier now holds the egg: let it go without touching that carrier's claim.
        if (
            targetOvomorph != null
                && targetOvomorph.pickupClaimer != null
                && !targetOvomorph.pickupClaimer.equals(xenomorph.getUUID())
        ) {
            this.targetOvomorph = null;
        }
    }

    private List<Ovomorph> getPassengerOvomorphs() {
        return xenomorph.getPassengers()
            .stream()
            .filter(passenger -> passenger.getType().is(AlienEntityTypeTags.OVOMORPHS))
            .map(entity -> (Ovomorph) entity)
            .toList();
    }

    public @Nullable Ovomorph getTargetOvomorphOrNull() {
        return targetOvomorph;
    }

    public void setTargetOvomorph(Ovomorph targetOvomorph) {
        if (targetOvomorph == null) {
            // Release the claim only if it is still ours. After a lapse another carrier may hold it, and clearing it
            // here would set the egg calling again while that carrier is on its way.
            if (this.targetOvomorph != null && xenomorph.getUUID().equals(this.targetOvomorph.pickupClaimer)) {
                this.targetOvomorph.pickupRequestAcknowledged = false;
                this.targetOvomorph.pickupClaimer = null;
            }
        } else {
            targetOvomorph.pickupRequestAcknowledged = true;
            targetOvomorph.pickupClaimer = xenomorph.getUUID();
        }

        this.targetOvomorph = targetOvomorph;
    }

    /** True while this worker is hauling a captured host - it is busy and must not reserve an egg. */
    private boolean isCarryingHost() {
        return xenomorph.getPassengers()
            .stream()
            .anyMatch(passenger -> passenger.getType().is(AlienEntityTypeTags.HOSTS));
    }

    private void acknowledgePickupRequest(Ovomorph ovomorph) {
        if (
            // Someone else already claimed this egg. Every worker in range hears the broadcast, so without this several
            // claim the same egg and stand over it. Stale claims are safe: the egg drops its reservation after
            // PICKUP_CLAIM_TIMEOUT_TICKS and broadcasts again.
            ovomorph.pickupRequestAcknowledged
                // If this xenomorph already has a target ovomorph, then ignore this other requesting ovomorph.
                || targetOvomorph != null
                // This xeno just failed to reach this egg: leave it to the others for 10 seconds.
                || isRecentlyUnreachable(ovomorph)
                // If the xenomorph is already moving an ovomorph, don't acknowledge this other ovomorph's request.
                || !getPassengerOvomorphs().isEmpty()
                // A worker hauling a host is busy: claiming an egg here silences it for everyone else.
                || isCarryingHost()
                // Unreachable through a duct and on foot (PickUpEggAction takes the duct when it is shorter).
                || !com.alien.common.gameplay.hive.vent.DuctRouting.canReach(xenomorph, ovomorph.blockPosition(), false)
        ) {
            return;
        }

        ovomorph.pickupRequestAcknowledged = true;
        setTargetOvomorph(ovomorph);
    }
}
