package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.dismemberment.v1.LimbDismemberer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The irradiated strain's fire burst, mirroring the nether strain's cold burst and owned here so it works without
 * avp_human. A burning irradiated alien at or under 10% health gets one roll per fire at a 50% chance to burst: all
 * remaining limbs blown off, a size-scaled explosion (3 for a drone, at most 8) that breaks no blocks, then death. It
 * rolls again only after the fire goes out and catches again. Server side, from {@link Alien#tick}.
 */
public final class IrradiatedFireBurst {

    public static final float HEALTH_FRACTION = 0.10F;

    public static final float BURST_CHANCE = 0.5F;

    private static final float BURST_BASE_POWER = 3.0F;

    private static final float DRONE_SIZE = 0.8F * 1.98F;

    private static final float BURST_MAX_POWER = 8.0F;

    private static final double LIMB_HORIZONTAL_VELOCITY = 0.18;

    private static final double LIMB_VERTICAL_VELOCITY = 0.14;

    /** At most this many strain bursts in one world in any {@value #BURST_WINDOW_TICKS}-tick window. */
    private static final int MAX_BURSTS_PER_WINDOW = 4;

    private static final int BURST_WINDOW_TICKS = 20;

    private static final java.util.Map<net.minecraft.world.level.Level, long[]> BURST_WINDOWS = new java.util.WeakHashMap<>();

    private IrradiatedFireBurst() {}

    /**
     * Caps strain bursts at {@value #MAX_BURSTS_PER_WINDOW} per world per second; a refused burst just doesn't happen.
     * {@return whether one may go now}
     */
    public static boolean allowBurst(net.minecraft.world.level.Level level) {
        var window = BURST_WINDOWS.computeIfAbsent(level, key -> new long[] { Long.MIN_VALUE / 2, 0L });
        var now = level.getGameTime();

        // Halved start, and a window "in the future" (another world's clock) also restarts: at MIN_VALUE the
        // subtraction
        // overflowed, the window never moved, and after four bursts none were ever allowed again.
        if (now - window[0] >= BURST_WINDOW_TICKS || now < window[0]) {
            window[0] = now;
            window[1] = 0L;
        }

        if (window[1] >= MAX_BURSTS_PER_WINDOW) {
            return false;
        }

        window[1]++;
        return true;
    }

    /** {@return the new "already rolled this fire" flag} */
    static boolean tick(Alien alien, boolean rolledThisFire) {
        if (alien.getVariant() != AlienVariant.IRRADIATED || !alien.isAlive()) {
            return false;
        }

        if (!alien.isOnFire()) {
            return false;
        }

        if (rolledThisFire || alien.getHealth() > alien.getMaxHealth() * HEALTH_FRACTION) {
            return rolledThisFire;
        }

        if (alien.getRandom().nextFloat() < BURST_CHANCE && allowBurst(alien.level())) {
            burst(alien);
        }

        return true;
    }

    /**
     * The burst itself, also used by the aberrant strain's radiation rule (Alien.hurt): limbs flung, a size-scaled
     * blast that breaks no blocks, then death. Server side.
     */
    public static void burst(Alien alien) {
        var level = alien.level();
        var random = alien.getRandom();
        var size = alien.getBbWidth() * alien.getBbHeight();
        var power = Math.min(BURST_MAX_POWER, BURST_BASE_POWER * (float) Math.max(1.0, Math.sqrt(size / DRONE_SIZE)));
        var centre = alien.position().add(0.0, alien.getBbHeight() * 0.5, 0.0);

        for (var definition : LimbDismemberer.getRemainingDefinitions(alien)) {
            var angle = random.nextDouble() * Math.TAU;
            var horizontal = LIMB_HORIZONTAL_VELOCITY * (0.65 + random.nextDouble() * 0.7);
            var vertical = LIMB_VERTICAL_VELOCITY * (0.65 + random.nextDouble() * 0.7);
            var velocity = new Vec3(Math.cos(angle) * horizontal, vertical, Math.sin(angle) * horizontal);

            LimbDismemberer.detach(alien, definition.id(), limb -> {
                limb.moveTo(centre, alien.getYRot(), alien.getXRot());
                limb.launch(velocity);
            });
        }

        level.explode(alien, centre.x, centre.y, centre.z, power, Level.ExplosionInteraction.NONE);
        alien.kill();
    }
}
