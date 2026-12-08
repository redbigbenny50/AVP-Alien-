package com.alien.common.gameplay.effect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;

/**
 * A chitin skin grown on whoever drank scourge with no scourge form to become; attackers are hurt by its spines. Works
 * like Thorns V (75% chance per hit, 1-4 damage). The retaliation is in {@code MixinLivingEntity_ChitinousAura}, since
 * a {@link MobEffect} has no on-hit hook; this class holds the colour and the numbers. Beneficial, so milk isn't the
 * natural response.
 */
public class ChitinousAuraStatusEffect extends MobEffect {

    /** Arterial red. */
    private static final int CHITIN_RED_COLOR = 0x9B1B1B;

    /** Two levels past vanilla's maximum. */
    public static final int THORNS_LEVEL = 5;

    /** Vanilla's thorns chance, {@code 0.15 * level}: 0.75 at level five. */
    public static final float RETALIATION_CHANCE = 0.15F * THORNS_LEVEL;

    /** Vanilla's thorns damage at level ten or below: {@code 1 + random.nextInt(4)}. */
    public static final int RETALIATION_DAMAGE_BOUND = 4;

    public ChitinousAuraStatusEffect() {
        super(MobEffectCategory.BENEFICIAL, CHITIN_RED_COLOR);
    }
}
