package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.dismemberment.v1.LimbDismemberer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * [stated] Oct 19 - "irradiated have the same explosion as nethers do. Which means when a irradiated is on fire and its
 * health is under 10% it has a 50/50 chance to explode". The nether strain's cold burst (avp_human's FrozenSolid),
 * mirrored for the irradiated strain and fire, and owned here so it works without avp_human.
 * <ul>
 * <li>An irradiated alien that is BURNING with health at or under {@value #HEALTH_FRACTION} of its maximum gets ONE
 * roll per fire: {@value #BURST_CHANCE} to burst. Lose the roll and it keeps burning (and may well die of it); it rolls
 * again only after the fire has gone out and caught again - otherwise a burning mob would roll twenty times a second
 * and always explode.</li>
 * <li>The burst: every limb it still has blown off and flung, then an explosion sized to the mob (a drone-sized one at
 * {@value #BURST_BASE_POWER}, bigger mobs harder, at most {@value #BURST_MAX_POWER}) that breaks NO blocks, and it
 * dies. The same numbers as the nether burst.</li>
 * </ul>
 * Server side, from {@link Alien#tick}; the check is two field reads unless the alien is irradiated and on fire.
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
     * [stated] Oct 19 - no carpet of limbs: a world gets at most {@value #MAX_BURSTS_PER_WINDOW} strain bursts a
     * second. One that is refused simply does not burst this time (it can on a later hit). {@return whether one may go
     * now}
     */
    public static boolean allowBurst(net.minecraft.world.level.Level level) {
        var window = BURST_WINDOWS.computeIfAbsent(level, key -> new long[] { Long.MIN_VALUE, 0L });
        var now = level.getGameTime();

        if (now - window[0] >= BURST_WINDOW_TICKS) {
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
     * The strain burst itself, shared with the aberrant strain's radiation rule (Alien.hurt): limbs off and flung, a
     * size-scaled blast that breaks no blocks, dead. Server side.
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
