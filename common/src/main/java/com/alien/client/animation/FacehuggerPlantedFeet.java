package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.pose.locomotion.AzPlantedFeet;

/**
 * Nov 10 - the facehugger test of BLib's planted feet ({@link AzPlantedFeet}). [stated] "lets do a test with the face
 * hugger first before the other xenos." Off by default, like the spring tails: {@code /avp plantedfeet on|off} switches
 * it for the player who runs it, so the same scene can be watched both ways. Not saved.
 * <p>
 * <b>The legs.</b> Eight, three bones each (hip, middle, foot), named alike on both models. The foot is the tip of the
 * claw on the {@code ...Bottom} bone, about four pixels out along it. Two alternating sets of four, as a spider walks:
 * left front, right middle-1, left middle-2, right back; and the mirror of that.
 * </p>
 * <p>
 * <b>When.</b> Walking or holding a wall or ceiling. The clip's legs come back - faded over a few ticks - for the leap,
 * the hug, the sack and death, in the air, in water and while riding.
 * </p>
 */
public final class FacehuggerPlantedFeet {

    /** The pose modifier id. */
    public static final String ID = "avp_alien:planted_feet";

    private static final double FADE_IN_TICKS = 3.0D;

    private static final double FADE_OUT_TICKS = 3.0D;

    private static final String ACTIVE_KEY = "avp_alien:planted_feet_active";

    private static volatile boolean enabled;

    private FacehuggerPlantedFeet() {}

    /**
     * Switches planted feet on or off on this client.
     *
     * @param on true to switch them on
     */
    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** {@return whether planted feet are on on this client} */
    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * Registers the modifier, at weight 0 until switched on. Called from the animator's registerPoseModifiers.
     *
     * @param modifiers the animator's modifiers
     */
    public static void register(AzPoseModifierRegistry<Facehugger> modifiers) {
        modifiers.add(
            ID,
            AzPlantedFeet.<Facehugger>builder()
                // Set A
                .leg(0, 4.0f, 0.0f, 0.5f, "gLFrontLeg", "gLFrontLegMid", "gLFrontLegBottom")
                .leg(0, -3.9f, 0.0f, 0.5f, "gRMidLeg1", "gRMidLeg1Mid", "gRMidLeg1Bottom")
                .leg(0, 4.2f, 0.0f, 0.5f, "gLMidLeg2", "gLMidLeg2Mid", "gLMidLeg2Bottom")
                .leg(0, -4.0f, 0.0f, 0.5f, "gRBottomLeg", "gRBottomLegMid", "gRBottomLegBottom")
                // Set B - the mirror
                .leg(1, -4.0f, 0.0f, 0.5f, "gRFrontLeg", "gRFrontLegMid", "gRFrontLegBottom")
                .leg(1, 3.9f, 0.0f, 0.5f, "gLMidLeg1", "gLMidLeg1Mid", "gLMidLeg1Bottom")
                .leg(1, -4.2f, 0.0f, 0.5f, "gRMidLeg2", "gRMidLeg2Mid", "gRMidLeg2Bottom")
                .leg(1, 4.0f, 0.0f, 0.5f, "gLBottomLeg", "gLBottomLegMid", "gLBottomLegBottom")
                // A small body: short, quick steps.
                .triggerDistance(0.22f)
                .stepHeight(0.1f)
                .stepTicks(2.0f, 5.0f)
                .probe(0.35f, 0.55f)
                .maxDistance(48.0)
                .build()
        ).defaultWeight(0.0D);
    }

    /**
     * Called every frame from the animator: fades the feet in while it walks or clings, out otherwise.
     *
     * @param context    the animation context
     * @param facehugger the facehugger
     */
    public static void update(AzAnimationContext<Facehugger> context, Facehugger facehugger) {
        var want = enabled && shouldPlant(facehugger);
        var previous = (Boolean) context.attachments().put(ACTIVE_KEY, want);

        if (previous == null) {
            context.poseLayer().setWeight(ID, want ? 1.0D : 0.0D);
        } else if (previous != want) {
            context.poseLayer().fadeWeight(ID, want ? 1.0D : 0.0D, want ? FADE_IN_TICKS : FADE_OUT_TICKS);
        }
    }

    private static boolean shouldPlant(Facehugger facehugger) {
        if (!facehugger.isAlive() || facehugger.isPassenger() || facehugger.isInWater() || facehugger.isInLava()) {
            return false;
        }

        if (facehugger.getAttachmentManager().isAttachedToHost() || facehugger.isLunging.get()) {
            return false;
        }

        // An infertile (spent) facehugger lies in its sack pose.
        if (!facehugger.isFertile.get()) {
            return false;
        }

        return facehugger.onGround() || facehugger.blib$getSurfaceClimbState().isAttached();
    }
}
