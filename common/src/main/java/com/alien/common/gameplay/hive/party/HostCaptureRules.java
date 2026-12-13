package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Comparator;
import java.util.List;

/**
 * Who a host-hunt party may capture, and in what order. Only entities in the host lists are captured (others are still
 * fought). Priority: humanoid hosts (drones), then spitter hosts, then runner hosts. Players only once worn down to
 * {@link #PLAYER_GRAB_HEALTH_FRACTION} and not grab-immune from an earlier escape.
 */
public final class HostCaptureRules {

    private HostCaptureRules() {}

    /** A player must be worn down to this fraction of max health before a drone will try to carry them off. */
    public static final float PLAYER_GRAB_HEALTH_FRACTION = 0.3F;

    private static final ResourceLocation LLAMA = ResourceLocation.withDefaultNamespace("llama");

    private static final ResourceLocation TRADER_LLAMA = ResourceLocation.withDefaultNamespace("trader_llama");

    /** Capture priority, lower first: humanoid/drone hosts, then spitter hosts, then runner hosts. */
    public static int capturePriority(Entity entity) {
        var type = entity.getType();
        if (isSpitterHost(type)) {
            return 1;
        }
        if (type.is(AlienEntityTypeTags.RUNNER_HOSTS)) {
            return 2;
        }
        return 0; // Generic host: grows into a drone.
    }

    /** True if this entity may be carried off to a host chamber right now. */
    public static boolean isCapturable(Alien captor, Entity entity) {
        if (!(entity instanceof LivingEntity living) || !isHuntable(living)) {
            return false;
        }
        if (living instanceof Player player) {
            return player.getHealth() <= player.getMaxHealth() * PLAYER_GRAB_HEALTH_FRACTION;
        }
        return true;
    }

    /**
     * Whether a hunt party should go after this host at all: every capture rule except a player's health, since a
     * healthy player is still prey to be worn down first. Also aims the host-hunt dispatch.
     */
    public static boolean isHuntable(LivingEntity living) {
        if (!living.isAlive()) {
            return false;
        }
        if (!living.getType().is(AlienEntityTypeTags.HOSTS)) {
            return false; // Only host-list creatures are captured.
        }
        if (living.isBaby()) {
            // No babies: they can't be implanted, and webbed hosts never age, so they would be dead weight forever.
            return false;
        }
        if (living.isPassenger() || !living.getPassengers().isEmpty()) {
            return false; // Already being carried, or already wearing a facehugger.
        }
        if (AlienPredicates.hasEmbryo(living)) {
            return false; // Already implanted: nothing to gain.
        }
        if (HostParking.isParked(living)) {
            // Already webbed in our own host chamber: a party at a surface vent would otherwise target captives below
            // it and try to walk into rock. A host loose inside the hive is still fair game.
            return false;
        }
        if (HostGrabImmunity.isImmune(living)) {
            // Every host gets the post-rescue window, not just players, or a rescued mob is re-grabbed next tick.
            return false;
        }
        // A facehugger-resistant helmet (e.g. a yautja mask) also stops a grab. No health threshold: a yautja mask
        // breaks below half health, so the mask is the gate.
        if (AlienPredicates.hasFacehuggerResistantHelmet(living)) {
            return false;
        }

        if (living instanceof Player player) {
            return !player.isCreative() && !player.isSpectator();
        }
        return true;
    }

    /** The best capture target from {@code candidates}, or null: priority first, then distance. */
    public static @Nullable LivingEntity pickTarget(Alien captor, List<? extends LivingEntity> candidates) {
        return candidates.stream()
            .filter(candidate -> isCapturable(captor, candidate))
            .min(
                Comparator.<LivingEntity>comparingInt(HostCaptureRules::capturePriority)
                    .thenComparingDouble(captor::distanceToSqr)
            )
            .orElse(null);
    }

    private static boolean isSpitterHost(EntityType<?> type) {
        var id = EntityType.getKey(type);
        return id.equals(LLAMA) || id.equals(TRADER_LLAMA);
    }
}
