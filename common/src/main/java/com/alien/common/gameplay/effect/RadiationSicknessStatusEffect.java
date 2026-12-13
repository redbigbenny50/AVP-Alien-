package com.alien.common.gameplay.effect;

import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.key.AlienDamageTypeKeys;
import com.alien.compatibility.avp_human.AVPHuman;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * A standalone copy of AVP: Human's radiation sickness, so irradiated hives, resin and xenomorphs still hurt when that
 * mod is absent. When it is present, its own exposure counter is used instead (see {@code RadiationCompat}). Numbers
 * mirror its {@code RadiationStatusEffect}: damage {@code 1.0 + 0.5 * amplifier}, an interval that tightens to
 * {@value #MIN_DAMAGE_INTERVAL_TICKS} ticks at 80% elapsed and then eases off, and side effects by rank. Uses its own
 * damage type, {@code avp_alien:radiation_sickness}.
 */
public class RadiationSicknessStatusEffect extends MobEffect {

    /** Sickly green, the colour AVP: Human uses for the same thing. */
    private static final int RADIATION_GREEN = 0x4C8C2B;

    public static final int SHORT_DURATION_TICKS = 20 * 60;

    /** Two and a half minutes - AVP: Human's middle tier. */
    public static final int MEDIUM_DURATION_TICKS = 20 * 150;

    /** A raw irradiated jelly: forty seconds at rank I, shorter than AVP: Human's short tier. */
    public static final int JELLY_DOSE_DURATION_TICKS = 20 * 40;

    public static final int LONG_DURATION_TICKS = 20 * 300;

    private static final float INCUBATION_RATIO = 0.2F;

    private static final float PEAK_DAMAGE_RATIO = 0.8F;

    private static final float BASE_DAMAGE = 1.0F;

    private static final float DAMAGE_PER_AMPLIFIER = 0.5F;

    private static final int MAX_DAMAGE_INTERVAL_TICKS = 80;

    private static final int MIN_DAMAGE_INTERVAL_TICKS = 20;

    private static final int SIDE_EFFECT_DURATION_TICKS = 100;

    /**
     * The duration the curve is measured against. MobEffect only gives remaining ticks, never the total, and has no
     * removal hook to clean up a per-victim map, so a fixed reference ({@link #JELLY_DOSE_DURATION_TICKS}) is used.
     */
    private static final int CURVE_REFERENCE_TICKS = JELLY_DOSE_DURATION_TICKS;

    /**
     * Which ticks-remaining values land a hit, precomputed once. Testing {@code remaining % interval == 0} with a
     * changing interval fires far too often, so the curve is walked forward here (fire, then wait {@code interval}
     * ticks).
     */
    private static final boolean[] HIT_SCHEDULE = buildHitSchedule();

    /** How many ticks the falling-off damage curve covers; above this a sickness hits at the peak rate. */
    public static int curveTicks() {
        return HIT_SCHEDULE.length;
    }

    private static boolean[] buildHitSchedule() {
        var schedule = new boolean[CURVE_REFERENCE_TICKS + 1];
        var elapsed = 0;
        while (elapsed < CURVE_REFERENCE_TICKS) {
            schedule[CURVE_REFERENCE_TICKS - elapsed] = true;
            elapsed += calculateDamageInterval((float) elapsed / CURVE_REFERENCE_TICKS);
        }
        return schedule;
    }

    public RadiationSicknessStatusEffect() {
        super(MobEffectCategory.HARMFUL, RADIATION_GREEN);
    }

    /**
     * AVP: Human's curve: ramp in from {@value #INCUBATION_RATIO} of the way through, peak at
     * {@value #PEAK_DAMAGE_RATIO}, then ease off.
     */
    public static int calculateDamageInterval(float progress) {
        float intensity;
        if (progress < PEAK_DAMAGE_RATIO) {
            intensity = (progress - INCUBATION_RATIO) / (PEAK_DAMAGE_RATIO - INCUBATION_RATIO);
        } else {
            intensity = 1.0F - (progress - PEAK_DAMAGE_RATIO) / (1.0F - PEAK_DAMAGE_RATIO);
        }

        var interval = (int) (MAX_DAMAGE_INTERVAL_TICKS - intensity * (MAX_DAMAGE_INTERVAL_TICKS - MIN_DAMAGE_INTERVAL_TICKS));
        return Math.max(MIN_DAMAGE_INTERVAL_TICKS, interval);
    }

    @Override
    public boolean shouldApplyEffectTickThisTick(int tickCount, int amplifier) {
        // The victim isn't visible here, so the cadence is evaluated in applyEffectTick.
        return true;
    }

    @Override
    public boolean applyEffectTick(@NotNull LivingEntity livingEntity, int amplifier) {
        // Stands down whenever AVP: Human is installed: its shared counter is the real system, and two sicknesses would
        // double the damage.
        if (livingEntity.level().isClientSide || AVPHuman.MOD.isLoaded()) {
            return true;
        }

        // Radiation Resistance stops an already-running sickness dead rather than letting it tick out underneath.
        if (livingEntity.hasEffect(AlienMobEffects.getRadiationResistanceHolder())) {
            return true;
        }

        var instance = livingEntity.getEffect(AlienMobEffects.getRadiationSicknessHolder());
        if (instance == null) {
            return true;
        }

        var remaining = instance.getDuration();

        applySideEffects(livingEntity, amplifier);

        // Past the curve (a player lingering in a hot zone keeps pushing the timer out) it hits at the peak rate. The
        // schedule only covers the last stretch, so lingering used to stop the damage altogether.
        var hit = remaining >= HIT_SCHEDULE.length
            ? remaining % MIN_DAMAGE_INTERVAL_TICKS == 0
            : remaining >= 0 && HIT_SCHEDULE[remaining];

        if (hit) {
            livingEntity.hurt(
                livingEntity.damageSources().source(AlienDamageTypeKeys.RADIATION_SICKNESS),
                BASE_DAMAGE + DAMAGE_PER_AMPLIFIER * amplifier
            );
        }

        return true;
    }

    /** Weakness and hunger always; slowness from rank II; blindness from rank III. AVP: Human's tiering. */
    private static void applySideEffects(LivingEntity livingEntity, int amplifier) {
        addSideEffect(livingEntity, MobEffects.WEAKNESS);
        addSideEffect(livingEntity, MobEffects.HUNGER);

        if (amplifier >= 1) {
            addSideEffect(livingEntity, MobEffects.MOVEMENT_SLOWDOWN);
        }

        if (amplifier >= 2) {
            addSideEffect(livingEntity, MobEffects.BLINDNESS);
        }
    }

    /** Ticks left below which a side effect is topped up; above it, nothing is sent. */
    private static final int SIDE_EFFECT_REFRESH_TICKS = 20;

    private static void addSideEffect(LivingEntity livingEntity, net.minecraft.core.Holder<MobEffect> effect) {
        // Topped up only when it runs low: re-adding every tick sent an effect packet, re-applied attribute modifiers
        // and ran the effects-changed advancement check, per effect, per tick.
        var existing = livingEntity.getEffect(effect);

        if (existing != null && existing.getDuration() > SIDE_EFFECT_REFRESH_TICKS) {
            return;
        }

        if (existing != null) {
            livingEntity.addEffect(new MobEffectInstance(effect, SIDE_EFFECT_DURATION_TICKS, 0, true, true));
            return;
        }

        // A new effect is added on the next tick, not now: this runs while the entity's effects are being ticked, and
        // adding one changed that map mid-loop, so every effect after this one skipped its tick.
        if (!livingEntity.level().isClientSide) {
            com.blib.api.common.server.v1.ServerScheduler.schedule(
                () -> {
                    if (livingEntity.isAlive() && !livingEntity.hasEffect(effect)) {
                        livingEntity.addEffect(new MobEffectInstance(effect, SIDE_EFFECT_DURATION_TICKS, 0, true, true));
                    }
                },
                java.time.Duration.ZERO
            );
        }
    }
}
