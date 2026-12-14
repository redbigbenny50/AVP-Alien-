package com.alien.common.util;

import net.minecraft.world.entity.Mob;

/**
 * Levels the head of a mob whose AI is held. Vanilla levels a mob's head pitch at the start of every look control tick,
 * but the look control only ticks while the AI runs, so a held mob kept the last pitch it was given (often an attack
 * aimed at a target above it) and looked up for good. A frozen-solid mob keeps its exact pose.
 */
public final class HeldHeadLeveling {

    /** How far the pitch returns to level each tick, in degrees: level within about half a second from straight up. */
    private static final float STEP_DEGREES = 10.0F;

    /** Server side, once per tick while the mob's AI is held. */
    public static void levelHead(Mob mob) {
        var pitch = mob.getXRot();

        if (pitch == 0.0F || com.blib.api.common.capture.v1.FreezeRules.isFrozen(mob)) {
            return;
        }

        mob.setXRot(Math.abs(pitch) <= STEP_DEGREES ? 0.0F : pitch - Math.signum(pitch) * STEP_DEGREES);
    }

    private HeldHeadLeveling() {
        throw new UnsupportedOperationException();
    }
}
