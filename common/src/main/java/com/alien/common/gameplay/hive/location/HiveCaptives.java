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
 * Captured hive members ([stated] Oct 29: "make sure no capture method like cryo, nets or anything at all will keep a
 * xeno counted stopping a hive from dying when it isnt there").
 * <p>
 * A member counts toward its hive only while it is FREE. Captured means any of:
 * <ul>
 * <li>held on avp_alien's capture chain ({@code CaptureHoldManager});</li>
 * <li>on a vanilla lead;</li>
 * <li>on avp_human's titanium capture cord - read from the vanilla entity tag {@code avp_human.capture_cord} the cord
 * sets, so no avp_human code is needed here;</li>
 * <li>netted by avp_predator's net - asked through its public {@code PredatorNet.isNetted}, found by reflection once,
 * only when avp_predator is loaded;</li>
 * <li>carried by something that is not an alien (a cargo or host carry by another mod or a player).</li>
 * </ul>
 * Cryo needs nothing here: avp_human's cryotank DISCARDS the mob, and a discard removes it from every faction (BLib's
 * {@code removeEntityReferences} -> {@code removeMember}), so it leaves the count on its own.
 * <p>
 * The test is entity state, so it is asked once a second per loaded member by {@link #refresh} and cached per location;
 * {@code CastePopulation} subtracts the cached set, so the count itself (asked every tick by the boss bar) never looks
 * an entity up.
 * </p>
 */
public final class HiveCaptives {

    /** The tag avp_human's capture cord puts on a mob while it is on the cord. */
    public static final String CAPTURE_CORD_TAG = "avp_human.capture_cord";

    private static final Map<HiveLocation, Set<UUID>> CAPTURED = new WeakHashMap<>();

    private static MethodHandle predatorNetted;

    private static boolean predatorLookedUp;

    private HiveCaptives() {}

    /**
     * Nov 8 - an alien the hive must NEVER bank into its reserves (which removes it from the world), whatever else is
     * true of it. [tester] a base praetorian hit with irradium froze solid at 10% health and "vanished": frozen, it had
     * no target and was hurt only by radiation (no attacker), so stranded recovery read it as a lost member and banked
     * it. Frozen, netted, leashed, held, corded, carried, or with its AI switched off: someone has it, or it simply
     * cannot move - not a stray, and not a unit to recall. Every path that banks a live alien asks this first.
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
