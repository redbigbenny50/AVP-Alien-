package com.alien.common.gameplay.hive.location;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.compatibility.avp_predator.AVPPredator;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Captured hive members: a member counts toward its hive only while free, so no capture method keeps a hive alive.
 * Captured means held on a capture chain ({@code CaptureHoldManager}), on a lead, on avp_human's capture cord (the
 * {@code avp_human.capture_cord} entity tag), netted by avp_predator ({@code PredatorNet.isNetted}, found by
 * reflection), or carried by a non-alien. Cryo needs nothing: the cryotank discards the mob, which removes it from
 * every faction. Checked once a second per loaded member by {@link #refresh} and cached per location for
 * {@code CastePopulation}.
 */
public final class HiveCaptives {

    /** The tag avp_human's capture cord puts on a mob while it is on the cord. */
    public static final String CAPTURE_CORD_TAG = "avp_human.capture_cord";

    private static final Map<HiveLocation, Set<UUID>> CAPTURED = new WeakHashMap<>();

    private static MethodHandle predatorNetted;

    private static boolean predatorLookedUp;

    private HiveCaptives() {}

    /**
     * An alien the hive must never bank into its reserves: frozen, netted, leashed, held, corded, carried, or with its
     * AI off. Someone has it or it can't move, so it isn't a stray to recall. Every path that banks a live alien asks
     * this.
     */
    public static boolean mustStayInWorld(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        if (isCaptured(entity)) {
            return true;
        }
        if (entity instanceof net.minecraft.world.entity.LivingEntity living && com.alien.common.util.AlienFrozenSolid.isFrozen(living)) {
            return true;
        }
        return entity instanceof Mob mob && mob.isNoAi();
    }

    public static boolean isCaptured(@Nullable Entity entity) {
        if (entity == null) {
            return false;
        }
        if (entity instanceof Mob mob && (mob.isLeashed() || com.alien.common.gameplay.capture.CaptureHoldManager.isHeld(mob))) {
            return true;
        }
        if (entity.getTags().contains(CAPTURE_CORD_TAG)) {
            return true;
        }
        var vehicle = entity.getVehicle();
        if (vehicle != null && !(vehicle instanceof Alien)) {
            return true;
        }
        return isNetted(entity);
    }

    private static boolean isNetted(Entity entity) {
        if (!AVPPredator.MOD.isLoaded()) {
            return false;
        }
        if (!predatorLookedUp) {
            predatorLookedUp = true;
            try {
                var type = Class.forName("com.predator.common.gameplay.net.PredatorNet");
                predatorNetted = MethodHandles.publicLookup()
                    .findStatic(type, "isNetted", MethodType.methodType(boolean.class, Entity.class));
            } catch (ReflectiveOperationException | LinkageError e) {
                com.alien.Alien.LOGGER.warn("Hive: could not reach avp_predator's net check - netted xenos will count as free", e);
            }
        }
        if (predatorNetted == null) {
            return false;
        }
        try {
            return (boolean) predatorNetted.invokeExact(entity);
        } catch (Throwable e) {
            return false;
        }
    }

    /** Re-reads which loaded members of this location are captured. Once a second, from the loaded tick. */
    public static void refresh(ServerLevel level, HiveLocation location) {
        var captured = new HashSet<UUID>();
        for (var members : location.loadedMembersByType().values()) {
            for (var id : members) {
                if (isCaptured(level.getEntity(id))) {
                    captured.add(id);
                }
            }
        }
        if (captured.isEmpty()) {
            CAPTURED.remove(location);
        } else {
            CAPTURED.put(location, captured);
        }
    }

    /** Loaded members of this location currently captured (from the last refresh). */
    public static Set<UUID> capturedOf(HiveLocation location) {
        return CAPTURED.getOrDefault(location, Set.of());
    }

    public static boolean isCapturedMember(HiveLocation location, UUID id) {
        return capturedOf(location).contains(id);
    }
}
