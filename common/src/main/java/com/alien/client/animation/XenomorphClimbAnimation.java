package com.alien.client.animation;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger.Harbinger;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.util.AzAlienAnimationUtil;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;
import com.blib.api.client.animation.v1.command.policy.AzDispatchMode;

/**
 * The body track while a xenomorph climbs a wall or ceiling, and while it drops from one: {@code crawl} while moving
 * and {@code crawl.idle} while still on the surface; the last frame of {@code jump} (or {@code idle}) while falling;
 * {@code land} on touchdown, or {@code crawl.rise} for the queen, empress and harbinger, which have none. Each climbing
 * caste's animator calls {@link #tick} after its attack handling and returns when it answers true.
 */
public final class XenomorphClimbAnimation {

    // Built once: these run every client tick for every climbing xeno in view.
    private static final AzCommand<Xenomorph> CRAWL_IDLE = AzCommand.<Xenomorph>idempotent()
        .play(AzAlienAnimationUtil.BODY, "crawl.idle", AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Xenomorph> FALL_JUMP = AzCommand.<Xenomorph>replay()
        .play(AzAlienAnimationUtil.BODY, "jump", AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<Xenomorph> FALL_IDLE = AzCommand.<Xenomorph>replay()
        .play(AzAlienAnimationUtil.BODY, "idle", AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Xenomorph> LAND = AzCommand.<Xenomorph>replay()
        .play(AzAlienAnimationUtil.BODY, "land", AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Xenomorph> CRAWL_RISE = AzCommand.<Xenomorph>replay()
        .play(AzAlienAnimationUtil.BODY, "crawl.rise", AzPlayBehaviors.PLAY_ONCE)
        .build();

    /** Below this much movement a tick (squared, in blocks) a climbing xeno counts as holding still. */
    private static final double MOVING_EPSILON_SQUARED = 0.0004;

    /**
     * Runs the climb animation for this tick, if the xenomorph is climbing or dropping from a climb.
     *
     * @param xenomorph the xenomorph being animated (client side)
     * @return true when the body track was handled here and the animator should stop
     */
    public static boolean tick(Xenomorph xenomorph) {
        if (xenomorph.isClimbingSurface()) {
            xenomorph.climbAnimationWasAttached = true;
            xenomorph.climbAnimationDropping = false;

            if (isMoving(xenomorph)) {
                AzAlienAnimationUtil.<Xenomorph>singleWithSpeed(
                    AzAlienAnimationUtil.BODY,
                    "crawl",
                    AzPlayBehaviors.LOOP,
                    AzDispatchMode.PLAY_IF_NOT_PLAYING,
                    AzAlienAnimationUtil.crawlAnimationSpeed(xenomorph)
                ).dispatchForEntity(xenomorph);
            } else {
                CRAWL_IDLE.dispatchForEntity(xenomorph);
            }

            return true;
        }

        if (xenomorph.climbAnimationWasAttached) {
            xenomorph.climbAnimationWasAttached = false;

            if (!xenomorph.onGround() && !xenomorph.isInWater()) {
                // Just let go in mid-air: the fall pose, once.
                xenomorph.climbAnimationDropping = true;
                fallPose(xenomorph);
                return true;
            }

            // Stepped straight off onto the floor (or over the top of a wall): touched down already.
            landing(xenomorph);
            return true;
        }

        if (xenomorph.climbAnimationDropping) {
            if (xenomorph.onGround() || xenomorph.isInWater()) {
                xenomorph.climbAnimationDropping = false;
                landing(xenomorph);
            }

            return true; // holding the fall pose until the ground comes back
        }

        return false;
    }

    private static void fallPose(Xenomorph xenomorph) {
        (isRoyal(xenomorph) ? FALL_IDLE : FALL_JUMP).dispatchForEntity(xenomorph);
    }

    private static void landing(Xenomorph xenomorph) {
        (isRoyal(xenomorph) ? CRAWL_RISE : LAND).dispatchForEntity(xenomorph);
    }

    /** The three castes with no jump or land clip, which rise from the crawl instead. */
    private static boolean isRoyal(Xenomorph xenomorph) {
        return xenomorph instanceof Queen || xenomorph instanceof Empress || xenomorph instanceof Harbinger;
    }

    private static boolean isMoving(Xenomorph xenomorph) {
        var dx = xenomorph.getX() - xenomorph.xOld;
        var dy = xenomorph.getY() - xenomorph.yOld;
        var dz = xenomorph.getZ() - xenomorph.zOld;

        return dx * dx + dy * dy + dz * dz > MOVING_EPSILON_SQUARED;
    }

    private XenomorphClimbAnimation() {}
}
