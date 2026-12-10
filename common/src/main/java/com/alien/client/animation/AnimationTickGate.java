package com.alien.client.animation;

/**
 * Makes an animator's hold and airborne counters count game ticks, not drawn frames. Animators run once per frame, so a
 * counter stepped there ran at the frame rate: at 240 FPS a 20 "tick" hold lasted a twelfth of a second, and at low
 * frame rates clips lingered. {@link #update} is called once at the start of each frame's animation pass; counters then
 * step by {@link #step()}, which is 1 only on the first frame of a new game tick.
 */
public final class AnimationTickGate {

    private long lastTick = Long.MIN_VALUE;

    private boolean firstFrameOfTick;

    /** Call once per frame, before any counter steps. A null level (a block entity mid-load) counts as no new tick. */
    public void update(@org.jetbrains.annotations.Nullable net.minecraft.world.level.Level level) {
        if (level == null) {
            firstFrameOfTick = false;
            return;
        }

        var now = level.getGameTime();
        firstFrameOfTick = now != lastTick;
        lastTick = now;
    }

    /** 1 on the first frame of a new game tick, else 0. */
    public int step() {
        return firstFrameOfTick ? 1 : 0;
    }

    /** Whether this frame is the first of its game tick, for one-off checks made on a counter's new value. */
    public boolean isFirstFrameOfTick() {
        return firstFrameOfTick;
    }
}
