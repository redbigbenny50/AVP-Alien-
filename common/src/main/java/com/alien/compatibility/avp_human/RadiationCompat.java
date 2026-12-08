package com.alien.compatibility.avp_human;

import com.alien.Alien;
import net.minecraft.world.entity.LivingEntity;

import java.lang.reflect.Method;

/**
 * Bridge to AVP: Human's radiation exposure counter. Resolved reflectively so avp_alien compiles against any avp_human
 * version: if the API is missing (old avp_human, or none) the irradiated touch does nothing. The lookup is cached once,
 * failure included.
 */
public final class RadiationCompat {

    /**
     * Exposure added by one landed hit from an irradiated xenomorph: a twentieth of a sickness level. Small because
     * they swarm and the counter is shared, so only a long losing fight gets dangerous; normal decay sheds it between
     * fights.
     */
    public static final int EXPOSURE_PER_HIT = 180;

    private static final String EXPOSURE_INTERFACE = "com.human.common.model.RadiationExposure";

    private static final String ADD_EXPOSURE_METHOD = "avp_human$addRadiationExposure";

    private static final String SET_EXPOSURE_METHOD = "avp_human$setRadiationExposure";

    private static Method addExposureMethod;

    private static Method setExposureMethod;

    private static boolean setLookupAttempted;

    private static boolean lookupAttempted;

    private RadiationCompat() {}

    /** One full sickness level, derived from {@link #EXPOSURE_PER_HIT} so the two can't drift apart. */
    public static final int EXPOSURE_PER_SICKNESS_LEVEL = EXPOSURE_PER_HIT * 20;

    /** Adds a hit's worth of radiation exposure to the victim, or does nothing if AVPHuman offers no such API. */
    public static void irradiateOnHit(LivingEntity victim) {
        addExposure(victim, EXPOSURE_PER_HIT);
    }

    /**
     * Adds an arbitrary amount of exposure (use {@link #EXPOSURE_PER_SICKNESS_LEVEL} for whole tiers). Does nothing
     * when AVP: Human is absent or too old.
     */
    public static void addExposure(LivingEntity victim, int exposure) {
        var method = resolveAddExposure();

        if (method == null || !method.getDeclaringClass().isInstance(victim)) {
            return;
        }

        try {
            method.invoke(victim, exposure);
        } catch (Throwable throwable) {
            // Throwable, not ReflectiveOperationException: loading the class runs other mods' mixins on it, and a
            // broken one
            // throws MixinTransformerError (an Error), which would otherwise crash under our name.
            Alien.LOGGER.warn("Failed to apply radiation exposure through the AVPHuman bridge", throwable);
        }
    }

    /**
     * Pins the victim's exposure to zero: immunity by the only route a potion can reach, since AVP: Human's own
     * immunity checks tags and armour, not effects.
     */
    public static void clearExposure(LivingEntity victim) {
        var method = resolveSetExposure();

        if (method == null || !method.getDeclaringClass().isInstance(victim)) {
            return;
        }

        try {
            method.invoke(victim, 0);
        } catch (Throwable throwable) {
            // Throwable, not ReflectiveOperationException - see addExposure.
            Alien.LOGGER.warn("Failed to clear radiation exposure through the AVPHuman bridge", throwable);
        }
    }

    private static Method resolveSetExposure() {
        if (setLookupAttempted) {
            return setExposureMethod;
        }

        setLookupAttempted = true;

        try {
            setExposureMethod = Class.forName(EXPOSURE_INTERFACE).getMethod(SET_EXPOSURE_METHOD, int.class);
        } catch (Throwable throwable) {
            // Throwable, not ReflectiveOperationException - see addExposure.
            setExposureMethod = null;
        }

        return setExposureMethod;
    }

    private static Method resolveAddExposure() {
        if (lookupAttempted) {
            return addExposureMethod;
        }

        lookupAttempted = true;

        try {
            addExposureMethod = Class.forName(EXPOSURE_INTERFACE).getMethod(ADD_EXPOSURE_METHOD, int.class);
        } catch (Throwable throwable) {
            // Throwable, not ReflectiveOperationException - see addExposure. Without the exposure API the irradiated
            // touch is
            // simply inert.
            addExposureMethod = null;
        }

        return addExposureMethod;
    }
}
