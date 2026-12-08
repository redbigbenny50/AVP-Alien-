package com.alien.common.gameplay.entity.dismemberment;

import com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.Chrysalis;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger.Harbinger;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/**
 * How much of a bullet a xenomorph's plating turns aside, by caliber and limb. Takes a limb id path and caliber name
 * rather than avp_human types so avp_alien has no dependency on avp_human; avp_human's guarded compat class calls it.
 * This is the only caliber-aware armour rule; everything else uses the per-limb {@code healthDamageMultiplier}.
 */
public final class BulletResistance {

    /** Ordinary pistol and light rifle rounds. */
    public static final String CALIBER_SMALL = "small";

    /** Battle-rifle rounds, and Old Painless. */
    public static final String CALIBER_MEDIUM = "medium";

    /** Pulse rifle and smartgun rounds. */
    public static final String CALIBER_CASELESS = "caseless";

    /** The standard reduction, shared so the tiers can't drift apart. */
    private static final float QUARTER_REDUCTION = 0.75F;

    private static final float IMMUNE = 0.0F;

    private static final float UNAFFECTED = 1.0F;

    private BulletResistance() {}

    /**
     * Damage multiplier for a bullet hit.
     *
     * @param target   whatever the bullet struck
     * @param limbPath the limb volume's id path ({@code crusher_head}, ...), or null for a plain body hit
     * @param caliber  one of the {@code CALIBER_*} names above, or anything else for calibers with no special rule
     * @return a multiplier to apply to the damage; 1.0 for no rule, 0.0 for outright immunity
     */
    public static float damageMultiplier(LivingEntity target, @Nullable String limbPath, String caliber) {
        if (limbPath == null) {
            return UNAFFECTED; // a plain body hit is never plated
        }

        // Crusher: head only.
        if (target instanceof Crusher) {
            return limbPath.endsWith("_head") ? smallImmuneMediumReduced(caliber) : UNAFFECTED;
        }

        // Chrysalis: head and arms (it curls behind its arms). Legs and tail are not plated.
        if (target instanceof Chrysalis) {
            return isArmOrHead(limbPath) ? smallImmuneMediumReduced(caliber) : UNAFFECTED;
        }

        // Royals: head only, one caliber tier higher (immune to small and medium, a quarter off caseless).
        if (target instanceof Queen || target instanceof Empress || target instanceof Harbinger) {
            return limbPath.endsWith("_head") ? mediumImmuneCaselessReduced(caliber) : UNAFFECTED;
        }

        return UNAFFECTED;
    }

    /** Crusher and chrysalis: immune to small, a quarter off medium. */
    private static float smallImmuneMediumReduced(String caliber) {
        if (CALIBER_SMALL.equals(caliber)) {
            return IMMUNE;
        }

        if (CALIBER_MEDIUM.equals(caliber)) {
            return QUARTER_REDUCTION;
        }

        return UNAFFECTED;
    }

    /** Queen, empress and harbinger: immune to small AND medium, a quarter off caseless. */
    private static float mediumImmuneCaselessReduced(String caliber) {
        if (CALIBER_SMALL.equals(caliber) || CALIBER_MEDIUM.equals(caliber)) {
            return IMMUNE;
        }

        if (CALIBER_CASELESS.equals(caliber)) {
            return QUARTER_REDUCTION;
        }

        return UNAFFECTED;
    }

    /**
     * Matches the limb id suffixes every hitbox profile uses ({@code <prefix>_head}, {@code <prefix>_left_arm}, ...),
     * so new castes need no change here. Only the chrysalis uses it.
     */
    private static boolean isArmOrHead(String limbPath) {
        return limbPath.endsWith("_head") || limbPath.endsWith("_arm");
    }
}
