package com.alien.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The two private vanilla steps {@code Entity.startRiding} performs once every gate passes (set the vehicle, register
 * on it). {@code HostCaptureTask.forceMount} uses them when a host's own {@code startRiding} refuses, e.g. MineColonies
 * citizens, which reject most vehicles even when forced. Touches vanilla only.
 */
@Mixin(Entity.class)
public interface MixinEntity_ForceMountAccessor {

    @Accessor("vehicle")
    void avp_alien$setVehicle(Entity vehicle);

    @Invoker("addPassenger")
    void avp_alien$addPassenger(Entity passenger);

    @Invoker("couldAcceptPassenger")
    boolean avp_alien$couldAcceptPassenger();

    /** Virtual, so an override such as {@code Alien.canAddPassenger} is what actually answers. */
    @Invoker("canAddPassenger")
    boolean avp_alien$canAddPassenger(Entity passenger);
}
