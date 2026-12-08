package com.alien.common.gameplay.entity.dismemberment;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbCategories;
import com.blib.api.common.dismemberment.v1.LimbDefinitionRegistry;

/**
 * Picks which arm a mirrored attack swings with: the surviving arm if one is gone, otherwise alternating for variety.
 * BLib cannot mirror a clip at dispatch, so left and right are separate animations. The side is read from the
 * dismemberment state, so it never disagrees with what the model shows.
 */
public final class MirroredAttackSide {

    private MirroredAttackSide() {
        throw new UnsupportedOperationException();
    }

    /**
     * True when this attack should play its left-arm clip. One arm gone forces the other; with both intact it
     * alternates without stored state. With both gone the answer doesn't matter - the posture gate should stop the
     * attack.
     */
    public static boolean useLeftArm(Alien alien) {
        var leftGone = isArmDetached(alien, true);
        var rightGone = isArmDetached(alien, false);

        if (leftGone && !rightGone) {
            return false;
        }

        if (rightGone && !leftGone) {
            return true;
        }

        return (alternationSeed(alien) & 1) == 0;
    }

    /**
     * Parity source for alternation, stable for a whole swing. Not tickCount: {@code DroneLimbHitboxes.animationFor}
     * asks again every tick of the swing for hit detection, and a flipping parity would move the arm hitboxes to the
     * wrong side. The synced attack start time is the same on client and server for the whole swing.
     */
    private static int alternationSeed(Alien alien) {
        if (alien instanceof Xenomorph xenomorph) {
            return xenomorph.attackStartedAtGameTime.get();
        }
        return alien.tickCount;
    }

    /** Whether the named arm has been torn off. */
    public static boolean isArmDetached(Alien alien, boolean left) {
        if (!(alien instanceof Dismemberable dismemberable)) {
            return false;
        }

        var manager = dismemberable.getDismembermentManager();

        // hasAnyDetached() first: an intact alien is the overwhelmingly common case and this skips the whole walk.
        if (manager == null || !manager.hasAnyDetached()) {
            return false;
        }

        var side = left ? "left_arm" : "right_arm";

        for (var definition : LimbDefinitionRegistry.getDefinitions(alien.getType())) {
            // The side only exists in the id (e.g. avp_alien:drone_left_arm), so match on the suffix.
            if (
                definition.category().equals(LimbCategories.ARM)
                    && definition.id().getPath().endsWith(side)
                    && manager.isDetached(definition)
            ) {
                return true;
            }
        }

        return false;
    }

    /** True when neither arm remains - the caller should not be swinging at all. */
    public static boolean hasNoArms(Alien alien) {
        return isArmDetached(alien, true) && isArmDetached(alien, false);
    }
}
