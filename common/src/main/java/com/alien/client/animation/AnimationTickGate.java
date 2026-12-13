package com.alien.client.animation;

/**
 * Makes an animator's hold and airborne counters count game ticks, not drawn frames. Animators run once per frame, so a
 * counter stepped there ran at the frame rate: at 240 FPS a 20 "tick" hold lasted a twelfth of a second, and at low
 * frame rates clips lingered. {@link #update} is called once at the start of each frame's animation pass; counters then
 * step by {@link #step()}: the game ticks since the last pass on the first frame of a new tick, else 0. The animator is
 * skipped on some frames (animation LOD past 48 blocks, frustum culling), so a pass can cover more than one tick;
 * counting the real gap keeps holds and timers at their authored length there too. Threshold checks use
 * {@link #crossed} and {@link #crossedMultiple}, since a counter may jump past an exact value.
 */
public final class AnimationTickGate {

    private long lastTick = Long.MIN_VALUE;

    private boolean firstFrameOfTick;

    /** Ticks a counter steps by this pass. */
    private int elapsedTicks;

    /** Most ticks one pass can step: a mob seen again after a long gap needs no more than a second's catch-up. */
    private static final int MAX_STEP_TICKS = 20;

    /** Call once per frame, before any counter steps. A null level (a block entity mid-load) counts as no new tick. */
    public void update(@org.jetbrains.annotations.Nullable net.minecraft.world.level.Level level) {
        if (level == null) {
            firstFrameOfTick = false;
            elapsedTicks = 0;
            return;
        }

        var now = level.getGameTime();
        firstFrameOfTick = now != lastTick;
        if (!firstFrameOfTick) {
            elapsedTicks = 0;
        } else if (lastTick == Long.MIN_VALUE || now < lastTick) {
            elapsedTicks = 1; // first pass, or a new level's clock
        } else {
            elapsedTicks = (int) Math.min(now - lastTick, MAX_STEP_TICKS);
        }
        lastTick = now;
    }

    /** Game ticks since the last pass on the first frame of a new game tick, else 0. */
    public int step() {
        return elapsedTicks;
    }

    /**
     * Whether {@code counter}, just stepped up by {@link #step()} this frame, has reached {@code threshold} on this
     * step: true once, on the frame it gets there, even if it jumped past the exact value.
     */
    public boolean crossed(int counter, int threshold) {
        return elapsedTicks > 0 && counter >= threshold && counter - elapsedTicks < threshold;
    }

    /**
     * Whether {@code counter}, just stepped up by {@link #step()} this frame, passed a multiple of {@code period} on
     * this step (for repeats every {@code period} ticks).
     */
    public boolean crossedMultiple(int counter, int period) {
        return elapsedTicks > 0
            && period > 0
            && Math.floorDiv(counter, period) != Math.floorDiv(counter - elapsedTicks, period);
    }

    /** Whether this frame is the first of its game tick, for one-off checks made on a counter's new value. */
    public boolean isFirstFrameOfTick() {
        return firstFrameOfTick;
    }

    /**
     * How many game ticks clip {@code clip} runs at {@code speed}, read from the animatable's own animation file, for
     * holding a one-shot until it ends (the gait would otherwise replace it the next frame). 0 when the clip is
     * missing, so nothing is held.
     */
    public static <T> int clipTicks(
        com.blib.api.client.animation.v1.animator.AzAnimator<?, T> animator,
        T animatable,
        String clip,
        float speed
    ) {
        var animation = animator.getAnimation(animatable, clip);
        if (animation == null || speed <= 0.0F) {
            return 0;
        }
        return (int) Math.ceil(animation.length() / speed);
    }
}
