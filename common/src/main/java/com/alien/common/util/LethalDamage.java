package com.alien.common.util;

/**
 * A damage amount that kills anything without breaking the entity. Never pass {@code Float.MAX_VALUE} to hurt(): armour
 * and absorption math turns it into Infinity and then NaN, and NaN health passes both the clamp and
 * {@code isDeadOrDying()}, leaving an unkillable entity. 10,000 still deals over 2,000 through 80% armour.
 * {@code Float.MAX_VALUE} is fine for healing calls such as {@code healLimbDamage}.
 */
public final class LethalDamage {

    /** Lethal against anything, finite at every step of the damage pipeline. */
    public static final float AMOUNT = 10_000F;

    private LethalDamage() {
        throw new UnsupportedOperationException();
    }
}
