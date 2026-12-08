package com.alien.common.gameplay.entity.living.alien.xenomorph;

/**
 * A royal that can be downed and finished. Lets the queen and empress share one incapacitation manager (bar, down
 * window, rescue, finisher, beheading) instead of two copies. Chaining and inhibitors are queen-only and not part of
 * this.
 */
public interface IncapacitatableRoyal {

    boolean isIncapacitated();

    void setIncapacitated(boolean value);

    /** Drops the eggsack when she goes down. Detach, never destroy: a rescued royal keeps her production. */
    void abandonOvipositorForIncapacitation();

    /**
     * Her normal regeneration, so the incapacitation bar fills at the speed she would actually heal
     * ({@code Alien.getHealthRegenPerSecond} is protected).
     */
    float healthRegenPerSecondForRecovery();
}
