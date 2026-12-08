package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.gameevent.EntityPositionSource;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListener;
import net.minecraft.world.level.gameevent.PositionSource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

public class EggPickupRequestListener implements GameEventListener {

    private final PositionSource positionSource;

    private final Entity owner;

    private final Consumer<Ovomorph> onRequestReceived;

    public EggPickupRequestListener(Entity entity, Consumer<Ovomorph> onRequestReceived) {
        this.owner = entity;
        this.onRequestReceived = onRequestReceived;
        this.positionSource = new EntityPositionSource(entity, 0F);
    }

    @Override
    public @NotNull PositionSource getListenerSource() {
        return positionSource;
    }

    @Override
    public int getListenerRadius() {
        return 16;
    }

    @Override
    public boolean handleGameEvent(
        @NotNull ServerLevel serverLevel,
        @NotNull Holder<GameEvent> holder,
        GameEvent.@NotNull Context context,
        @NotNull Vec3 vec3
    ) {
        var sourceEntity = context.sourceEntity();

        if (!(sourceEntity instanceof Ovomorph ovomorph)) {
            return false;
        }

        var alienVariantType = AlienVariantTypes.getFor(ovomorph);
        var deferredHolder = alienVariantType.eggPickupRequestEvent();

        // Ignore if this isn't the strain's pickup event, it's already acknowledged, the egg doesn't want pickup, or
        // the egg is another strain's (strains never haul each other's eggs).
        if (
            deferredHolder == null
                || !holder.is(deferredHolder)
                || ovomorph.pickupRequestAcknowledged
                || !ovomorph.wantsPickup
                || !(owner instanceof com.alien.common.gameplay.entity.living.alien.Alien alienOwner)
                || !java.util.Objects.equals(alienOwner.getVariant(), ovomorph.getVariant())
        ) {
            return false;
        }

        onRequestReceived.accept(ovomorph);

        return true;
    }

    @Override
    public @NotNull GameEventListener.DeliveryMode getDeliveryMode() {
        return DeliveryMode.BY_DISTANCE;
    }
}
